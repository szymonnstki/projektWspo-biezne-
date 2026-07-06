package pl.livefleetbackend.model;

import org.springframework.data.annotation.Id;
import org.springframework.data.relational.core.mapping.Table;

/**
 * Budowa / plac budowy. Definiuje okrągły obszar geofence
 * (środek + promień w metrach), w którym pracują maszyny.
 */
@Table("construction_sites")
public class ConstructionSite {

    @Id
    private Long id;
    private String name;
    private Double latitude;
    private Double longitude;
    private Double radiusMeters;
    private Boolean active;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public Double getLatitude() { return latitude; }
    public void setLatitude(Double latitude) { this.latitude = latitude; }

    public Double getLongitude() { return longitude; }
    public void setLongitude(Double longitude) { this.longitude = longitude; }

    public Double getRadiusMeters() { return radiusMeters; }
    public void setRadiusMeters(Double radiusMeters) { this.radiusMeters = radiusMeters; }

    public Boolean getActive() { return active; }
    public void setActive(Boolean active) { this.active = active; }
}
