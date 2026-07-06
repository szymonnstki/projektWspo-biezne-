package pl.livefleetbackend.repository;

import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import pl.livefleetbackend.model.User;
import reactor.core.publisher.Mono;

public interface UserRepository extends ReactiveCrudRepository<User, Long> {
    // Magia Spring Data - samo napisze zapytanie SQL na podstawie nazwy metody!
    Mono<User> findByUsernameAndPassword(String username, String password);
}