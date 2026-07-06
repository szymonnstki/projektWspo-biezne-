package pl.livefleetbackend.service;

import org.springframework.stereotype.Service;
import pl.livefleetbackend.model.ConstructionSite;

import java.util.List;

/**
 * Logika geofence: liczy odległość na kuli ziemskiej (Haversine)
 * i wskazuje, w obrębie której budowy znajduje się dany punkt.
 *
 * Sprawdzenie odpala się dla każdego pingu GPS, potencjalnie z wielu
 * wątków naraz. Metoda jest bezstanowa (czysta funkcja na przekazanej
 * liście), więc jest w pełni bezpieczna wątkowo.
 */
@Service
public class GeofenceService {

    private static final double EARTH_RADIUS_M = 6_371_000.0;

    /** Odległość między dwoma punktami w metrach. */
    public double distanceMeters(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
        return EARTH_RADIUS_M * c;
    }

    /**
     * Zwraca budowę, w której promieniu znajduje się punkt, albo null.
     * Gdy budów jest dużo, przeszukanie idzie równolegle (parallelStream)
     * – demonstracja zrównoleglenia obliczeń geoprzestrzennych.
     */
    public ConstructionSite findSiteFor(double lat, double lon, List<ConstructionSite> sites) {
        if (sites == null || sites.isEmpty()) return null;

        java.util.stream.Stream<ConstructionSite> stream =
                sites.size() > 32 ? sites.parallelStream() : sites.stream();

        return stream
                .filter(s -> Boolean.TRUE.equals(s.getActive()))
                .filter(s -> distanceMeters(lat, lon, s.getLatitude(), s.getLongitude()) <= s.getRadiusMeters())
                .findFirst()
                .orElse(null);
    }
}
