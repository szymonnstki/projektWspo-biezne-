package pl.livefleetbackend.repository;

import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import pl.livefleetbackend.model.VehicleLocation;
import reactor.core.publisher.Flux;

import java.time.LocalDateTime;

public interface VehicleLocationRepository extends ReactiveCrudRepository<VehicleLocation, Long> {

    // Niestandardowe zapytanie: Pobiera ostatnią znaną pozycję dla danego pojazdu
    @Query("SELECT * FROM vehicle_locations WHERE vehicle_id = :vehicleId ORDER BY timestamp DESC LIMIT 1")
    Flux<VehicleLocation> findLatestLocationByVehicleId(Long vehicleId);
    Flux<VehicleLocation> findByVehicleIdOrderByTimestampAsc(Long vehicleId);
    Flux<VehicleLocation> findByVehicleIdAndTimestampBetweenOrderByTimestampAsc(Long vehicleId, LocalDateTime start, LocalDateTime end);
}