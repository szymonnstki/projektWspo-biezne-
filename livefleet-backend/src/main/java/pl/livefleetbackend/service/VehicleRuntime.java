package pl.livefleetbackend.service;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Współdzielony, mutowalny stan JEDNEJ maszyny w rejestrze floty.
 *
 * Dostęp do tego obiektu jest współbieżny:
 *   - wątki webowe (WebFlux) wołają ingest() gdy przychodzi ping GPS,
 *   - wątek silnika w tle (scheduler) co sekundę nalicza motogodziny,
 *     wykrywa przestoje, kradzież i serwis,
 *   - wątki SSE czytają migawkę do panelu dyspozytora.
 *
 * Dlatego każda operacja składana (read-modify-write) idzie pod
 * jawnym zamkiem {@link ReentrantLock}, a liczniki narastające
 * trzymane są w typach atomowych.
 */
public class VehicleRuntime {

    /** Jawny zamek chroniący spójność pól przy złożonych aktualizacjach. */
    final ReentrantLock lock = new ReentrantLock();

    final long vehicleId;

    // --- dane opisowe (ustawiane rzadko) ---
    volatile String driverName = "—";
    volatile String driverPhone = "—";
    volatile String machineType = "CIEZAROWKA";
    volatile double baseEngineHours = 0.0;
    volatile double serviceIntervalHours = 250.0;
    volatile double lastServiceAtHours = 0.0;

    // --- dane pozycyjne (chronione zamkiem) ---
    volatile Double latitude;
    volatile Double longitude;
    volatile double speed = 0.0;
    volatile long lastPingMs = 0L;
    volatile boolean online = false;

    // --- geofence ---
    volatile Long currentSiteId;
    volatile String currentSiteName;
    volatile Long openVisitDbId;          // id otwartego wpisu site_visits
    volatile java.time.LocalDateTime enteredAt;

    // --- liczniki narastające (atomowe) ---
    final AtomicLong engineSeconds = new AtomicLong(0);   // motogodziny * 3600
    final AtomicLong idleSeconds = new AtomicLong(0);     // bieżący ciąg jałowego biegu

    // --- akcje operatora ---
    volatile String activity = "JAZDA";           // aktualna czynność operatora
    final AtomicInteger loadCount = new AtomicInteger(0); // liczba kursów
    volatile boolean fault = false;               // zgłoszona usterka

    // --- przydział zadania (ustawiany przez dyspozytora) ---
    volatile Long assignedSiteId;                 // budowa docelowa
    volatile String assignedSiteName;
    boolean arrivedAlerted = false;               // dedup alarmu "dotarła"
    boolean wrongSiteAlerted = false;             // dedup alarmu "zła budowa"

    // --- flagi antyduplikacyjne alarmów (chronione zamkiem) ---
    boolean idleAlerted = false;
    boolean theftAlerted = false;
    boolean serviceAlerted = false;

    public VehicleRuntime(long vehicleId) {
        this.vehicleId = vehicleId;
    }

    /** Aktualny stan licznika motogodzin (baza + naliczone sekundy). */
    double engineHours() {
        return baseEngineHours + engineSeconds.get() / 3600.0;
    }

    double hoursSinceService() {
        return Math.max(0.0, engineHours() - lastServiceAtHours);
    }

    boolean serviceDue() {
        return hoursSinceService() >= serviceIntervalHours;
    }
}
