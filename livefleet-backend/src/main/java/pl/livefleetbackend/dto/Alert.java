package pl.livefleetbackend.dto;

import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Zdarzenie/alarm generowany przez silnik floty (wątek w tle):
 * wjazd/wyjazd z budowy, przestój na jałowym biegu, ruch po godzinach
 * (kradzież), zbliżający się serwis. Obiekt niemutowalny – bezpieczny
 * do przekazywania między wątkami (producent -> konsumenci SSE).
 */
public class Alert {

    private static final AtomicLong SEQ = new AtomicLong(0);

    public enum Type { SITE_ENTER, SITE_LEAVE, IDLE, THEFT, SERVICE_DUE }
    public enum Severity { INFO, WARN, CRITICAL }

    private final long id;
    private final LocalDateTime timestamp;
    private final Long vehicleId;
    private final String driverName;
    private final Type type;
    private final Severity severity;
    private final String message;

    public Alert(Long vehicleId, String driverName, Type type, Severity severity, String message) {
        this.id = SEQ.incrementAndGet();
        this.timestamp = LocalDateTime.now();
        this.vehicleId = vehicleId;
        this.driverName = driverName;
        this.type = type;
        this.severity = severity;
        this.message = message;
    }

    public long getId() { return id; }
    public LocalDateTime getTimestamp() { return timestamp; }
    public Long getVehicleId() { return vehicleId; }
    public String getDriverName() { return driverName; }
    public String getType() { return type.name(); }
    public String getSeverity() { return severity.name(); }
    public String getMessage() { return message; }
}
