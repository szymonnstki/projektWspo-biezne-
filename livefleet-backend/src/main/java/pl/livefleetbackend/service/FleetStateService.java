package pl.livefleetbackend.service;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.DependsOn;
import org.springframework.stereotype.Service;
import pl.livefleetbackend.dto.Alert;
import pl.livefleetbackend.dto.LiveVehicleState;
import pl.livefleetbackend.model.ConstructionSite;
import pl.livefleetbackend.model.SiteVisit;
import pl.livefleetbackend.repository.ConstructionSiteRepository;
import pl.livefleetbackend.repository.SiteVisitRepository;
import pl.livefleetbackend.repository.VehicleSpecRepository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.ReentrantLock;

/**
 * MÓZG SYSTEMU I RDZEŃ WSPÓŁBIEŻNOŚCI.
 *
 * Utrzymuje w pamięci współdzielony rejestr żywego stanu całej floty
 * i przetwarza go równolegle:
 *
 *  1. PRODUCENCI  – wielu kierowców wysyła jednocześnie pingi GPS
 *                   (metoda ingest(), wołana z wielu wątków WebFlux).
 *  2. WĄTEK SILNIKA – osobna pula wątków (ScheduledExecutorService)
 *                   co sekundę nalicza motogodziny, wykrywa przestoje,
 *                   ruch po godzinach (kradzież) i zbliżający się serwis.
 *  3. KONSUMENCI  – panel dyspozytora czyta migawkę stanu (SSE /live)
 *                   oraz strumień alarmów (SSE /alerts).
 *
 * Bezpieczeństwo wątkowe:
 *   - rejestr floty: ConcurrentHashMap,
 *   - spójność pól jednej maszyny: jawny ReentrantLock w VehicleRuntime,
 *   - liczniki globalne: LongAdder (atomowe),
 *   - rozgłaszanie alarmów: reaktywny Sinks.many (producent -> konsumenci).
 */
@Service
// Gwarantuje, że schema.sql (tabele budów/pobytów/parametrów) wykona się
// PRZED uruchomieniem silnika floty, który od razu odpytuje te tabele.
@DependsOn("r2dbcScriptDatabaseInitializer")
public class FleetStateService {

    private static final Logger log = LoggerFactory.getLogger(FleetStateService.class);

    // ---- parametry inżynieryjne ----
    private static final long OFFLINE_TIMEOUT_MS = 12_000; // brak pingu > 12 s => OFFLINE
    private static final double IDLE_SPEED_KMH = 3.0;      // poniżej = maszyna stoi
    private static final long IDLE_ALERT_SECONDS = 120;    // 2 min jałowego biegu => alarm
    private static final LocalTime NIGHT_START = LocalTime.of(20, 0);
    private static final LocalTime NIGHT_END = LocalTime.of(5, 0);

    // ---- współdzielony stan ----
    private final ConcurrentHashMap<Long, VehicleRuntime> fleet = new ConcurrentHashMap<>();
    private volatile List<ConstructionSite> sitesCache = Collections.emptyList();

    // ---- liczniki globalne (atomowe) ----
    private final LongAdder totalEngineSeconds = new LongAdder();
    private final LongAdder totalIdleSeconds = new LongAdder();
    private final LongAdder totalAlerts = new LongAdder();

    // ---- kanał alarmów: producent -> wielu konsumentów SSE ----
    private final Sinks.Many<Alert> alertSink = Sinks.many().multicast().onBackpressureBuffer(256, false);
    private final ConcurrentLinkedDeque<Alert> alertHistory = new ConcurrentLinkedDeque<>();
    private static final int ALERT_HISTORY_MAX = 200;

    // ---- pula wątków silnika w tle ----
    private ScheduledExecutorService engine;

    private final GeofenceService geofence;
    private final ConstructionSiteRepository siteRepository;
    private final SiteVisitRepository visitRepository;
    private final VehicleSpecRepository specRepository;

    public FleetStateService(GeofenceService geofence,
                             ConstructionSiteRepository siteRepository,
                             SiteVisitRepository visitRepository,
                             VehicleSpecRepository specRepository) {
        this.geofence = geofence;
        this.siteRepository = siteRepository;
        this.visitRepository = visitRepository;
        this.specRepository = specRepository;
    }

