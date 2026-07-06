package pl.livefleetbackend.dto;

/**
 * Migawka (snapshot) żywego stanu maszyny wysyłana do panelu dyspozytora
 * przez strumień SSE /api/fleet/live. Budowana atomowo z danych
 * współdzielonego rejestru w FleetStateService.
 */
public class LiveVehicleState {

    private Long vehicleId;
    private String driverName;
    private String driverPhone;
    private Double latitude;
    private Double longitude;
    private Double speed;
    private String status;          // ONLINE / OFFLINE
    private String machineType;

    private Long currentSiteId;     // null = poza jakąkolwiek budową
    private String currentSiteName;
    private boolean onSite;

    private double engineHours;     // motogodziny (licznik silnika)
    private long idleSeconds;       // ile trwa aktualny przestój na jałowym biegu
    private boolean idle;

    private double hoursSinceService;
    private double serviceIntervalHours;
    private boolean serviceDue;

    private String activity;        // co robi operator: JAZDA / PRACA / ZALADUNEK / ...
    private int loadCount;          // liczba wykonanych kursów (np. wywrotka)
    private boolean fault;          // zgłoszona usterka

    private Long assignedSiteId;    // budowa docelowa przydzielona przez dyspozytora
    private String assignedSiteName;
    private boolean onAssignedSite; // czy maszyna jest na przydzielonej budowie

    public Long getVehicleId() { return vehicleId; }
    public void setVehicleId(Long vehicleId) { this.vehicleId = vehicleId; }

    public String getDriverName() { return driverName; }
    public void setDriverName(String driverName) { this.driverName = driverName; }

    public String getDriverPhone() { return driverPhone; }
    public void setDriverPhone(String driverPhone) { this.driverPhone = driverPhone; }

    public Double getLatitude() { return latitude; }
    public void setLatitude(Double latitude) { this.latitude = latitude; }

    public Double getLongitude() { return longitude; }
    public void setLongitude(Double longitude) { this.longitude = longitude; }

    public Double getSpeed() { return speed; }
    public void setSpeed(Double speed) { this.speed = speed; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getMachineType() { return machineType; }
    public void setMachineType(String machineType) { this.machineType = machineType; }

    public Long getCurrentSiteId() { return currentSiteId; }
    public void setCurrentSiteId(Long currentSiteId) { this.currentSiteId = currentSiteId; }

    public String getCurrentSiteName() { return currentSiteName; }
    public void setCurrentSiteName(String currentSiteName) { this.currentSiteName = currentSiteName; }

    public boolean isOnSite() { return onSite; }
    public void setOnSite(boolean onSite) { this.onSite = onSite; }

    public double getEngineHours() { return engineHours; }
    public void setEngineHours(double engineHours) { this.engineHours = engineHours; }

    public long getIdleSeconds() { return idleSeconds; }
    public void setIdleSeconds(long idleSeconds) { this.idleSeconds = idleSeconds; }

    public boolean isIdle() { return idle; }
    public void setIdle(boolean idle) { this.idle = idle; }

    public double getHoursSinceService() { return hoursSinceService; }
    public void setHoursSinceService(double hoursSinceService) { this.hoursSinceService = hoursSinceService; }

    public double getServiceIntervalHours() { return serviceIntervalHours; }
    public void setServiceIntervalHours(double serviceIntervalHours) { this.serviceIntervalHours = serviceIntervalHours; }

    public boolean isServiceDue() { return serviceDue; }
    public void setServiceDue(boolean serviceDue) { this.serviceDue = serviceDue; }

    public String getActivity() { return activity; }
    public void setActivity(String activity) { this.activity = activity; }

    public int getLoadCount() { return loadCount; }
    public void setLoadCount(int loadCount) { this.loadCount = loadCount; }

    public boolean isFault() { return fault; }
    public void setFault(boolean fault) { this.fault = fault; }

    public Long getAssignedSiteId() { return assignedSiteId; }
    public void setAssignedSiteId(Long assignedSiteId) { this.assignedSiteId = assignedSiteId; }

    public String getAssignedSiteName() { return assignedSiteName; }
    public void setAssignedSiteName(String assignedSiteName) { this.assignedSiteName = assignedSiteName; }

    public boolean isOnAssignedSite() { return onAssignedSite; }
    public void setOnAssignedSite(boolean onAssignedSite) { this.onAssignedSite = onAssignedSite; }
}
