package pl.livefleetbackend.model;

import org.springframework.data.annotation.Id;
import org.springframework.data.relational.core.mapping.Table;

import java.time.LocalDateTime;

/**
 * Zapis pobytu maszyny na budowie: od wjazdu do wyjazdu.
 * Na tej podstawie budujemy raport "ile godzin dana maszyna
 * przepracowała na danej budowie" (rozliczenia sprzętu).
 */
@Table("site_visits")
public class SiteVisit {

    @Id
    private Long id;
    private Long vehicleId;
    private Long siteId;
    private String siteName;
    private LocalDateTime enteredAt;
    private LocalDateTime leftAt;
    private Long durationSeconds;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getVehicleId() { return vehicleId; }
    public void setVehicleId(Long vehicleId) { this.vehicleId = vehicleId; }

    public Long getSiteId() { return siteId; }
    public void setSiteId(Long siteId) { this.siteId = siteId; }

    public String getSiteName() { return siteName; }
    public void setSiteName(String siteName) { this.siteName = siteName; }

    public LocalDateTime getEnteredAt() { return enteredAt; }
    public void setEnteredAt(LocalDateTime enteredAt) { this.enteredAt = enteredAt; }

    public LocalDateTime getLeftAt() { return leftAt; }
    public void setLeftAt(LocalDateTime leftAt) { this.leftAt = leftAt; }

    public Long getDurationSeconds() { return durationSeconds; }
    public void setDurationSeconds(Long durationSeconds) { this.durationSeconds = durationSeconds; }
}