    // =====================================================================
    //  Cykl życia: uruchomienie i zatrzymanie wątku silnika
    // =====================================================================
    @PostConstruct
    void start() {
        refreshSites();
        refreshSpecs();

        // Dedykowana pula wątków silnika (dwa wątki: tick 1 s + odświeżanie danych).
        engine = Executors.newScheduledThreadPool(2, r -> {
            Thread t = new Thread(r, "fleet-engine");
            t.setDaemon(true);
            return t;
        });

        // Główny takt silnika: co 1 s przelicza cały stan floty.
        engine.scheduleAtFixedRate(this::engineTick, 1, 1, TimeUnit.SECONDS);
        // Rzadziej: dociąga budowy i parametry maszyn dodane w trakcie działania.
        engine.scheduleAtFixedRate(() -> { refreshSites(); refreshSpecs(); }, 10, 10, TimeUnit.SECONDS);

        log.info("Silnik floty uruchomiony (pula wątków tła).");
    }

    @PreDestroy
    void stop() {
        if (engine != null) engine.shutdownNow();
        alertSink.tryEmitComplete();
    }

    // =====================================================================
    //  PRODUCENT: przyjęcie pingu GPS (wołane współbieżnie z wielu wątków)
    // =====================================================================
    public void ingest(long vehicleId, String driverName, String driverPhone,
                       double lat, double lon, double speed, String status) {

        VehicleRuntime v = fleet.computeIfAbsent(vehicleId, id -> {
            VehicleRuntime nv = new VehicleRuntime(id);
            applySpecFromCache(nv);
            return nv;
        });

        boolean explicitOffline = "OFFLINE".equalsIgnoreCase(status);

        // Zadania do wykonania PO zwolnieniu zamka (operacje reaktywne na bazie).
        SiteVisit toClose = null;
        SiteVisit toOpen = null;

        v.lock.lock();
        try {
            if (driverName != null) v.driverName = driverName;
            if (driverPhone != null) v.driverPhone = driverPhone;
            v.latitude = lat;
            v.longitude = lon;
            v.speed = speed;
            v.lastPingMs = System.currentTimeMillis();

            if (explicitOffline) {
                v.online = false;
                v.fault = false;                   // koniec zmiany => kasujemy flagę usterki
                toClose = buildCloseVisit(v);      // wylogowanie => zamknij pobyt na budowie
                clearSite(v);
                idleReset(v);
            } else {
                v.online = true;

                // GEOFENCING: w obrębie której budowy jesteśmy?
                ConstructionSite site = geofence.findSiteFor(lat, lon, sitesCache);
                Long newSiteId = (site != null) ? site.getId() : null;
                boolean changed = (newSiteId == null && v.currentSiteId != null)
                        || (newSiteId != null && !newSiteId.equals(v.currentSiteId));

                if (changed) {
                    toClose = buildCloseVisit(v);  // wyjazd z poprzedniej budowy
                    if (site != null) {
                        v.currentSiteId = site.getId();
                        v.currentSiteName = site.getName();
                        v.enteredAt = LocalDateTime.now();
                        toOpen = newOpenVisit(v);  // wjazd na nową budowę
                        emit(new Alert(vehicleId, v.driverName, Alert.Type.SITE_ENTER,
                                Alert.Severity.INFO, "Wjazd na budowę: " + site.getName()));

                        // Porównanie z przydziałem dyspozytora
                        if (v.assignedSiteId != null) {
                            if (v.assignedSiteId.equals(site.getId()) && !v.arrivedAlerted) {
                                v.arrivedAlerted = true;
                                v.wrongSiteAlerted = false;
                                emit(new Alert(vehicleId, v.driverName, Alert.Type.SITE_ENTER,
                                        Alert.Severity.INFO, "✔ Dotarła na przydzieloną budowę: " + site.getName()));
                            } else if (!v.assignedSiteId.equals(site.getId()) && !v.wrongSiteAlerted) {
                                v.wrongSiteAlerted = true;
                                emit(new Alert(vehicleId, v.driverName, Alert.Type.THEFT, Alert.Severity.WARN,
                                        "Maszyna na NIEWŁAŚCIWEJ budowie: " + site.getName()
                                                + " (przydział: " + v.assignedSiteName + ")"));
                            }
                        }
                    } else {
                        String prev = v.currentSiteName;
                        clearSite(v);
                        emit(new Alert(vehicleId, v.driverName, Alert.Type.SITE_LEAVE,
                                Alert.Severity.INFO, "Zjazd z budowy" + (prev != null ? ": " + prev : "")));
                    }
                }
            }
        } finally {
            v.lock.unlock();
        }

        // Operacje na bazie poza zamkiem, żeby nie blokować innych wątków.
        persistClose(v, toClose);
        persistOpen(v, toOpen);
    }

