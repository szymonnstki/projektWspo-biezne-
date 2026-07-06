-- =====================================================================
--  LiveFleet – schemat rozszerzeń domenowych (firma budowlana)
--  Uruchamiane automatycznie przy starcie (spring.sql.init.mode=always).
--  Wszystkie polecenia są idempotentne (CREATE TABLE IF NOT EXISTS),
--  więc można je odpalać wielokrotnie bez psucia istniejących danych.
-- =====================================================================

-- Budowy / place budowy (obszary geofence)
CREATE TABLE IF NOT EXISTS construction_sites (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    name           VARCHAR(200) NOT NULL,
    latitude       DOUBLE       NOT NULL,
    longitude      DOUBLE       NOT NULL,
    radius_meters  DOUBLE       NOT NULL DEFAULT 150,
    active         BOOLEAN      NOT NULL DEFAULT TRUE
);

-- Historia pobytu maszyny na budowie (wjazd/wyjazd) – podstawa rozliczeń
CREATE TABLE IF NOT EXISTS site_visits (
    id               BIGINT AUTO_INCREMENT PRIMARY KEY,
    vehicle_id       BIGINT       NOT NULL,
    site_id          BIGINT       NOT NULL,
    site_name        VARCHAR(200),
    entered_at       DATETIME     NOT NULL,
    left_at          DATETIME     NULL,
    duration_seconds BIGINT       NOT NULL DEFAULT 0
);

-- Parametry maszyny (typ, interwał serwisowy, stan licznika motogodzin)
-- Trzymane osobno, żeby nie robić ALTER na istniejącej tabeli vehicles.
CREATE TABLE IF NOT EXISTS vehicle_specs (
    vehicle_id             BIGINT PRIMARY KEY,
    machine_type           VARCHAR(40)  NOT NULL DEFAULT 'CIEZAROWKA',
    service_interval_hours DOUBLE       NOT NULL DEFAULT 250,
    base_engine_hours      DOUBLE       NOT NULL DEFAULT 0,
    last_service_at_hours  DOUBLE       NOT NULL DEFAULT 0
);

-- Przykładowe budowy (rejon Łodzi) – tu też lądują maszyny z symulatora floty.
INSERT INTO construction_sites (id, name, latitude, longitude, radius_meters, active)
SELECT * FROM (SELECT 1 AS id, 'Budowa Osiedle Słoneczne' AS name, 51.7592 AS latitude, 19.4560 AS longitude, 160 AS radius_meters, TRUE AS active) AS t
WHERE NOT EXISTS (SELECT 1 FROM construction_sites WHERE id = 1);

INSERT INTO construction_sites (id, name, latitude, longitude, radius_meters, active)
SELECT * FROM (SELECT 2, 'Budowa Most Zachodni', 51.7700, 19.4300, 200, TRUE) AS t
WHERE NOT EXISTS (SELECT 1 FROM construction_sites WHERE id = 2);

INSERT INTO construction_sites (id, name, latitude, longitude, radius_meters, active)
SELECT * FROM (SELECT 3, 'Baza / Magazyn Sprzętu', 51.7500, 19.5000, 130, TRUE) AS t
WHERE NOT EXISTS (SELECT 1 FROM construction_sites WHERE id = 3);
