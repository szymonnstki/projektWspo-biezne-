package pl.livefleetbackend.controller;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import pl.livefleetbackend.dto.Alert;
import pl.livefleetbackend.dto.LiveVehicleState;
import pl.livefleetbackend.model.VehicleLocation;
import pl.livefleetbackend.repository.VehicleLocationRepository;
import pl.livefleetbackend.repository.VehicleRepository;
import pl.livefleetbackend.service.FleetStateService;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/fleet")
@CrossOrigin(origins = "*")
public class FleetController {

    private final VehicleRepository vehicleRepository;
    private final VehicleLocationRepository locationRepository;
    private final FleetStateService fleetState;

    public FleetController(VehicleRepository vehicleRepository,
                           VehicleLocationRepository locationRepository,
                           FleetStateService fleetState) {
        this.vehicleRepository = vehicleRepository;
        this.locationRepository = locationRepository;
        this.fleetState = fleetState;
    }

    // --- STARY strumień surowych pozycji (zgodność wsteczna) ---
    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<VehicleLocation> streamLocations() {
        return Flux.interval(Duration.ofSeconds(2))
                .flatMap(tick -> vehicleRepository.findAll())
                .flatMap(vehicle -> locationRepository.findLatestLocationByVehicleId(vehicle.getId()));
    }

    // --- NOWY strumień: wzbogacony żywy stan floty (budowa, motogodziny, serwis) ---
    @GetMapping(value = "/live", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<List<LiveVehicleState>> streamLive() {
        return Flux.interval(Duration.ofSeconds(2))
                .map(tick -> fleetState.snapshot());
    }

    // --- NOWY strumień alarmów (kradzież / przestój / serwis / geofence) ---
    @GetMapping(value = "/alerts", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<Alert> streamAlerts() {
        return fleetState.alertStream();
    }

    @GetMapping("/stats")
    public Mono<Map<String, Object>> stats() {
        return Mono.just(fleetState.stats());
    }

    // Odbiór pingu od kierowcy: zapis do historii (DB) + wpięcie w silnik floty.
    @PostMapping("/location")
    public Mono<VehicleLocation> updateLocation(@RequestBody VehicleLocation location) {
        location.setTimestamp(LocalDateTime.now());

        fleetState.ingest(
                location.getVehicleId(),
                location.getDriverName(),
                location.getDriverPhone(),
                location.getLatitude() != null ? location.getLatitude() : 0.0,
                location.getLongitude() != null ? location.getLongitude() : 0.0,
                location.getSpeed() != null ? location.getSpeed() : 0.0,
                location.getStatus()
        );

        return locationRepository.save(location);
    }

    // --- AKCJE OPERATORA z panelu kierowcy ---
    @PostMapping("/activity")
    public Mono<Void> setActivity(@RequestBody Map<String, Object> body) {
        long vehicleId = Long.parseLong(body.get("vehicleId").toString());
        String activity = String.valueOf(body.getOrDefault("activity", "JAZDA"));
        fleetState.setActivity(vehicleId, activity);
        return Mono.empty();
    }

    @PostMapping("/load")
    public Mono<Map<String, Object>> addLoad(@RequestBody Map<String, Object> body) {
        long vehicleId = Long.parseLong(body.get("vehicleId").toString());
        String driver = body.get("driverName") != null ? body.get("driverName").toString() : null;
        int count = fleetState.addLoad(vehicleId, driver);
        return Mono.just(Map.of("loadCount", count));
    }

    @PostMapping("/fault")
    public Mono<Void> reportFault(@RequestBody Map<String, Object> body) {
        long vehicleId = Long.parseLong(body.get("vehicleId").toString());
        String driver = body.get("driverName") != null ? body.get("driverName").toString() : null;
        String message = body.get("message") != null ? body.get("message").toString() : null;
        fleetState.reportFault(vehicleId, driver, message);
        return Mono.empty();
    }

    // Kierowca pobiera swój cel (przydzieloną budowę) do nawigacji.
    @GetMapping("/assignment/{vehicleId}")
    public Mono<Map<String, Object>> getAssignment(@PathVariable Long vehicleId) {
        var site = fleetState.getAssignedSite(vehicleId);
        if (site == null) return Mono.just(Map.of());
        return Mono.just(Map.of(
                "siteId", site.getId(),
                "siteName", site.getName(),
                "latitude", site.getLatitude(),
                "longitude", site.getLongitude()
        ));
    }

    @GetMapping("/history/{vehicleId}")
    public Flux<VehicleLocation> getVehicleHistory(
            @PathVariable Long vehicleId,
            @RequestParam(required = false) String startDate,
            @RequestParam(required = false) String endDate) {

        LocalDate start = (startDate != null && !startDate.isEmpty()) ? LocalDate.parse(startDate) : LocalDate.now();
        LocalDate end = (endDate != null && !endDate.isEmpty()) ? LocalDate.parse(endDate) : LocalDate.now();

        if (start.isAfter(end)) {
            LocalDate temp = start;
            start = end;
            end = temp;
        }

        LocalDateTime startOfDay = start.atStartOfDay();
        LocalDateTime endOfDay = end.atTime(LocalTime.MAX);

        return locationRepository.findByVehicleIdAndTimestampBetweenOrderByTimestampAsc(vehicleId, startOfDay, endOfDay);
    }
}
