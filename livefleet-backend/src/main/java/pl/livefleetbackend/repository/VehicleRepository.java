package pl.livefleetbackend.repository;

import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import pl.livefleetbackend.model.Vehicle;

// Dziedziczymy gotowe metody (save, findAll, findById) w wersji reaktywnej
public interface VehicleRepository extends ReactiveCrudRepository<Vehicle, Long> {
}