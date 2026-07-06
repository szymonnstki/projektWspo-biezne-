package pl.livefleetbackend.repository;

import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import pl.livefleetbackend.model.VehicleSpec;
import reactor.core.publisher.Mono;

public interface VehicleSpecRepository extends ReactiveCrudRepository<VehicleSpec, Long> {

    // Wstaw-lub-aktualizuj parametry maszyny (klucz = vehicle_id).
    // last_service_at_hours celowo zachowujemy (nie nadpisujemy przy edycji typu).
    @Modifying
    @Query("INSERT INTO vehicle_specs (vehicle_id, machine_type, service_interval_hours, base_engine_hours, last_service_at_hours) " +
           "VALUES (:vehicleId, :machineType, :serviceInterval, :baseEngine, 0) " +
           "ON DUPLICATE KEY UPDATE machine_type = VALUES(machine_type), " +
           "service_interval_hours = VALUES(service_interval_hours), " +
           "base_engine_hours = VALUES(base_engine_hours)")
    Mono<Integer> upsert(Long vehicleId, String machineType, Double serviceInterval, Double baseEngine);
}