    // =====================================================================
    //  WĄTEK SILNIKA: taktowanie co 1 s – liczy motogodziny i alarmy
    // =====================================================================
    private void engineTick() {
        long now = System.currentTimeMillis();
        boolean night = isNight(LocalTime.now());

        for (VehicleRuntime v : fleet.values()) {
            SiteVisit toClose = null;

            v.lock.lock();
            try {
                boolean fresh = v.lastPingMs > 0 && (now - v.lastPingMs) <= OFFLINE_TIMEOUT_MS;

                if (!fresh) {
                    if (v.online) {                 // właśnie przeszła w OFFLINE
                        v.online = false;
                        toClose = buildCloseVisit(v);
                        clearSite(v);
                    }
                    idleReset(v);
                    continue;
                }

                // Maszyna aktywna => nalicz jedną sekundę pracy silnika (motogodziny).
                v.engineSeconds.incrementAndGet();
                totalEngineSeconds.increment();

                // --- przestój na jałowym biegu (marnowane paliwo) ---
                if (v.speed < IDLE_SPEED_KMH) {
                    long idle = v.idleSeconds.incrementAndGet();
                    totalIdleSeconds.increment();
                    if (idle >= IDLE_ALERT_SECONDS && !v.idleAlerted) {
                        v.idleAlerted = true;
                        emit(new Alert(v.vehicleId, v.driverName, Alert.Type.IDLE, Alert.Severity.WARN,
                                "Jałowy bieg > " + (IDLE_ALERT_SECONDS / 60) + " min – marnowanie paliwa"));
                    }
                } else {
                    idleReset(v);
                }

                // --- ruch po godzinach pracy => możliwa kradzież ---
                if (night && v.speed >= IDLE_SPEED_KMH && !v.theftAlerted) {
                    v.theftAlerted = true;
                    emit(new Alert(v.vehicleId, v.driverName, Alert.Type.THEFT, Alert.Severity.CRITICAL,
                            "RUCH MASZYNY PO GODZINACH – możliwa kradzież!"));
                }
                if (!night) v.theftAlerted = false; // reset na dzień

                // --- zbliżający się / przekroczony serwis ---
                if (v.serviceDue() && !v.serviceAlerted) {
                    v.serviceAlerted = true;
                    emit(new Alert(v.vehicleId, v.driverName, Alert.Type.SERVICE_DUE, Alert.Severity.WARN,
                            String.format("Przegląd! %.1f mtg od ostatniego serwisu (limit %.0f)",
                                    v.hoursSinceService(), v.serviceIntervalHours)));
                }
            } finally {
                v.lock.unlock();
            }

            persistClose(v, toClose);
        }
    }

    // =====================================================================
    //  KONSUMENCI: migawka stanu i strumień alarmów
    // =====================================================================

    /** Migawka żywego stanu całej floty (dla SSE /api/fleet/live). */
    public List<LiveVehicleState> snapshot() {
        List<LiveVehicleState> out = new ArrayList<>(fleet.size());
        for (VehicleRuntime v : fleet.values()) {
            v.lock.lock();
            try {
                LiveVehicleState s = new LiveVehicleState();
                s.setVehicleId(v.vehicleId);
                s.setDriverName(v.driverName);
                s.setDriverPhone(v.driverPhone);
                s.setLatitude(v.latitude);
                s.setLongitude(v.longitude);
                s.setSpeed(v.speed);
                s.setStatus(v.online ? "ONLINE" : "OFFLINE");
                s.setMachineType(v.machineType);
                s.setCurrentSiteId(v.currentSiteId);
                s.setCurrentSiteName(v.currentSiteName);
                s.setOnSite(v.currentSiteId != null);
                s.setEngineHours(v.engineHours());
                s.setIdleSeconds(v.idleSeconds.get());
                s.setIdle(v.online && v.speed < IDLE_SPEED_KMH);
                s.setHoursSinceService(v.hoursSinceService());
                s.setServiceIntervalHours(v.serviceIntervalHours);
                s.setServiceDue(v.serviceDue());
                s.setActivity(v.activity);
                s.setLoadCount(v.loadCount.get());
                s.setFault(v.fault);
                s.setAssignedSiteId(v.assignedSiteId);
                s.setAssignedSiteName(v.assignedSiteName);
                s.setOnAssignedSite(v.assignedSiteId != null && v.assignedSiteId.equals(v.currentSiteId));
                out.add(s);
            } finally {
                v.lock.unlock();
            }
        }
        return out;
    }

