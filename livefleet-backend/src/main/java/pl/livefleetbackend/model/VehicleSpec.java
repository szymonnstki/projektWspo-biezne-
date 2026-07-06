package pl.livefleetbackend.model;

import org.springframework.data.annotation.Id;
import org.springframework.data.relational.core.mapping.Table;

/**
 * Parametry maszyny budowlanej: typ sprzętu, interwał serwisowy
 * (w motogodzinach) oraz stan licznika. Trzymane osobno od tabeli
 * vehicles, żeby nie modyfikować istniejącego schematu.
 */
@Table("vehicle_specs")
public class VehicleSpec {

    @Id
    private Long vehicleId;
    private String machineType;          // KOPARKA / BETONIARKA / WYWROTKA / CIEZAROWKA / DZWIG
    private Double serviceIntervalHours; // co ile motogodzin serwis
    private Double baseEngineHours;      // stan licznika przy wdrożeniu
    private Double lastServiceAtHours;   // stan licznika przy ostatnim serwisie

    public Long getVehicleId() { return vehicleId; }
    public void setVehicleId(Long vehicleId) { this.vehicleId = vehicleId; }

    public String getMachineType() { return machineType; }
    public void setMachineType(String machineType) { this.machineType = machineType; }

    public Double getServiceIntervalHours() { return serviceIntervalHours; }
    public void setServiceIntervalHours(Double serviceIntervalHours) { this.serviceIntervalHours = serviceIntervalHours; }

    public Double getBaseEngineHours() { return baseEngineHours; }
    public void setBaseEngineHours(Double baseEngineHours) { this.baseEngineHours = baseEngineHours; }

    public Double getLastServiceAtHours() { return lastServiceAtHours; }
    public void setLastServiceAtHours(Double lastServiceAtHours) { this.lastServiceAtHours = lastServiceAtHours; }
}
