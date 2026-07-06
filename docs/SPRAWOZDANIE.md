# Sprawozdanie z projektu — LiveFleet

**System śledzenia i zarządzania flotą maszyn firmy budowlanej**

| | |
|---|---|
| **Przedmiot** | Programowanie Współbieżne |
| **Autor** | Szymon ____________ (nr indeksu: __________) |
| **Data** | 6 lipca 2026 |
| **Repozytorium** | `livefleet-backend` (Spring Boot / WebFlux) + `livefleet-frontend` (React / Vite) |

---

## Spis treści
1. [Cel i kontekst projektu](#1-cel-i-kontekst-projektu)
2. [Zakres funkcjonalny](#2-zakres-funkcjonalny)
3. [Architektura systemu](#3-architektura-systemu)
4. [Model współbieżności (część kluczowa)](#4-model-współbieżności-część-kluczowa)
5. [Model danych](#5-model-danych)
6. [Funkcje domenowe](#6-funkcje-domenowe)
7. [Warstwa kliencka, GPS i PWA](#7-warstwa-kliencka-gps-i-pwa)
8. [Komunikacja i API](#8-komunikacja-i-api)
9. [Uruchomienie i wdrożenie](#9-uruchomienie-i-wdrożenie)
10. [Testy i weryfikacja](#10-testy-i-weryfikacja)
11. [Napotkane problemy i ich rozwiązania](#11-napotkane-problemy-i-ich-rozwiązania)
12. [Możliwości dalszego rozwoju](#12-możliwości-dalszego-rozwoju)
13. [Podsumowanie](#13-podsumowanie)

---

## 1. Cel i kontekst projektu

Celem projektu było zbudowanie aplikacji do **śledzenia i zarządzania flotą pojazdów oraz maszyn** dedykowanej **lokalnej firmie budowlanej**. W odróżnieniu od generycznych trackerów GPS (których na rynku są setki), system odpowiada na **konkretne problemy branży budowlanej**:

- rozliczanie pracy sprzętu na poszczególnych **budowach** (a nie tylko śledzenie „gdzie jest samochód"),
- ewidencja **motogodzin** (czas pracy silnika) zamiast wyłącznie kilometrów — koparka przez cały dzień przejedzie 300 m, ale przepracuje 8 godzin,
- wykrywanie **przestojów na jałowym biegu** (marnowanie paliwa), **ruchu po godzinach pracy** (możliwa kradzież sprzętu z placu) oraz zbliżających się **przeglądów serwisowych**,
- **przydzielanie maszyn do budów** przez dyspozytora i weryfikacja, czy maszyna dotarła tam, gdzie miała.

Z punktu widzenia przedmiotu **Programowanie Współbieżne** projekt realizuje klasyczny scenariusz: **wielu producentów** (kierowcy wysyłający pozycje GPS) aktualizuje **współdzielony stan** odczytywany równolegle przez **wielu konsumentów** (panel dyspozytora), przy jednoczesnej pracy **wątku przetwarzającego w tle**. Wymusiło to zastosowanie mechanizmów synchronizacji, struktur współbieżnych i wzorca producent–konsument.

---

## 2. Zakres funkcjonalny

System obsługuje dwie role użytkownika, rozróżniane po polu `role` przy logowaniu:

### Panel Dyspozytora (ADMIN)
- mapa całej floty na żywo (pozycje maszyn, typy, statusy),
- zarządzanie **budowami** (dodawanie klikiem na mapie, promień geofence, usuwanie),
- **przydzielanie budowy docelowej** każdej maszynie + status realizacji (na miejscu / w drodze / zła budowa),
- **feed alarmów na żywo** (kradzież, przestój, serwis, wjazd/zjazd z budowy),
- **raport rozliczeniowy** — ile godzin dana maszyna przepracowała na danej budowie,
- ustawianie typu maszyny i odnotowanie wykonania serwisu,
- **generator symulacji floty** (uruchamia wirtualne maszyny — demonstracja współbieżności),
- historia tras.

### Panel Kierowcy / Operatora (DRIVER)
- śledzenie własnej pozycji GPS z filtrowaniem szumu,
- **cel od dyspozytora** (przydzielona budowa) + nawigacja (Mapy Google),
- **akcje operatora**: wybór czynności (jazda / praca / załadunek / rozładunek / tankowanie / postój), licznik kursów, zgłoszenie usterki,
- podtrzymanie ekranu (Wake Lock), praca jako aplikacja PWA.

![Rysunek 1: Panel Dyspozytora — mapa floty, lista maszyn z motogodzinami i statusem budów](screenshots/01-dyspozytor-mapa.png)

![Rysunek 2: Panel Kierowcy na telefonie — cel od dyspozytora, akcje operatora, status GPS](screenshots/02-kierowca-panel.png)

---

## 3. Architektura systemu

System składa się z trzech warstw:

```
   TELEFON KIEROWCY                  KOMPUTER (serwer)                  PRZEGLĄDARKA DYSPOZYTORA
 ┌──────────────────┐   HTTPS    ┌────────────────────────────┐   SSE  ┌──────────────────────┐
 │  React (PWA)      │──ping GPS─▶│  Spring Boot / WebFlux      │──live─▶│  React (mapa floty)   │
 │  Panel kierowcy   │◀─cel/przy.─│  :8080                      │──alarm▶│  Panel dyspozytora    │
 └──────────────────┘            │   ├─ FleetStateService (RAM) │        └──────────────────────┘
        (tunel HTTPS)            │   └─ silnik w tle (wątki)    │
                                 │            │                 │
                                 │        R2DBC (reaktywnie)    │
                                 │            ▼                 │
                                 │         MySQL fleet_db       │
                                 └────────────────────────────┘
```

### Stos technologiczny

| Warstwa | Technologia |
|---|---|
| Backend | **Java 17+**, **Spring Boot 4.0.4**, **Spring WebFlux** (reaktywny, non-blocking) |
| Dostęp do bazy | **Spring Data R2DBC** (reaktywny sterownik `r2dbc-mysql`) |
| Baza danych | **MySQL** (`fleet_db`) |
| Frontend | **React 19**, **Vite 8**, **Leaflet / react-leaflet** (mapy) |
| Komunikacja czasu rzeczywistego | **Server-Sent Events (SSE)** przez `text/event-stream` |
| Wdrożenie/demo | skrypty `.bat`, tunel HTTPS **cloudflared** |

### Kluczowa decyzja architektoniczna: stan w pamięci
Żywy stan floty (pozycje, motogodziny, przydziały, alarmy) trzymany jest **w pamięci RAM** w komponencie `FleetStateService`, a nie w bazie. Powody:
1. **To jest sedno współbieżności** — współdzielony, mutowalny stan aktualizowany równolegle wymaga jawnej synchronizacji, co jest głównym tematem przedmiotu.
2. **Wydajność** — odczyt/zapis stanu na żywo (kilka razy na sekundę na maszynę) w pamięci jest o rzędy wielkości szybszy niż w bazie.

Do bazy trafiają jedynie dane **historyczne** wymagające trwałości: pozycje do historii tras oraz **pobyty na budowach** (`site_visits`) będące podstawą raportu rozliczeniowego.

---

## 4. Model współbieżności (część kluczowa)

To centralny element projektu. Poniżej opisano, **jakie zjawiska współbieżne występują**, **jakie mechanizmy je obsługują** i **dlaczego są bezpieczne**.

### 4.1. Uczestnicy (wątki) i ich role

| Uczestnik | Kto/co | Rola we wzorcu |
|---|---|---|
| **Producenci** | wielu kierowców + generator symulacji | wysyłają pingi GPS → `FleetStateService.ingest()` |
| **Wątek silnika** | dedykowana pula `ScheduledExecutorService` (wątek `fleet-engine`) | co 1 s przelicza motogodziny, przestoje, kradzież, serwis |
| **Konsumenci** | panele dyspozytorów | odczytują migawkę stanu (SSE `/live`) i strumień alarmów (SSE `/alerts`) |
| **Pula maszyn (symulacja)** | `ExecutorService` (wątek na maszynę) | każdy wątek niezależnie generuje pingi |

Wszyscy oni operują na **jednym współdzielonym rejestrze** `ConcurrentHashMap<Long, VehicleRuntime>`.

### 4.2. Zastosowane mechanizmy współbieżności

| Mechanizm | Gdzie (klasa/pole) | Po co |
|---|---|---|
| `ConcurrentHashMap` | `FleetStateService.fleet` | rejestr floty — bezpieczny współbieżny dostęp i iteracja bez blokowania całości |
| `ReentrantLock` (jawny) | `VehicleRuntime.lock` | ochrona **sekcji krytycznej** przy złożonych aktualizacjach stanu jednej maszyny (read-modify-write) |
| `AtomicLong` | `VehicleRuntime.engineSeconds`, `idleSeconds` | atomowe liczniki narastające (motogodziny, przestój) |
| `AtomicInteger` | `VehicleRuntime.loadCount` | atomowy licznik kursów |
| `LongAdder` | `FleetStateService.totalEngineSeconds`, `totalIdleSeconds`, `totalAlerts` | liczniki globalne o wysokiej częstości zapisu (LongAdder skaluje się lepiej niż AtomicLong pod dużą kontencją) |
| `AtomicLong` (sekwencja) | `Alert.SEQ` | generowanie unikalnych identyfikatorów alarmów |
| `AtomicBoolean` + `compareAndSet` | `SimulationController.running` | bezpieczne, atomowe włączanie/wyłączanie symulacji (brak podwójnego startu) |
| `ScheduledExecutorService` | `FleetStateService.engine` | osobna pula wątków silnika (tick 1 s + odświeżanie danych 10 s) |
| `ExecutorService` (pula stała) | `SimulationController.pool` | jeden wątek na wirtualną maszynę — realny równoległy ruch producentów |
| `Sinks.Many` (Reactor, multicast) | `FleetStateService.alertSink` | **producent → wielu konsumentów**: rozgłaszanie alarmów do wszystkich strumieni SSE |
| `ConcurrentLinkedDeque` | `FleetStateService.alertHistory` | bezpieczna, ograniczona historia ostatnich alarmów |
| słowo `volatile` | pola pozycji/statusu w `VehicleRuntime`, `sitesCache` | gwarancja widoczności zmian między wątkami bez pełnego zamka |
| Reactor `Flux`/`Mono` (WebFlux) | całość warstwy webowej i R2DBC | model reaktywny, non-blocking — obsługa wielu połączeń na małej puli wątków event-loop |

### 4.3. Sekcja krytyczna i strategia blokowania

Najważniejszy problem współbieżny: **ten sam obiekt `VehicleRuntime` jest jednocześnie modyfikowany** przez wątek webowy (ping w `ingest()`) i wątek silnika (`engineTick()`), a dodatkowo czytany przez wątki SSE (`snapshot()`).

Rozwiązanie — **jawny zamek per maszyna** (`ReentrantLock` w `VehicleRuntime`):

```java
v.lock.lock();
try {
    // sekcja krytyczna: spójna aktualizacja pozycji, geofence,
    // liczników i flag alarmowych jednej maszyny
} finally {
    v.lock.unlock();
}
```

Kluczowe decyzje projektowe minimalizujące ryzyko i kontencję:

1. **Ziarnistość blokady = pojedyncza maszyna.** Zamek jest w każdym `VehicleRuntime`, nie globalny. Dwie różne maszyny mogą być aktualizowane **równolegle** — blokują się tylko operacje na tej samej maszynie. Skalowalność rośnie liniowo z liczbą maszyn.

2. **Operacje na bazie POZA zamkiem.** Zapisy reaktywne (`site_visits`) są przygotowywane wewnątrz sekcji krytycznej, ale **wykonywane po zwolnieniu zamka** (`persistClose`, `persistOpen`). Dzięki temu wolne I/O nie blokuje innych wątków czekających na zamek:

```java
v.lock.lock();
try { toClose = buildCloseVisit(v); /* tylko obliczenia w RAM */ }
finally { v.lock.unlock(); }
persistClose(v, toClose);   // I/O już poza sekcją krytyczną
```

3. **Iteracja bez blokowania rejestru.** `ConcurrentHashMap` pozwala wątkowi silnika iterować po `fleet.values()` bez blokowania całej mapy — a spójność każdej maszyny zapewnia jej lokalny zamek.

4. **Odczyt migawki (`snapshot()`)** również krótko zakłada zamek każdej maszyny, aby zbudować spójny obraz (np. motogodziny i status z tego samego „momentu").

Poniżej fragment **taktu silnika** — pojedyncza iteracja przelicza cały stan floty. Widać tu jednoczesne użycie zamka (spójność maszyny), liczników atomowych (motogodziny) i rozgłaszania alarmów:

```java
private void engineTick() {
    long now = System.currentTimeMillis();
    boolean night = isNight(LocalTime.now());

    for (VehicleRuntime v : fleet.values()) {   // iteracja bez blokowania mapy
        v.lock.lock();                           // sekcja krytyczna JEDNEJ maszyny
        try {
            boolean fresh = v.lastPingMs > 0 && (now - v.lastPingMs) <= OFFLINE_TIMEOUT_MS;
            if (!fresh) { if (v.online) v.online = false; idleReset(v); continue; }

            v.engineSeconds.incrementAndGet();   // motogodziny (licznik atomowy)
            totalEngineSeconds.increment();      // globalny LongAdder

            if (v.speed < IDLE_SPEED_KMH) {      // przestój na jałowym biegu
                long idle = v.idleSeconds.incrementAndGet();
                if (idle >= IDLE_ALERT_SECONDS && !v.idleAlerted) {
                    v.idleAlerted = true;
                    emit(new Alert(v.vehicleId, v.driverName, Alert.Type.IDLE,
                            Alert.Severity.WARN, "Jałowy bieg – marnowanie paliwa"));
                }
            } else idleReset(v);

            if (night && v.speed >= IDLE_SPEED_KMH && !v.theftAlerted) {  // kradzież
                v.theftAlerted = true;
                emit(new Alert(v.vehicleId, v.driverName, Alert.Type.THEFT,
                        Alert.Severity.CRITICAL, "RUCH PO GODZINACH – możliwa kradzież!"));
            }
        } finally {
            v.lock.unlock();
        }
    }
}
```

### 4.4. Wzorzec producent–konsument dla alarmów

Alarmy generowane przez wątek silnika (producent) muszą trafić do **wszystkich** aktywnych paneli dyspozytora (konsumenci), których liczba jest zmienna. Zrealizowano to reaktywnym `Sinks.many().multicast()`:

```java
private final Sinks.Many<Alert> alertSink = Sinks.many().multicast().onBackpressureBuffer(256, false);
// producent (dowolny wątek):
alertSink.tryEmitNext(alert);
// konsument (każde nowe połączenie SSE):
Flux.concat(Flux.fromIterable(historia), alertSink.asFlux());
```

Nowy konsument najpierw otrzymuje **historię** (z `ConcurrentLinkedDeque`), a potem strumień **na żywo** — bez utraty i bez duplikatów (deduplikacja po `Alert.id`).

### 4.5. Generator obciążenia jako dowód bezpieczeństwa wątkowego

`SimulationController` uruchamia pulę `ExecutorService`, w której **każda wirtualna maszyna działa na osobnym wątku** i niezależnie wywołuje `ingest()`. To jednocześnie:
- **demonstruje** poprawność synchronizacji pod realnym, równoległym obciążeniem wielu producentów,
- **ożywia** panel dyspozytora bez potrzeby wielu fizycznych telefonów.

```java
@PostMapping("/start")
public Mono<Map<String, Object>> start(@RequestParam(defaultValue = "6") int count) {
    if (running.compareAndSet(false, true)) {          // atomowy start (brak dublowania)
        int n = Math.max(1, Math.min(count, 50));
        pool = Executors.newFixedThreadPool(n, r -> {  // jeden wątek na maszynę
            Thread t = new Thread(r, "sim-machine");
            t.setDaemon(true);
            return t;
        });
        for (int i = 0; i < n; i++) {
            long vehicleId = SIM_ID_BASE + i;
            pool.submit(() -> runMachine(vehicleId, TYPES[i % TYPES.length], i));
        }
    }
    return status();
}

// pętla życia jednej wirtualnej maszyny (na osobnym wątku)
private void runMachine(long vehicleId, String type, int idx) {
    double[] base = SITES[idx % SITES.length];
    double lat = base[0], lon = base[1];
    while (running.get() && !Thread.currentThread().isInterrupted()) {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        lat += (rnd.nextDouble() - 0.5) * 0.0006;      // losowy spacer wokół budowy
        lon += (rnd.nextDouble() - 0.5) * 0.0006;
        fleetState.ingest(vehicleId, type + "-" + (idx + 1), "—",
                          lat, lon, rnd.nextDouble(2, 25), "OK");   // współbieżny ping
        try { Thread.sleep(1500 + rnd.nextInt(1000)); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
```

![Rysunek 3: Symulacja floty w akcji — wiele maszyn na budowach i feed alarmów na żywo](screenshots/03-symulacja-alarmy.png)

### 4.6. Zapobieganie zakleszczeniom i wyścigom

- **Brak zagnieżdżonych zamków** — w danym momencie wątek trzyma co najwyżej jeden `lock` (jednej maszyny). Nie ma więc możliwości cyklicznego oczekiwania → **brak zakleszczeń**.
- **Wyścig przy przypisaniu `openVisitDbId`** (asynchroniczny zapis zwraca nadane ID później) rozwiązano przez ustawienie pola w callbacku **pod zamkiem** i z warunkiem, że maszyna wciąż jest na tej samej budowie.
- **Wyścig startowy** (silnik odpytuje tabele, zanim `schema.sql` je utworzy) rozwiązano adnotacją `@DependsOn("r2dbcScriptDatabaseInitializer")` — patrz sekcja 11.

---

## 5. Model danych

### Encje trwałe (MySQL)

| Tabela | Opis | Kluczowe pola |
|---|---|---|
| `users` | użytkownicy (istniejąca) | `username`, `password`, `role`, `vehicleId` |
| `vehicles` | pojazdy (istniejąca) | `name`, `licensePlate`, `status` |
| `vehicle_locations` | historia pozycji (istniejąca) | `vehicleId`, `latitude`, `longitude`, `speed`, `timestamp` |
| `construction_sites` | **budowy** (obszary geofence) | `name`, `latitude`, `longitude`, `radiusMeters`, `active` |
| `site_visits` | **pobyty maszyn na budowach** | `vehicleId`, `siteId`, `enteredAt`, `leftAt`, `durationSeconds` |
| `vehicle_specs` | **parametry maszyn** | `machineType`, `serviceIntervalHours`, `baseEngineHours`, `lastServiceAtHours` |

Nowe tabele tworzone są automatycznie przy starcie przez idempotentny skrypt `schema.sql` (`spring.sql.init.mode=always`).

### Stan ulotny (RAM) — `VehicleRuntime`
Trzyma dane zmieniające się na żywo: pozycję, prędkość, status online/offline, motogodziny, sekundy przestoju, bieżącą i przydzieloną budowę, czynność operatora, licznik kursów, flagę usterki oraz flagi antyduplikacyjne alarmów.

---

## 6. Funkcje domenowe

| Funkcja | Realizacja |
|---|---|
| **Budowy / geofencing** | `GeofenceService` liczy odległość wzorem Haversine; dla >32 budów przeszukanie idzie równolegle (`parallelStream`). Wjazd/zjazd wykrywany przy każdym pingu. |
| **Motogodziny** | Wątek silnika co 1 s inkrementuje `engineSeconds` dla maszyn online. `engineHours = base + engineSeconds/3600`. |
| **Przestój (jałowy bieg)** | Gdy `speed < 3 km/h` — narastanie `idleSeconds`; po 2 min alarm WARN o marnowaniu paliwa. |
| **Kradzież / ruch po godzinach** | Ruch w oknie nocnym (20:00–5:00) → alarm CRITICAL. |
| **Serwis** | Przy przekroczeniu `serviceIntervalHours` od ostatniego serwisu → alarm; dyspozytor odnotowuje wykonanie („Serwis OK"). |
| **Przydział budowy** | Dyspozytor przydziela cel; przy wjeździe porównanie: „dotarła na przydzieloną" (INFO) lub „na niewłaściwej budowie" (WARN). |
| **Raport rozliczeniowy** | Agregacja `site_visits` w oknie dat: suma godzin i liczba pobytów wg (maszyna, budowa). |
| **Akcje operatora** | Czynność, licznik kursów, zgłoszenie usterki — trafiają do stanu i/lub jako alarmy. |

Rdzeń **geofencingu** — czysta (bezstanowa, więc w pełni bezpieczna wątkowo) funkcja licząca odległość wzorem Haversine i wskazująca budowę; przy dużej liczbie budów przeszukanie zrównoleglane:

```java
public double distanceMeters(double lat1, double lon1, double lat2, double lon2) {
    double dLat = Math.toRadians(lat2 - lat1), dLon = Math.toRadians(lon2 - lon1);
    double a = Math.sin(dLat/2) * Math.sin(dLat/2)
             + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
             * Math.sin(dLon/2) * Math.sin(dLon/2);
    return EARTH_RADIUS_M * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
}

public ConstructionSite findSiteFor(double lat, double lon, List<ConstructionSite> sites) {
    if (sites == null || sites.isEmpty()) return null;
    var stream = sites.size() > 32 ? sites.parallelStream() : sites.stream();  // zrównoleglenie
    return stream
            .filter(s -> Boolean.TRUE.equals(s.getActive()))
            .filter(s -> distanceMeters(lat, lon, s.getLatitude(), s.getLongitude()) <= s.getRadiusMeters())
            .findFirst().orElse(null);
}
```

Wykrywanie **odchyłki od przydziału** (przy wjeździe na budowę porównanie z celem dyspozytora):

```java
if (v.assignedSiteId != null) {
    if (v.assignedSiteId.equals(site.getId()) && !v.arrivedAlerted) {
        v.arrivedAlerted = true;
        emit(new Alert(vehicleId, v.driverName, Alert.Type.SITE_ENTER,
                Alert.Severity.INFO, "✔ Dotarła na przydzieloną budowę: " + site.getName()));
    } else if (!v.assignedSiteId.equals(site.getId()) && !v.wrongSiteAlerted) {
        v.wrongSiteAlerted = true;
        emit(new Alert(vehicleId, v.driverName, Alert.Type.THEFT, Alert.Severity.WARN,
                "Maszyna na NIEWŁAŚCIWEJ budowie: " + site.getName()
                        + " (przydział: " + v.assignedSiteName + ")"));
    }
}
```

![Rysunek 4: Budowy jako obszary geofence na mapie + przydział budowy maszynie](screenshots/04-budowy-geofence.png)

![Rysunek 5: Raport rozliczeniowy — godziny pracy maszyn na poszczególnych budowach](screenshots/05-raport-godzin.png)

---

## 7. Warstwa kliencka, GPS i PWA

- **Filtrowanie GPS (anti-drift).** Odrzucanie fixów z błędem > 50 m; próg uznania ruchu za realny jest **zależny od dokładności** (`max(5 m, dokładność)`), co eliminuje „pływanie" pozycji na postoju. Dodatkowo wygładzanie wykładnicze (współczynnik 0.6).
- **Heartbeat.** Niezależnie od zdarzeń GPS panel co 5 s wysyła ostatnią pozycję — dzięki temu status nie migocze ONLINE/OFFLINE, gdy maszyna stoi.
- **Wake Lock API.** Ekran nie gaśnie, dopóki panel kierowcy jest otwarty (mobilne przeglądarki usypiają GPS po wygaszeniu); blokada odnawiana po powrocie z tła.
- **PWA.** `manifest.webmanifest` + service worker (omijający `/api` i strumienie SSE) + ikona — kierowca dodaje stronę „do ekranu głównego" i korzysta jak z aplikacji natywnej.

Kluczowy fragment **filtra anti-drift** — próg uznania ruchu za realny zależy od dokładności pomiaru, dzięki czemu pozycja nie „pływa" na postoju:

```javascript
const MAX_ACCURACY = 50;                 // odrzucamy fixy z błędem > 50 m
const MIN_MOVEMENT = 0.005;              // dolny próg realnego ruchu: 5 m

if (accuracy > MAX_ACCURACY) return;     // sygnał zbyt zaszumiony

const distMoved = calculateDistance(lastLat, lastLng, rawLat, rawLng);
// próg szumu zależny od dokładności GPS – to zabija dryf na postoju:
const noiseFloor = Math.max(MIN_MOVEMENT, accuracy / 1000);
if (distMoved < noiseFloor) { setStatusText("📍 Postój"); return; }

// wygładzanie wykładnicze zaakceptowanego punktu:
const smoothLat = rawLat * SMOOTHING + lastLat * (1 - SMOOTHING);
const smoothLng = rawLng * SMOOTHING + lastLng * (1 - SMOOTHING);
```

Heartbeat utrzymujący stabilny status ONLINE niezależnie od zdarzeń GPS:

```javascript
useEffect(() => {
    const hb = setInterval(() => {
        const td = trackingData.current;
        if (td.lastLat != null) sendPingToServer(td.lastLat, td.lastLng, 0);
    }, 5000);
    return () => clearInterval(hb);
}, [user]);
```

![Rysunek 6: Panel Kierowcy — cel „Budowa docelowa", nawigacja i panel akcji operatora](screenshots/06-kierowca-akcje.png)

---

## 8. Komunikacja i API

Komunikacja czasu rzeczywistego opiera się na **SSE** (jednokierunkowy strumień serwer→klient, lekki, oparty na HTTP).

| Metoda | Endpoint | Opis |
|---|---|---|
| GET (SSE) | `/api/fleet/live` | migawka stanu całej floty co 2 s |
| GET (SSE) | `/api/fleet/alerts` | strumień alarmów (historia + na żywo) |
| GET | `/api/fleet/stats` | liczniki KPI (online, motogodziny, alarmy) |
| POST | `/api/fleet/location` | odbiór pingu GPS (zapis historii + `ingest()`) |
| POST | `/api/fleet/activity` \| `/load` \| `/fault` | akcje operatora |
| GET | `/api/fleet/assignment/{id}` | cel przydzielony kierowcy (do nawigacji) |
| GET | `/api/fleet/history/{id}` | historia trasy w oknie dat |
| GET/POST/DELETE | `/api/sites` | zarządzanie budowami |
| POST | `/api/sites/assign` | przydział budowy maszynie |
| POST | `/api/sites/spec` \| `/serviced/{id}` | parametry maszyny / odnotowanie serwisu |
| GET | `/api/sites/report` | raport godzin na budowach |
| POST | `/api/sim/start` \| `/stop` | generator symulacji floty |

---

## 9. Uruchomienie i wdrożenie

Wymagania: MySQL (baza `fleet_db`), Java 17+, Node.js.

Do uruchomienia przygotowano skrypty:
- **`start.bat`** — odpala w osobnych oknach backend (`:8080`), frontend (`:5173`) oraz **tunel HTTPS**;
- **`tunnel.ps1`** — zestawia tunel cloudflared, wyłapuje publiczny adres, wyświetla go i kopiuje do schowka;
- **`stop.bat`** — zatrzymuje wszystko.

Panel dyspozytora: `http://localhost:5173`. Panel kierowcy (na telefonie): publiczny adres `https://…trycloudflare.com` z tunelu — **HTTPS jest wymagane**, ponieważ mobilne przeglądarki udostępniają GPS tylko w bezpiecznym kontekście.

---

## 10. Testy i weryfikacja

System weryfikowano end-to-end na działającej bazie i backendzie:

| Scenariusz | Wynik |
|---|---|
| Start backendu + automatyczne utworzenie tabel (`schema.sql`) | OK — tabele utworzone, budowy zaseedowane |
| Symulacja 6 maszyn (6 wątków) — współbieżne pingi | OK — 6 maszyn online, brak błędów synchronizacji |
| Geofencing | OK — maszyny poprawnie przypisane do budów |
| Motogodziny | OK — liczniki narastają dla maszyn online |
| Przestój na jałowym biegu | OK — `idleSeconds` narasta, alarm po progu |
| Przydział budowy + odchyłka | OK — alarm „na niewłaściwej budowie" przy wjeździe nie tam, gdzie przydzielono |
| Akcje operatora (czynność/kursy/usterka) | OK — stan i alarmy zaktualizowane |
| Raport godzin na budowach | OK — poprawna agregacja `site_visits` |
| Tunel HTTPS (cloudflared) | OK — adres publiczny wygenerowany, połączenie zarejestrowane |

---

## 11. Napotkane problemy i ich rozwiązania

1. **Wyścig startowy (schema vs silnik).** `FleetStateService` w `@PostConstruct` odpytywał tabele, zanim `schema.sql` zdążył je utworzyć → `BadSqlGrammarException`. **Rozwiązanie:** `@DependsOn("r2dbcScriptDatabaseInitializer")` wymusza kolejność inicjalizacji + wyciszenie przejściowych błędów w odświeżaniu.

2. **Migotanie statusu ONLINE/OFFLINE.** Panel kierowcy wysyłał pingi tylko w callbacku `watchPosition`; na postoju callback milkł, a po 12 s serwer uznawał maszynę za offline. **Rozwiązanie:** niezależny **heartbeat** co 5 s.

3. **Dryf GPS.** Zbyt luźny filtr (błąd do 200 m) i stały próg ruchu (5 m) powodowały „pływanie" pozycji. **Rozwiązanie:** zaostrzenie filtru do 50 m i **próg ruchu zależny od dokładności**.

4. **Vite nasłuchiwał tylko na IPv6.** `localhost:5173` (IPv4 w przeglądarce) nie łączył się. **Rozwiązanie:** `server.host: true` (nasłuch IPv4 + IPv6) i cel proxy na `127.0.0.1`.

5. **Klucz obcy przy testowych pingach.** `vehicle_locations` ma FK do `vehicles`; ping nieistniejącego pojazdu zwracał 500. To poprawne zachowanie — realny kierowca ma ważny `vehicleId`, a symulacja woła `ingest()` z pominięciem zapisu do bazy.

---

## 12. Możliwości dalszego rozwoju

- **Trwałość przydziałów i motogodzin** — obecnie w RAM; opcjonalnie tabela `vehicle_assignments` i okresowa persystencja liczników.
- **Śledzenie w tle** — aplikacja natywna (React Native/Flutter) lub dedykowany logger GPS w pojeździe (browser nie śledzi po wygaszeniu ekranu).
- **Okno ważności betonu** — odliczanie ~90 min od załadunku betoniarki z alarmem przeterminowania.
- **Uwierzytelnianie** — hashowanie haseł, tokeny JWT (obecnie uproszczone na potrzeby projektu).
- **Konteneryzacja** (Docker Compose: backend + MySQL) i wdrożenie na VPS z certyfikatem HTTPS.

---

## 13. Podsumowanie

Zbudowano działający system śledzenia floty **osadzony w realnych problemach firmy budowlanej** (budowy, motogodziny, przestoje, serwis, przydziały), a nie kolejny generyczny tracker GPS.

Z perspektywy **Programowania Współbieżnego** projekt realizuje kompletny model współbieżny: **współdzielony stan** chroniony jawnymi zamkami o drobnej ziarnistości, **struktury współbieżne** (`ConcurrentHashMap`, `LongAdder`, typy atomowe), **dedykowaną pulę wątków** przetwarzającą w tle, **wzorzec producent–konsument** dla rozgłaszania alarmów oraz **generator obciążenia** potwierdzający poprawność synchronizacji pod równoległym ruchem wielu producentów. Zastosowano świadome decyzje inżynierskie ograniczające kontencję (blokada per maszyna, I/O poza sekcją krytyczną) i eliminujące ryzyko zakleszczeń (brak zagnieżdżonych zamków).
```