    /** Strumień alarmów: najpierw ostatnia historia, potem na żywo. */
    public Flux<Alert> alertStream() {
        List<Alert> history = new ArrayList<>(alertHistory);
        return Flux.concat(Flux.fromIterable(history), alertSink.asFlux());
    }

    /** Proste liczniki dla nagłówka panelu (KPI). */
    public java.util.Map<String, Object> stats() {
        long online = fleet.values().stream().filter(v -> v.online).count();
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("vehicles", fleet.size());
        m.put("online", online);
        m.put("totalEngineHours", Math.round(totalEngineSeconds.sum() / 3600.0 * 10) / 10.0);
        m.put("totalIdleHours", Math.round(totalIdleSeconds.sum() / 3600.0 * 10) / 10.0);
        m.put("totalAlerts", totalAlerts.sum());
        m.put("sites", sitesCache.size());
        return m;
    }

    // =====================================================================
    //  AKCJE OPERATORA (z panelu kierowcy na telefonie)
    // =====================================================================
    private VehicleRuntime runtime(long vehicleId) {
        return fleet.computeIfAbsent(vehicleId, id -> {
            VehicleRuntime nv = new VehicleRuntime(id);
            applySpecFromCache(nv);
            return nv;
        });
    }

    /** Operator zmienia bieżącą czynność (JAZDA / PRACA / ZALADUNEK / ...). */
    public void setActivity(long vehicleId, String activity) {
        VehicleRuntime v = runtime(vehicleId);
        v.activity = activity;
    }

    /** Operator melduje wykonany kurs (np. wywrotka z kruszywem). */
    public int addLoad(long vehicleId, String driverName) {
        VehicleRuntime v = runtime(vehicleId);
        int n = v.loadCount.incrementAndGet();
        emit(new Alert(vehicleId, driverName != null ? driverName : v.driverName,
                Alert.Type.SITE_ENTER, Alert.Severity.INFO,
                "Zaliczony kurs #" + n + (v.currentSiteName != null ? " (" + v.currentSiteName + ")" : "")));
        return n;
    }

    /** Operator zgłasza usterkę maszyny – trafia jako alarm do dyspozytora. */
    public void reportFault(long vehicleId, String driverName, String message) {
        VehicleRuntime v = runtime(vehicleId);
        v.fault = true;
        emit(new Alert(vehicleId, driverName != null ? driverName : v.driverName,
                Alert.Type.THEFT, Alert.Severity.CRITICAL,
                "USTERKA zgłoszona przez operatora: " + (message != null && !message.isBlank() ? message : "brak opisu")));
    }

    /** Dyspozytor przydziela (lub anuluje) budowę docelową dla maszyny. */
    public void assignSite(long vehicleId, Long siteId) {
        VehicleRuntime v = runtime(vehicleId);
        v.lock.lock();
        try {
            v.arrivedAlerted = false;
            v.wrongSiteAlerted = false;
            if (siteId == null) {
                v.assignedSiteId = null;
                v.assignedSiteName = null;
                emit(new Alert(vehicleId, v.driverName, Alert.Type.SITE_LEAVE, Alert.Severity.INFO,
                        "Przydział budowy anulowany"));
                return;
            }
            ConstructionSite site = sitesCache.stream()
                    .filter(s -> siteId.equals(s.getId())).findFirst().orElse(null);
            v.assignedSiteId = siteId;
            v.assignedSiteName = site != null ? site.getName() : ("#" + siteId);
            emit(new Alert(vehicleId, v.driverName, Alert.Type.SITE_ENTER, Alert.Severity.INFO,
                    "Przydzielono do budowy: " + v.assignedSiteName));
        } finally {
            v.lock.unlock();
        }
    }

    /** Zwraca przydzieloną budowę (z coords) – dla nawigacji w panelu kierowcy. */
    public ConstructionSite getAssignedSite(long vehicleId) {
        VehicleRuntime v = fleet.get(vehicleId);
        if (v == null || v.assignedSiteId == null) return null;
        return sitesCache.stream().filter(s -> v.assignedSiteId.equals(s.getId())).findFirst().orElse(null);
    }

    /** Wymusza natychmiastowe przeładowanie parametrów maszyny z bazy. */
    public void reloadSpec(long vehicleId) {
        VehicleRuntime v = fleet.get(vehicleId);
        if (v != null) applySpecFromCache(v);
    }

