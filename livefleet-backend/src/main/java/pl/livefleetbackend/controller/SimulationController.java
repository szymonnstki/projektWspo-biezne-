package pl.livefleetbackend.controller;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.*;
import pl.livefleetbackend.repository.VehicleSpecRepository;
import pl.livefleetbackend.service.FleetStateService;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * SYMULATOR FLOTY – demonstracja współbieżności.
 *
 * Uruchamia pulę wątków, w której KAŻDA wirtualna maszyna działa na
 * własnym wątku i niezależnie wysyła pingi GPS do współdzielonego
 * rejestru (FleetStateService.ingest). Dzięki temu:
 *   - widać, że wiele wątków bezpiecznie zapisuje wspólny stan
 *     (ConcurrentHashMap + ReentrantLock w VehicleRuntime),
 *   - panel dyspozytora "ożywa" bez potrzeby prawdziwych telefonów,
 *   - łatwo pokazać geofencing, motogodziny i alarm o jałowym biegu.
 */
@RestController
@RequestMapping("/api/sim")
@CrossOrigin(origins = "*")
public class SimulationController {

    private static final Logger log = LoggerFactory.getLogger(SimulationController.class);

    private final FleetStateService fleetState;
    private final VehicleSpecRepository specRepository;

    // Centra przykładowych budów z schema.sql (maszyny kręcą się wokół nich).
    private static final double[][] SITES = {
            {51.7592, 19.4560},   // Osiedle Słoneczne
            {51.7700, 19.4300},   // Most Zachodni
            {51.7500, 19.5000}    // Baza / Magazyn
    };
    private static final String[] TYPES = {"KOPARKA", "BETONIARKA", "WYWROTKA", "DZWIG", "CIEZAROWKA"};
    private static final long SIM_ID_BASE = 90000; // wirtualne id, nie kolidują z prawdziwymi

    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile ExecutorService pool;
    private volatile int activeCount = 0;

    public SimulationController(FleetStateService fleetState, VehicleSpecRepository specRepository) {
        this.fleetState = fleetState;
        this.specRepository = specRepository;
    }

    @PostMapping("/start")
    public Mono<Map<String, Object>> start(@RequestParam(defaultValue = "6") int count) {
        if (running.compareAndSet(false, true)) {
            int n = Math.max(1, Math.min(count, 50));
            activeCount = n;
            // Pula wątków: jeden wątek na wirtualną maszynę.
            pool = Executors.newFixedThreadPool(n, r -> {
                Thread t = new Thread(r, "sim-machine");
                t.setDaemon(true);
                return t;
            });
            for (int i = 0; i < n; i++) {
                final int idx = i;
                long vehicleId = SIM_ID_BASE + i;
                String type = TYPES[i % TYPES.length];
                // Nadaj wirtualnej maszynie typ i interwał serwisowy.
                specRepository.upsert(vehicleId, type, 250.0, 0.0).subscribe();
                pool.submit(() -> runMachine(vehicleId, type, idx));
            }
            log.info("Symulacja floty: uruchomiono {} wątków-maszyn.", n);
        }
        return status();
    }

    @PostMapping("/stop")
    public Mono<Map<String, Object>> stop() {
        if (running.compareAndSet(true, false)) {
            // Wyślij OFFLINE dla każdej maszyny i zamknij pulę.
            for (int i = 0; i < activeCount; i++) {
                long vehicleId = SIM_ID_BASE + i;
                fleetState.ingest(vehicleId, "SYM-" + vehicleId, "—", 0, 0, 0, "OFFLINE");
            }
            if (pool != null) pool.shutdownNow();
            log.info("Symulacja floty zatrzymana.");
        }
        return status();
    }

    @GetMapping("/status")
    public Mono<Map<String, Object>> status() {
        return Mono.just(Map.of("running", running.get(), "machines", activeCount));
    }

    /** Pętla życia jednej wirtualnej maszyny (wykonywana na osobnym wątku). */
    private void runMachine(long vehicleId, String type, int idx) {
        double[] base = SITES[idx % SITES.length];
        double lat = base[0], lon = base[1];
        // Co czwarta maszyna "stoi na jałowym biegu" -> wywoła alarm o przestoju.
        boolean idler = (idx % 4 == 0);
        String driver = type + "-" + (idx + 1);

        try {
            while (running.get() && !Thread.currentThread().isInterrupted()) {
                ThreadLocalRandom rnd = ThreadLocalRandom.current();
                double speed;
                if (idler) {
                    speed = 0.0; // silnik pracuje, ale maszyna nie jedzie
                } else {
                    // losowy spacer wokół budowy (mały dryf pozycji)
                    lat += (rnd.nextDouble() - 0.5) * 0.0006;
                    lon += (rnd.nextDouble() - 0.5) * 0.0006;
                    speed = rnd.nextDouble(2, 25);
                }
                fleetState.ingest(vehicleId, driver, "500-100-" + (100 + idx),
                        lat, lon, speed, "OK");

                Thread.sleep(1500 + rnd.nextInt(1000)); // ping co ~1.5–2.5 s
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
