package pl.livefleetbackend.controller;

import org.springframework.web.bind.annotation.*;
import pl.livefleetbackend.model.ConstructionSite;
import pl.livefleetbackend.model.SiteVisit;
import pl.livefleetbackend.repository.ConstructionSiteRepository;
import pl.livefleetbackend.repository.SiteVisitRepository;
import pl.livefleetbackend.repository.VehicleSpecRepository;
import pl.livefleetbackend.service.FleetStateService;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.*;

/**
 * Zarządzanie warstwą domenową firmy budowlanej:
 *  - budowy (obszary geofence),
 *  - parametry maszyn (typ, interwał serwisowy),
 *  - odnotowanie serwisu,
 *  - raport rozliczeniowy: ile godzin dana maszyna pracowała na budowie.
 */
@RestController
@RequestMapping("/api/sites")
@CrossOrigin(origins = "*")
public class SiteController {

    private final ConstructionSiteRepository siteRepository;
    private final SiteVisitRepository visitRepository;
    private final VehicleSpecRepository specRepository;
    private final FleetStateService fleetState;

    public SiteController(ConstructionSiteRepository siteRepository,
                          SiteVisitRepository visitRepository,
                          VehicleSpecRepository specRepository,
                          FleetStateService fleetState) {
        this.siteRepository = siteRepository;
        this.visitRepository = visitRepository;
        this.specRepository = specRepository;
        this.fleetState = fleetState;
    }

    // ---------- BUDOWY ----------
    @GetMapping
    public Flux<ConstructionSite> all() {
        return siteRepository.findAll();
    }

    @PostMapping
    public Mono<ConstructionSite> create(@RequestBody ConstructionSite site) {
        if (site.getRadiusMeters() == null) site.setRadiusMeters(150.0);
        if (site.getActive() == null) site.setActive(true);
        site.setId(null); // wymuś INSERT
        return siteRepository.save(site);
    }

    @DeleteMapping("/{id}")
    public Mono<Void> delete(@PathVariable Long id) {
        return siteRepository.deleteById(id);
    }

    // ---------- PARAMETRY MASZYN ----------
    @PostMapping("/spec")
    public Mono<Integer> setSpec(@RequestBody Map<String, Object> body) {
        Long vehicleId = Long.valueOf(body.get("vehicleId").toString());
        String type = String.valueOf(body.getOrDefault("machineType", "CIEZAROWKA"));
        double interval = toDouble(body.get("serviceIntervalHours"), 250.0);
        double base = toDouble(body.get("baseEngineHours"), 0.0);
        return specRepository.upsert(vehicleId, type, interval, base)
                .doOnSuccess(x -> fleetState.reloadSpec(vehicleId));
    }

    @PostMapping("/serviced/{vehicleId}")
    public Mono<Void> markServiced(@PathVariable Long vehicleId) {
        fleetState.markServiced(vehicleId);
        return Mono.empty();
    }

    // Dyspozytor przydziela maszynie budowę docelową (siteId = null/0 => anuluj).
    @PostMapping("/assign")
    public Mono<Void> assign(@RequestBody Map<String, Object> body) {
        Long vehicleId = Long.valueOf(body.get("vehicleId").toString());
        Object rawSite = body.get("siteId");
        Long siteId = (rawSite == null || rawSite.toString().isBlank() || "0".equals(rawSite.toString()))
                ? null : Long.valueOf(rawSite.toString());
        fleetState.assignSite(vehicleId, siteId);
        return Mono.empty();
    }

    // ---------- RAPORT ROZLICZENIOWY ----------
    // Sumuje czas pobytu maszyn na budowach w zadanym oknie dat.
    @GetMapping("/report")
    public Mono<List<Map<String, Object>>> report(
            @RequestParam(required = false) String startDate,
            @RequestParam(required = false) String endDate) {

        LocalDate start = (startDate != null && !startDate.isEmpty()) ? LocalDate.parse(startDate) : LocalDate.now();
        LocalDate end = (endDate != null && !endDate.isEmpty()) ? LocalDate.parse(endDate) : LocalDate.now();
        if (start.isAfter(end)) { LocalDate t = start; start = end; end = t; }

        LocalDateTime from = start.atStartOfDay();
        LocalDateTime to = end.atTime(LocalTime.MAX);

        return visitRepository.findVisitsBetween(from, to)
                .collectList()
                .map(this::aggregate);
    }

    private List<Map<String, Object>> aggregate(List<SiteVisit> visits) {
        // Grupowanie po (pojazd, budowa) -> suma sekund i liczba pobytów.
        Map<String, Map<String, Object>> grouped = new LinkedHashMap<>();
        for (SiteVisit v : visits) {
            String key = v.getVehicleId() + "#" + v.getSiteId();
            Map<String, Object> row = grouped.computeIfAbsent(key, k -> {
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("vehicleId", v.getVehicleId());
                r.put("siteId", v.getSiteId());
                r.put("siteName", v.getSiteName());
                r.put("seconds", 0L);
                r.put("visits", 0);
                return r;
            });
            long secs = v.getDurationSeconds() != null ? v.getDurationSeconds() : 0L;
            row.put("seconds", (Long) row.get("seconds") + secs);
            row.put("visits", (Integer) row.get("visits") + 1);
        }
        List<Map<String, Object>> out = new ArrayList<>(grouped.values());
        for (Map<String, Object> r : out) {
            long secs = (Long) r.get("seconds");
            r.put("hours", Math.round(secs / 3600.0 * 100) / 100.0);
        }
        out.sort((a, b) -> Long.compare((Long) b.get("seconds"), (Long) a.get("seconds")));
        return out;
    }

    private static double toDouble(Object o, double dflt) {
        if (o == null) return dflt;
        try { return Double.parseDouble(o.toString()); } catch (Exception e) { return dflt; }
    }
}