    /** Odnotowanie wykonania serwisu – zeruje licznik "od serwisu". */
    public void markServiced(long vehicleId) {
        VehicleRuntime v = fleet.get(vehicleId);
        if (v == null) return;
        v.lock.lock();
        try {
            v.lastServiceAtHours = v.engineHours();
            v.serviceAlerted = false;
        } finally {
            v.lock.unlock();
        }
        specRepository.findById(vehicleId).flatMap(spec -> {
            spec.setLastServiceAtHours(v.lastServiceAtHours);
            return specRepository.save(spec);
        }).subscribe();
    }

    // =====================================================================
    //  Pomocnicze
    // =====================================================================
    private void emit(Alert a) {
        totalAlerts.increment();
        alertHistory.addLast(a);
        while (alertHistory.size() > ALERT_HISTORY_MAX) alertHistory.pollFirst();
        alertSink.tryEmitNext(a);
        log.info("[ALERT] #{} {} – {}", a.getVehicleId(), a.getSeverity(), a.getMessage());
    }

    private void idleReset(VehicleRuntime v) {
        v.idleSeconds.set(0);
        v.idleAlerted = false;
    }

    private void clearSite(VehicleRuntime v) {
        v.currentSiteId = null;
        v.currentSiteName = null;
        v.enteredAt = null;
        v.openVisitDbId = null;
    }

    /** Buduje (jeszcze niezapisany) obiekt zamknięcia bieżącego pobytu na budowie. */
    private SiteVisit buildCloseVisit(VehicleRuntime v) {
        if (v.openVisitDbId == null || v.enteredAt == null) return null;
        SiteVisit visit = new SiteVisit();
        visit.setId(v.openVisitDbId);
        visit.setVehicleId(v.vehicleId);
        visit.setSiteId(v.currentSiteId);
        visit.setSiteName(v.currentSiteName);
        visit.setEnteredAt(v.enteredAt);
        LocalDateTime now = LocalDateTime.now();
        visit.setLeftAt(now);
        visit.setDurationSeconds(Duration.between(v.enteredAt, now).getSeconds());
        return visit;
    }

    private SiteVisit newOpenVisit(VehicleRuntime v) {
        SiteVisit visit = new SiteVisit();
        visit.setVehicleId(v.vehicleId);
        visit.setSiteId(v.currentSiteId);
        visit.setSiteName(v.currentSiteName);
        visit.setEnteredAt(v.enteredAt);
        visit.setDurationSeconds(0L);
        return visit;
    }

    private void persistClose(VehicleRuntime v, SiteVisit visit) {
        if (visit == null) return;
        visitRepository.save(visit).subscribe();
    }

    private void persistOpen(VehicleRuntime v, SiteVisit visit) {
        if (visit == null) return;
        visitRepository.save(visit).subscribe(saved -> {
            v.lock.lock();
            try {
                // przypnij nadane id, ale tylko jeśli maszyna wciąż jest na tej budowie
                if (v.currentSiteId != null && v.currentSiteId.equals(saved.getSiteId())) {
                    v.openVisitDbId = saved.getId();
                }
            } finally {
                v.lock.unlock();
            }
        });
    }

    private void refreshSites() {
        siteRepository.findAll().collectList()
                .onErrorResume(e -> reactor.core.publisher.Mono.empty())
                .subscribe(list -> this.sitesCache = list);
    }

    private void refreshSpecs() {
        specRepository.findAll().collectList()
                .onErrorResume(e -> reactor.core.publisher.Mono.empty())
                .subscribe(specs -> {
                    for (var spec : specs) {
                        VehicleRuntime v = fleet.get(spec.getVehicleId());
                        if (v != null) applySpec(v, spec.getMachineType(), spec.getServiceIntervalHours(),
                                spec.getBaseEngineHours(), spec.getLastServiceAtHours());
                    }
                });
    }

    private void applySpecFromCache(VehicleRuntime v) {
        specRepository.findById(v.vehicleId).subscribe(spec ->
                applySpec(v, spec.getMachineType(), spec.getServiceIntervalHours(),
                        spec.getBaseEngineHours(), spec.getLastServiceAtHours()));
    }

    private void applySpec(VehicleRuntime v, String type, Double interval, Double base, Double lastService) {
        v.lock.lock();
        try {
            if (type != null) v.machineType = type;
            if (interval != null) v.serviceIntervalHours = interval;
            if (base != null) v.baseEngineHours = base;
            if (lastService != null) v.lastServiceAtHours = lastService;
        } finally {
            v.lock.unlock();
        }
    }

    private boolean isNight(LocalTime t) {
        // Okno nocne przechodzi przez północ (20:00 -> 05:00).
        return t.isAfter(NIGHT_START) || t.isBefore(NIGHT_END);
    }
}
