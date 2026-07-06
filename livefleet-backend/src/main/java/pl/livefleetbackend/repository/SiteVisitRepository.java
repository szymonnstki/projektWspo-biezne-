package pl.livefleetbackend.repository;

import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import pl.livefleetbackend.model.SiteVisit;
import reactor.core.publisher.Flux;

import java.time.LocalDateTime;

public interface SiteVisitRepository extends ReactiveCrudRepository<SiteVisit, Long> {

    Flux<SiteVisit> findByVehicleIdOrderByEnteredAtAsc(Long vehicleId);

    // Raport rozliczeniowy: wszystkie zamknięte wpisy w danym oknie czasowym.
    @Query("SELECT * FROM site_visits WHERE entered_at BETWEEN :start AND :end ORDER BY entered_at ASC")
    Flux<SiteVisit> findVisitsBetween(LocalDateTime start, LocalDateTime end);
}
