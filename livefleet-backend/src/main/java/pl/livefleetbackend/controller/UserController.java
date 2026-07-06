package pl.livefleetbackend.controller;

import org.springframework.web.bind.annotation.*;
import pl.livefleetbackend.model.User;
import pl.livefleetbackend.model.Vehicle;
import pl.livefleetbackend.repository.UserRepository;
import pl.livefleetbackend.repository.VehicleRepository;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Flux;

@RestController
@RequestMapping("/api/users")
@CrossOrigin(origins = "*")
public class UserController {

    private final UserRepository userRepository;
    private final VehicleRepository vehicleRepository; // Dodajemy dostęp do pojazdów

    public UserController(UserRepository userRepository, VehicleRepository vehicleRepository) {
        this.userRepository = userRepository;
        this.vehicleRepository = vehicleRepository;
    }
    @GetMapping("/all")
    public Flux<User> getAllUsers() {
        return userRepository.findAll();
    }

    @PostMapping("/login")
    public Mono<User> login(@RequestBody User credentials) {
        return userRepository.findByUsernameAndPassword(credentials.getUsername(), credentials.getPassword());
    }

    @PostMapping("/create")
    public Mono<User> createUser(@RequestBody User newUser) {
        // 1. Automatycznie tworzymy nowy pojazd w systemie dla tego kierowcy
        Vehicle newVehicle = new Vehicle();
        newVehicle.setName("Ciężarówka (" + newUser.getUsername() + ")");
        newVehicle.setLicensePlate("WAW-" + (int)(Math.random() * 9000 + 1000)); // Losowa rejestracja
        newVehicle.setStatus("ACTIVE");

        // 2. Najpierw zapisujemy pojazd w bazie, a gdy baza nada mu ID...
        return vehicleRepository.save(newVehicle)
                .flatMap(savedVehicle -> {
                    // 3. ...przypisujemy to nowe ID do kierowcy i zapisujemy kierowcę!
                    newUser.setVehicleId(savedVehicle.getId());
                    return userRepository.save(newUser);
                });
    }
}