package pl.livefleetbackend.model;


import org.springframework.data.annotation.Id;
import org.springframework.data.relational.core.mapping.Table;

@Table("vehicles") // Mówi Springowi: "Ta klasa to tabela 'vehicles' w MySQL"
public class Vehicle {
    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getLicensePlate() {
        return licensePlate;
    }

    public void setLicensePlate(String licensePlate) {
        this.licensePlate = licensePlate;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    @Id // Klucz główny (Pamiętaj: importuj z org.springframework.data.annotation.Id)
    private Long id;

    private String name;
    private String licensePlate;
    private String status;
}