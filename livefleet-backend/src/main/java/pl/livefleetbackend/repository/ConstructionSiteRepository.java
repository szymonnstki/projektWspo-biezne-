package pl.livefleetbackend.repository;

import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import pl.livefleetbackend.model.ConstructionSite;

public interface ConstructionSiteRepository extends ReactiveCrudRepository<ConstructionSite, Long> {
}
