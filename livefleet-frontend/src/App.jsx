import { useEffect, useState, useRef } from 'react';
import React from 'react';
import { useMap, useMapEvents, MapContainer, TileLayer, Marker, Popup, Polyline, Circle } from 'react-leaflet';
import L from 'leaflet';

const markerIcon = new L.Icon({
    iconUrl: 'https://cdnjs.cloudflare.com/ajax/libs/leaflet/1.7.1/images/marker-icon.png',
    shadowUrl: 'https://cdnjs.cloudflare.com/ajax/libs/leaflet/1.7.1/images/marker-shadow.png',
    iconSize: [25, 41],
    iconAnchor: [12, 41]
});

// Typy maszyn budowlanych + ikony na mapie
const MACHINE_TYPES = ['KOPARKA', 'BETONIARKA', 'WYWROTKA', 'DZWIG', 'CIEZAROWKA'];
const MACHINE_EMOJI = { KOPARKA: '🚜', BETONIARKA: '🧱', WYWROTKA: '🚚', DZWIG: '🏗️', CIEZAROWKA: '🚛' };

function machineIcon(type, offline) {
    const emoji = MACHINE_EMOJI[type] || '🚛';
    const border = offline ? '#9e9e9e' : '#4CAF50';
    const bg = offline ? '#eeeeee' : '#ffffff';
    return L.divIcon({
        className: 'machine-icon',
        html: `<div style="width:34px;height:34px;border-radius:50%;background:${bg};border:3px solid ${border};display:flex;align-items:center;justify-content:center;font-size:18px;box-shadow:0 2px 6px rgba(0,0,0,0.4);opacity:${offline ? 0.6 : 1}">${emoji}</div>`,
        iconSize: [34, 34],
        iconAnchor: [17, 17]
    });
}

// Wzór Haversine'a do precyzyjnego obliczania odległości na kuli ziemskiej
function calculateDistance(lat1, lon1, lat2, lon2) {
    const R = 6371;
    const dLat = (lat2 - lat1) * (Math.PI / 180);
    const dLon = (lon2 - lon1) * (Math.PI / 180);
    const a = Math.sin(dLat/2) * Math.sin(dLat/2) + Math.cos(lat1 * (Math.PI / 180)) * Math.cos(lat2 * (Math.PI / 180)) * Math.sin(dLon/2) * Math.sin(dLon/2);
    const c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1-a));
    return R * c; // Zwraca kilometry
}

// Stary updater (dla Admina)
function MapCenterUpdater({ center, zoom = 14 }) {
    const map = useMap();
    useEffect(() => {
        if (center) {
            map.flyTo(center, zoom, { animate: true, duration: 1.5 });
        }
    }, [center, map, zoom]);
    return null;
}

// Inteligentny system kamery dla Kierowcy (jak w Google Maps)
function DriverMapUpdater({ center, isTracking, setIsTracking }) {
    const map = useMapEvents({
        dragstart: () => setIsTracking(false)
    });
    useEffect(() => {
        if (center && isTracking) {
            map.setView(center, map.getZoom(), { animate: true, duration: 0.5 });
        }
    }, [center, isTracking, map]);
    return null;
}

// ==========================================
// 1. EKRAN LOGOWANIA
// ==========================================
function LoginScreen({ onLogin }) {
    const [username, setUsername] = useState('');
    const [password, setPassword] = useState('');
    const [isLoading, setIsLoading] = useState(false);

    const handleLogin = async (e) => {
        e.preventDefault();
        setIsLoading(true);
        try {
            const res = await fetch('/api/users/login', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ username, password })
            });
            const text = await res.text();
            if (text) {
                onLogin(JSON.parse(text));
            } else {
                alert("Błędny login lub hasło!");
            }
        } catch (error) {
            console.error(error);
            alert("Błąd połączenia z serwerem.");
        } finally {
            setIsLoading(false);
        }
    };

    return (
        <div style={{ display: 'flex', justifyContent: 'center', alignItems: 'center', height: '100vh', background: '#333', color: 'white' }}>
            <form onSubmit={handleLogin} style={{ background: '#444', padding: '30px', borderRadius: '10px', display: 'flex', flexDirection: 'column', gap: '15px', width: '85%', maxWidth: '350px' }}>
                <h2 style={{ textAlign: 'center', margin: '0 0 10px 0' }}>LiveFleet Pro</h2>
                <input required placeholder="Login" value={username} onChange={e => setUsername(e.target.value)} disabled={isLoading} style={{ padding: '12px', fontSize: '16px', borderRadius: '5px', border: 'none' }} />
                <input required type="password" placeholder="Hasło" value={password} onChange={e => setPassword(e.target.value)} disabled={isLoading} style={{ padding: '12px', fontSize: '16px', borderRadius: '5px', border: 'none' }} />
                <button type="submit" disabled={isLoading} style={{ padding: '12px', background: isLoading ? '#888' : '#4CAF50', color: 'white', border: 'none', borderRadius: '5px', cursor: 'pointer', fontSize: '16px', fontWeight: 'bold' }}>
                    {isLoading ? '🔐 Łączenie...' : 'Zaloguj'}
                </button>
            </form>
        </div>
    );
}

// ==========================================
// 2. PANEL KIEROWCY (Z ZAAWANSOWANYM GPS)
// ==========================================
function DriverPanel({ user, onLogout }) {
    const [statusText, setStatusText] = useState("Inicjalizacja anteny GPS...");
    const [currentPos, setCurrentPos] = useState(null);
    const [path, setPath] = useState([]);
    const [distance, setDistance] = useState(0);
    const [startTime] = useState(new Date());

    const [isMobile, setIsMobile] = useState(window.innerWidth <= 768);
    const [showSidebar, setShowSidebar] = useState(window.innerWidth > 768);
    const [isTracking, setIsTracking] = useState(true);

    // Akcje operatora
    const [activity, setActivity] = useState('JAZDA');
    const [loadCount, setLoadCount] = useState(0);
    const [target, setTarget] = useState(null); // przydzielona budowa docelowa
    const [screenAwake, setScreenAwake] = useState(false); // Wake Lock – ekran nie gaśnie
    const wakeLockRef = useRef(null);

    // PAMIĘĆ PODRĘCZNA (Ref) dla algorytmu wygładzania
    const trackingData = useRef({
        lastLat: null,
        lastLng: null,
        lastTimestamp: 0,
        lastSentPingTime: 0
    });

    useEffect(() => {
        const handleResize = () => {
            const mobile = window.innerWidth <= 768;
            setIsMobile(mobile);
            if (!mobile) setShowSidebar(true);
        };
        window.addEventListener('resize', handleResize);
        return () => window.removeEventListener('resize', handleResize);
    }, []);

    const sendPingToServer = (lat, lng, speed, status = 'OK') => {
        fetch('/api/fleet/location', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({
                vehicleId: user.vehicleId,
                driverName: user.username,
                driverPhone: user.phoneNumber || 'Brak',
                latitude: lat,
                longitude: lng,
                speed: speed,
                status: status
            })
        }).catch(err => console.error("Błąd sieci:", err));
    };

    // WAKE LOCK: nie pozwala zgasić ekranu, dopóki panel kierowcy jest otwarty
    // (mobilne przeglądarki usypiają GPS po wygaszeniu ekranu). Blokada jest
    // zwalniana przez system, gdy karta schodzi w tło – wtedy ją odnawiamy.
    useEffect(() => {
        let released = false;
        const acquire = async () => {
            if (!('wakeLock' in navigator)) return;
            try {
                const sentinel = await navigator.wakeLock.request('screen');
                wakeLockRef.current = sentinel;
                setScreenAwake(true);
                sentinel.addEventListener('release', () => setScreenAwake(false));
            } catch (e) { setScreenAwake(false); }
        };
        const onVisible = () => { if (document.visibilityState === 'visible' && !released) acquire(); };

        acquire();
        document.addEventListener('visibilitychange', onVisible);
        return () => {
            released = true;
            document.removeEventListener('visibilitychange', onVisible);
            if (wakeLockRef.current) { wakeLockRef.current.release().catch(() => {}); wakeLockRef.current = null; }
        };
    }, []);

    // HEARTBEAT: niezależnie od GPS wysyła ostatnią pozycję co 5 s,
    // dzięki czemu dyspozytor nie widzi migania ONLINE/OFFLINE gdy maszyna stoi.
    useEffect(() => {
        const hb = setInterval(() => {
            const td = trackingData.current;
            if (td.lastLat != null) sendPingToServer(td.lastLat, td.lastLng, 0);
        }, 5000);
        return () => clearInterval(hb);
    }, [user]);

    // Pobieranie przydzielonej budowy (cel od dyspozytora) co 5 s
    useEffect(() => {
        const load = () => fetch(`/api/fleet/assignment/${user.vehicleId}`)
            .then(r => r.json())
            .then(d => setTarget(d && d.siteId ? d : null))
            .catch(() => {});
        load();
        const t = setInterval(load, 5000);
        return () => clearInterval(t);
    }, [user]);

    const changeActivity = (a) => {
        setActivity(a);
        fetch('/api/fleet/activity', {
            method: 'POST', headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ vehicleId: user.vehicleId, activity: a })
        }).catch(() => {});
    };

    const addLoad = async () => {
        const r = await fetch('/api/fleet/load', {
            method: 'POST', headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ vehicleId: user.vehicleId, driverName: user.username })
        }).then(res => res.json()).catch(() => null);
        if (r) setLoadCount(r.loadCount);
    };

    const reportFault = () => {
        const msg = prompt('Opisz usterkę maszyny:');
        if (msg === null) return;
        fetch('/api/fleet/fault', {
            method: 'POST', headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ vehicleId: user.vehicleId, driverName: user.username, message: msg })
        }).then(() => alert('🔧 Usterka zgłoszona do dyspozytora.')).catch(() => {});
    };

    const handleLogout = () => {
        sendPingToServer(currentPos ? currentPos[0] : 52.0, currentPos ? currentPos[1] : 19.0, 0, 'OFFLINE');
        onLogout();
    };

    useEffect(() => {
        // Parametry Inżynieryjne Systemu Telematycznego:
        const MAX_ACCURACY = 50;     // Odrzucamy fixy z błędem > 50 m (zaszumione)
        const MIN_MOVEMENT = 0.005;  // Minimalny realny ruch: 5 m (dolny próg)
        const SMOOTHING = 0.6;       // Siła filtru wygładzającego (0.0 do 1.0)

        let watchId;

        // Startujemy ciągły nasłuch z anteny (High Performance Mode)
        watchId = navigator.geolocation.watchPosition(
            (pos) => {
                const now = Date.now();
                const { latitude: rawLat, longitude: rawLng, accuracy } = pos.coords;

                // 1. Filtr Dokładnościowy
                if (accuracy > MAX_ACCURACY) {
                    setStatusText(`Sygnał zaszumiony (Błąd: ${Math.round(accuracy)}m)`);
                    // Utrzymanie sesji na serwerze, żeby nie zniknąć (Ping co 3 sekundy maks)
                    if (now - trackingData.current.lastSentPingTime > 3000 && trackingData.current.lastLat) {
                        sendPingToServer(trackingData.current.lastLat, trackingData.current.lastLng, 0);
                        trackingData.current.lastSentPingTime = now;
                    }
                    return;
                }

                // Inicjalizacja pierwszego dobrego punktu
                if (!trackingData.current.lastLat) {
                    trackingData.current.lastLat = rawLat;
                    trackingData.current.lastLng = rawLng;
                    trackingData.current.lastTimestamp = now;
                    setCurrentPos([rawLat, rawLng]);
                    return;
                }

                // 2. Obliczanie Dystansu i Prędkości Fizycznej
                const distMoved = calculateDistance(trackingData.current.lastLat, trackingData.current.lastLng, rawLat, rawLng);
                const timeDiffHours = (now - trackingData.current.lastTimestamp) / 3600000;

                // Zabezpieczenie przed dzieleniem przez zero i absurdalnymi prędkościami
                let calculatedSpeed = 0;
                if (timeDiffHours > 0 && distMoved > 0) {
                    calculatedSpeed = distMoved / timeDiffHours;
                }

                // System pobiera prędkość z GPS, a jeśli jej brakuje (np. iPhone), bierze obliczoną z fizyki
                const finalSpeed = pos.coords.speed ? (pos.coords.speed * 3.6) : calculatedSpeed;

                // 3. Filtr Drżenia (Anti-Drift) na postoju.
                // Próg szumu zależny od dokładności GPS: ruch uznajemy za realny
                // tylko, gdy przekracza niepewność pomiaru — to zabija dryf,
                // gdy maszyna stoi, a pozycja "pływa" o kilkanaście metrów.
                const noiseFloor = Math.max(MIN_MOVEMENT, accuracy / 1000);
                if (distMoved < noiseFloor) {
                    setStatusText(`📍 Postój (dokładność ${Math.round(accuracy)} m)`);
                    if (now - trackingData.current.lastSentPingTime > 3000) {
                        sendPingToServer(trackingData.current.lastLat, trackingData.current.lastLng, 0);
                        trackingData.current.lastSentPingTime = now;
                    }
                    return;
                }

                // 4. ALGORYTM WYGŁADZANIA TRASY (Software Smoothing)
                // "Zmiękczamy" skoki o zadany mnożnik, rysując gładkie łuki
                const smoothLat = (rawLat * SMOOTHING) + (trackingData.current.lastLat * (1 - SMOOTHING));
                const smoothLng = (rawLng * SMOOTHING) + (trackingData.current.lastLng * (1 - SMOOTHING));

                // Zapisujemy nowy stan
                trackingData.current.lastLat = smoothLat;
                trackingData.current.lastLng = smoothLng;
                trackingData.current.lastTimestamp = now;

                // Aktualizacja UI
                setStatusText(`📍 W trasie (${finalSpeed.toFixed(0)} km/h)`);
                setCurrentPos([smoothLat, smoothLng]);
                setDistance(prev => prev + distMoved);

                setPath(prev => [...prev, [smoothLat, smoothLng]].slice(-100));

                // Wysyłamy idealnie wygładzony wektor do bazy
                if (now - trackingData.current.lastSentPingTime > 2000) {
                    sendPingToServer(smoothLat, smoothLng, finalSpeed);
                    trackingData.current.lastSentPingTime = now;
                }
            },
            (err) => setStatusText("❌ Brak uprawnień do GPS!"),
            {
                enableHighAccuracy: true,
                maximumAge: 0, // Zmusza telefon do omijania cache
                timeout: 5000  // Jeśli nie dostanie satelity w 5 sek, krzyczy błędem
            }
        );

        // Czyszczenie anteny po wylogowaniu
        return () => navigator.geolocation.clearWatch(watchId);
    }, [user]);

    return (
        <div style={{ display: 'flex', height: '100vh', width: '100vw', fontFamily: 'Arial', overflow: 'hidden', position: 'relative' }}>

            {isMobile && (
                <button
                    onClick={() => setShowSidebar(!showSidebar)}
                    style={{ position: 'absolute', bottom: '25px', left: '20px', zIndex: 1000, padding: '15px 20px', background: showSidebar ? '#f44336' : '#4CAF50', color: 'white', border: 'none', borderRadius: '50px', boxShadow: '0 4px 10px rgba(0,0,0,0.4)', fontWeight: 'bold', fontSize: '16px', cursor: 'pointer' }}
                >
                    {showSidebar ? '🗺️ Pokaż Mapę' : '🎛️ Panel Kierowcy'}
                </button>
            )}

            <div style={{
                width: isMobile ? '100%' : '320px',
                minWidth: isMobile ? '100%' : '320px',
                background: '#222',
                color: 'white',
                display: 'flex',
                flexDirection: 'column',
                position: isMobile ? 'absolute' : 'relative',
                left: 0,
                top: 0,
                height: '100%',
                zIndex: 999,
                boxSizing: 'border-box',
                transform: isMobile && !showSidebar ? 'translateX(-100%)' : 'translateX(0)',
                transition: 'transform 0.3s ease-in-out'
            }}>
                <div style={{ padding: '20px', borderBottom: '1px solid #444' }}>
                    <h2 style={{ margin: 0, color: '#4CAF50' }}>Komputer Pokładowy</h2>
                    <div style={{ color: '#aaa', marginTop: '5px' }}>Zalogowano jako: <strong>{user.username}</strong></div>
                    <div style={{ color: '#aaa' }}>Ciężarówka #{user.vehicleId}</div>
                </div>

                <div style={{ padding: '20px', flexGrow: 1, display: 'flex', flexDirection: 'column', gap: '20px', overflowY: 'auto' }}>
                    {/* CEL OD DYSPOZYTORA */}
                    {target ? (
                        <div style={{ background: '#1b5e20', padding: '15px', borderRadius: '8px', border: '2px solid #4CAF50' }}>
                            <div style={{ fontSize: '12px', color: '#a5d6a7', textTransform: 'uppercase' }}>🎯 Cel — budowa docelowa</div>
                            <div style={{ fontSize: '20px', fontWeight: 'bold', color: 'white', margin: '4px 0' }}>{target.siteName}</div>
                            {currentPos && (
                                <div style={{ color: '#c8e6c9', fontSize: '14px', marginBottom: '10px' }}>
                                    Odległość: {calculateDistance(currentPos[0], currentPos[1], target.latitude, target.longitude).toFixed(2)} km
                                </div>
                            )}
                            <button
                                onClick={() => window.open(`https://www.google.com/maps/dir/?api=1&destination=${target.latitude},${target.longitude}`, '_blank')}
                                style={{ width: '100%', padding: '12px', background: '#4CAF50', color: 'white', border: 'none', borderRadius: '8px', cursor: 'pointer', fontWeight: 'bold', fontSize: '15px' }}>
                                🧭 Nawiguj (Mapy Google)
                            </button>
                        </div>
                    ) : (
                        <div style={{ background: '#333', padding: '12px', borderRadius: '8px', color: '#888', fontSize: '13px', textAlign: 'center' }}>
                            🎯 Brak przydzielonej budowy. Czekaj na dyspozytora.
                        </div>
                    )}

                    <div style={{ background: '#333', padding: '15px', borderRadius: '8px', borderLeft: '5px solid #4CAF50' }}>
                        <div style={{ fontSize: '12px', color: '#888', textTransform: 'uppercase' }}>Status Systemu</div>
                        <div style={{ fontSize: '18px', fontWeight: 'bold', color: 'white' }}>{statusText}</div>
                        {screenAwake && <div style={{ fontSize: '12px', color: '#81c784', marginTop: '6px' }}>🔆 Ekran podtrzymywany (GPS aktywny)</div>}
                    </div>

                    <div style={{ background: '#333', padding: '15px', borderRadius: '8px' }}>
                        <div style={{ fontSize: '12px', color: '#888', textTransform: 'uppercase' }}>Przejechany Dystans</div>
                        <div style={{ fontSize: '32px', fontWeight: 'bold', color: '#2196F3' }}>
                            {distance.toFixed(2)} <span style={{ fontSize: '16px', color: '#888' }}>km</span>
                        </div>
                    </div>

                    {/* PANEL AKCJI OPERATORA */}
                    <div style={{ background: '#333', padding: '15px', borderRadius: '8px' }}>
                        <div style={{ fontSize: '12px', color: '#888', textTransform: 'uppercase', marginBottom: '10px' }}>Czynność</div>
                        <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: '8px' }}>
                            {[
                                { k: 'JAZDA', label: '🚚 Jazda' },
                                { k: 'PRACA', label: '🏗️ Praca na budowie' },
                                { k: 'ZALADUNEK', label: '⬆️ Załadunek' },
                                { k: 'ROZLADUNEK', label: '⬇️ Rozładunek' },
                                { k: 'TANKOWANIE', label: '⛽ Tankowanie' },
                                { k: 'POSTOJ', label: '⏸️ Postój' }
                            ].map(a => (
                                <button key={a.k} onClick={() => changeActivity(a.k)}
                                    style={{
                                        padding: '12px 6px', borderRadius: '8px', cursor: 'pointer', fontSize: '13px', fontWeight: 'bold',
                                        border: activity === a.k ? '2px solid #4CAF50' : '1px solid #555',
                                        background: activity === a.k ? '#4CAF50' : '#444',
                                        color: 'white'
                                    }}>
                                    {a.label}
                                </button>
                            ))}
                        </div>
                    </div>

                    {/* LICZNIK KURSÓW */}
                    <div style={{ background: '#333', padding: '15px', borderRadius: '8px', display: 'flex', alignItems: 'center', justifyContent: 'space-between' }}>
                        <div>
                            <div style={{ fontSize: '12px', color: '#888', textTransform: 'uppercase' }}>Kursy dziś</div>
                            <div style={{ fontSize: '32px', fontWeight: 'bold', color: '#ff9800' }}>{loadCount}</div>
                        </div>
                        <button onClick={addLoad} style={{ padding: '15px 20px', background: '#ff9800', color: 'white', border: 'none', borderRadius: '8px', cursor: 'pointer', fontSize: '16px', fontWeight: 'bold' }}>
                            + Kurs
                        </button>
                    </div>

                    {/* ZGŁOSZENIE USTERKI */}
                    <button onClick={reportFault} style={{ padding: '15px', background: '#b71c1c', color: 'white', border: 'none', borderRadius: '8px', cursor: 'pointer', fontWeight: 'bold', fontSize: '15px' }}>
                        🔧 Zgłoś usterkę
                    </button>

                    <button onClick={handleLogout} style={{ marginTop: 'auto', padding: '15px', background: 'transparent', border: '1px solid #555', color: '#aaa', borderRadius: '8px', cursor: 'pointer', fontWeight: 'bold' }}>
                        Wyloguj Zakończ Trasę
                    </button>
                </div>
            </div>

            <div style={{ flexGrow: 1, background: '#111', position: 'relative', zIndex: 1, height: '100%' }}>
                {currentPos ? (
                    <>
                        <MapContainer center={currentPos} zoom={16} style={{ height: '100%', width: '100%' }}>
                            <TileLayer url="https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png" attribution="&copy; OpenStreetMap" />
                            <DriverMapUpdater center={currentPos} isTracking={isTracking} setIsTracking={setIsTracking} />

                            {/* Cel: przydzielona budowa + linia do niej */}
                            {target && (
                                <>
                                    <Circle center={[target.latitude, target.longitude]} radius={150}
                                        pathOptions={{ color: '#4CAF50', fillColor: '#4CAF50', fillOpacity: 0.2 }}>
                                        <Popup>🎯 Cel: {target.siteName}</Popup>
                                    </Circle>
                                    {currentPos && <Polyline positions={[currentPos, [target.latitude, target.longitude]]} color="#4CAF50" weight={3} dashArray="8" opacity={0.7} />}
                                </>
                            )}

                            {path.length > 1 && (
                                <Polyline positions={path} color="#2196F3" weight={6} opacity={0.8} />
                            )}
                            <Marker position={currentPos} icon={markerIcon}>
                                <Popup>Twoja pozycja na żywo</Popup>
                            </Marker>
                        </MapContainer>

                        {!isTracking && (
                            <button
                                onClick={() => setIsTracking(true)}
                                style={{
                                    position: 'absolute', bottom: isMobile ? '90px' : '30px', right: '20px', zIndex: 1000,
                                    padding: '12px 20px', background: '#fff', color: '#2196F3', border: '2px solid #2196F3',
                                    borderRadius: '50px', boxShadow: '0 4px 10px rgba(0,0,0,0.3)', fontWeight: 'bold', cursor: 'pointer'
                                }}
                            >
                                🎯 Wyśrodkuj
                            </button>
                        )}
                    </>
                ) : (
                    <div style={{ display: 'flex', height: '100%', justifyContent: 'center', alignItems: 'center', color: 'white', fontSize: '20px', textAlign: 'center', padding: '20px' }}>
                        Łączenie z satelitami GPS... 🛰️
                    </div>
                )}
            </div>
        </div>
    );
}

// ==========================================
// 3. PANEL ADMINA (Bez zmian)
// ==========================================
// Łapacz kliknięć na mapie – w trybie dodawania budowy ustawia jej środek
function SiteClickPicker({ active, onPick }) {
    useMapEvents({
        click: (e) => { if (active) onPick(e.latlng.lat, e.latlng.lng); }
    });
    return null;
}

const ALERT_COLORS = { INFO: '#607d8b', WARN: '#ff9800', CRITICAL: '#f44336' };
const ACTIVITY_LABEL = { JAZDA: '🚚 Jazda', PRACA: '🏗️ Praca', ZALADUNEK: '⬆️ Załadunek', ROZLADUNEK: '⬇️ Rozładunek', TANKOWANIE: '⛽ Tankowanie', POSTOJ: '⏸️ Postój' };

function AdminDashboard({ onLogout }) {
    const [vehicles, setVehicles] = useState({});
    const [sites, setSites] = useState([]);
    const [alerts, setAlerts] = useState([]);
    const [historicalPath, setHistoricalPath] = useState([]);
    const [viewingHistoryFor, setViewingHistoryFor] = useState(null);
    const [historyStartDate, setHistoryStartDate] = useState(new Date().toISOString().split('T')[0]);
    const [historyEndDate, setHistoryEndDate] = useState(new Date().toISOString().split('T')[0]);
    const [isMobile, setIsMobile] = useState(window.innerWidth <= 768);
    const [showSidebar, setShowSidebar] = useState(window.innerWidth > 768);

    const [simRunning, setSimRunning] = useState(false);
    const [addSiteMode, setAddSiteMode] = useState(false);
    const [newSite, setNewSite] = useState({ name: '', latitude: '', longitude: '', radiusMeters: 150 });

    const [showReport, setShowReport] = useState(false);
    const [reportRows, setReportRows] = useState(null);
    const [reportStart, setReportStart] = useState(new Date().toISOString().split('T')[0]);
    const [reportEnd, setReportEnd] = useState(new Date().toISOString().split('T')[0]);

    useEffect(() => {
        const handleResize = () => {
            const mobile = window.innerWidth <= 768;
            setIsMobile(mobile);
            if (!mobile) setShowSidebar(true);
        };
        window.addEventListener('resize', handleResize);
        return () => window.removeEventListener('resize', handleResize);
    }, []);

    const refreshSites = () => fetch('/api/sites').then(r => r.json()).then(setSites).catch(() => {});

    useEffect(() => {
        refreshSites();
        fetch('/api/sim/status').then(r => r.json()).then(s => setSimRunning(!!s.running)).catch(() => {});

        // Wzbogacony strumień żywego stanu floty (budowa, motogodziny, serwis)
        const liveES = new EventSource('/api/fleet/live');
        liveES.onmessage = (event) => {
            const list = JSON.parse(event.data); // tablica LiveVehicleState
            setVehicles(prev => {
                const next = {};
                list.forEach(v => {
                    const old = prev[v.vehicleId] || {};
                    const trail = old.trail || [];
                    const point = [v.latitude, v.longitude];
                    const newTrail = (v.status === 'ONLINE' && v.latitude != null)
                        ? [...trail, point].slice(-25) : trail;
                    next[v.vehicleId] = { ...v, trail: newTrail };
                });
                return next;
            });
        };

        // Strumień alarmów (kradzież / przestój / serwis / geofence)
        const alertES = new EventSource('/api/fleet/alerts');
        alertES.onmessage = (event) => {
            const a = JSON.parse(event.data);
            setAlerts(prev => prev.some(x => x.id === a.id) ? prev : [a, ...prev].slice(0, 40));
        };

        const sitesTimer = setInterval(refreshSites, 15000);
        return () => { liveES.close(); alertES.close(); clearInterval(sitesTimer); };
    }, []);

    const fetchHistoryData = async (vehicleId, start, end) => {
        try {
            const response = await fetch(`/api/fleet/history/${vehicleId}?startDate=${start}&endDate=${end}`);
            const data = await response.json();
            const pathCoordinates = data.map(loc => [loc.latitude, loc.longitude]);
            setHistoricalPath(pathCoordinates);
            setViewingHistoryFor(vehicleId);
            if (pathCoordinates.length === 0) alert(`Brak przejechanych tras dla pojazdu #${vehicleId} w tym okresie.`);
        } catch (error) { alert("Błąd historii"); }
    };

    const toggleHistory = (vehicleId) => {
        const today = new Date().toISOString().split('T')[0];
        if (viewingHistoryFor === vehicleId) {
            setViewingHistoryFor(null); setHistoricalPath([]);
        } else {
            setHistoryStartDate(today); setHistoryEndDate(today);
            fetchHistoryData(vehicleId, today, today);
        }
    };

    const toggleSim = async () => {
        const url = simRunning ? '/api/sim/stop' : '/api/sim/start?count=6';
        const res = await fetch(url, { method: 'POST' }).then(r => r.json()).catch(() => null);
        if (res) setSimRunning(!!res.running);
    };

    const handleAddSite = async () => {
        if (!newSite.name || newSite.latitude === '' || newSite.longitude === '') {
            alert('Podaj nazwę i wskaż punkt na mapie (kliknij mapę).'); return;
        }
        await fetch('/api/sites', {
            method: 'POST', headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({
                name: newSite.name,
                latitude: parseFloat(newSite.latitude),
                longitude: parseFloat(newSite.longitude),
                radiusMeters: parseFloat(newSite.radiusMeters) || 150,
                active: true
            })
        });
        setNewSite({ name: '', latitude: '', longitude: '', radiusMeters: 150 });
        setAddSiteMode(false);
        refreshSites();
    };

    const deleteSite = async (id) => {
        if (!confirm('Usunąć budowę?')) return;
        await fetch(`/api/sites/${id}`, { method: 'DELETE' });
        refreshSites();
    };

    const changeType = async (vehicleId, machineType) => {
        await fetch('/api/sites/spec', {
            method: 'POST', headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ vehicleId, machineType, serviceIntervalHours: 250, baseEngineHours: 0 })
        });
    };

    const markServiced = async (vehicleId) => {
        await fetch(`/api/sites/serviced/${vehicleId}`, { method: 'POST' });
    };

    const assignSite = async (vehicleId, siteId) => {
        await fetch('/api/sites/assign', {
            method: 'POST', headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ vehicleId, siteId: siteId || 0 })
        });
    };

    const runReport = async () => {
        const res = await fetch(`/api/sites/report?startDate=${reportStart}&endDate=${reportEnd}`).then(r => r.json());
        setReportRows(res);
    };

    const vehicleList = Object.values(vehicles);
    const onlineCount = vehicleList.filter(v => v.status === 'ONLINE').length;

    return (
        <div style={{ display: 'flex', height: '100vh', width: '100vw', fontFamily: 'Arial', overflow: 'hidden' }}>
            {isMobile && (
                <button
                    onClick={() => setShowSidebar(!showSidebar)}
                    style={{ position: 'absolute', bottom: '25px', left: '20px', zIndex: 1000, padding: '15px', background: '#2196F3', color: 'white', border: 'none', borderRadius: '50px' }}
                >
                    {showSidebar ? '🗺️ Mapa' : '📋 Flota'}
                </button>
            )}

            <div style={{
                width: isMobile ? '100%' : '340px', minWidth: isMobile ? '100%' : '340px',
                background: '#f4f4f4', borderRight: '1px solid #ccc', padding: '15px', overflowY: 'auto',
                position: isMobile ? 'absolute' : 'relative', zIndex: 999, height: '100%',
                transform: isMobile && !showSidebar ? 'translateX(-100%)' : 'translateX(0)', transition: '0.3s'
            }}>
                <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
                    <h2 style={{ margin: 0 }}>Panel Dyspozytora</h2>
                    <button onClick={onLogout} style={{ padding: '6px 12px', background: '#333', color: 'white', border: 'none', borderRadius: '5px', cursor: 'pointer' }}>Wyloguj</button>
                </div>

                {/* KPI */}
                <div style={{ display: 'flex', gap: '8px', marginTop: '12px' }}>
                    <div style={{ flex: 1, background: '#e8f5e9', padding: '8px', borderRadius: '6px', textAlign: 'center' }}>
                        <div style={{ fontSize: '22px', fontWeight: 'bold', color: '#2e7d32' }}>{onlineCount}/{vehicleList.length}</div>
                        <div style={{ fontSize: '11px', color: '#666' }}>maszyn online</div>
                    </div>
                    <div style={{ flex: 1, background: '#e3f2fd', padding: '8px', borderRadius: '6px', textAlign: 'center' }}>
                        <div style={{ fontSize: '22px', fontWeight: 'bold', color: '#1565c0' }}>{sites.length}</div>
                        <div style={{ fontSize: '11px', color: '#666' }}>budów</div>
                    </div>
                </div>

                {/* Sterowanie */}
                <div style={{ display: 'flex', gap: '8px', marginTop: '12px', flexWrap: 'wrap' }}>
                    <button onClick={toggleSim} style={{ flex: 1, padding: '10px', background: simRunning ? '#f44336' : '#4CAF50', color: 'white', border: 'none', borderRadius: '6px', cursor: 'pointer', fontWeight: 'bold' }}>
                        {simRunning ? '⏹ Stop symulacji' : '▶ Symulacja floty'}
                    </button>
                    <button onClick={() => { setShowReport(true); runReport(); }} style={{ flex: 1, padding: '10px', background: '#673ab7', color: 'white', border: 'none', borderRadius: '6px', cursor: 'pointer', fontWeight: 'bold' }}>
                        📊 Raport godzin
                    </button>
                </div>

                {/* Alarmy na żywo */}
                <h4 style={{ marginTop: '18px', marginBottom: '6px' }}>🔔 Alarmy na żywo</h4>
                <div style={{ maxHeight: '150px', overflowY: 'auto', background: '#fff', borderRadius: '6px', border: '1px solid #ddd' }}>
                    {alerts.length === 0 && <div style={{ padding: '10px', color: '#999', fontSize: '13px' }}>Brak zdarzeń.</div>}
                    {alerts.map(a => (
                        <div key={a.id} style={{ padding: '7px 10px', borderLeft: `4px solid ${ALERT_COLORS[a.severity] || '#607d8b'}`, borderBottom: '1px solid #f0f0f0', fontSize: '12px' }}>
                            <strong style={{ color: ALERT_COLORS[a.severity] }}>#{a.vehicleId}</strong> {a.message}
                            <div style={{ color: '#999', fontSize: '10px' }}>{(a.timestamp || '').replace('T', ' ').slice(0, 19)}</div>
                        </div>
                    ))}
                </div>

                {/* Budowy */}
                <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginTop: '18px' }}>
                    <h4 style={{ margin: 0 }}>🏗️ Budowy</h4>
                    <button onClick={() => setAddSiteMode(!addSiteMode)} style={{ padding: '4px 10px', background: addSiteMode ? '#ff9800' : '#2196F3', color: 'white', border: 'none', borderRadius: '5px', cursor: 'pointer', fontSize: '12px' }}>
                        {addSiteMode ? 'Anuluj' : '+ Dodaj'}
                    </button>
                </div>
                {addSiteMode && (
                    <div style={{ background: '#fff3e0', padding: '10px', borderRadius: '6px', marginTop: '8px' }}>
                        <div style={{ fontSize: '12px', color: '#e65100', marginBottom: '6px' }}>Kliknij mapę, aby wskazać środek budowy.</div>
                        <input placeholder="Nazwa budowy" value={newSite.name} onChange={e => setNewSite({ ...newSite, name: e.target.value })} style={{ width: '100%', padding: '6px', marginBottom: '5px', boxSizing: 'border-box' }} />
                        <div style={{ display: 'flex', gap: '5px' }}>
                            <input placeholder="Szer." value={newSite.latitude} readOnly style={{ width: '50%', padding: '6px', boxSizing: 'border-box' }} />
                            <input placeholder="Dług." value={newSite.longitude} readOnly style={{ width: '50%', padding: '6px', boxSizing: 'border-box' }} />
                        </div>
                        <div style={{ marginTop: '5px', fontSize: '12px' }}>Promień: {newSite.radiusMeters} m
                            <input type="range" min="50" max="500" step="10" value={newSite.radiusMeters} onChange={e => setNewSite({ ...newSite, radiusMeters: e.target.value })} style={{ width: '100%' }} />
                        </div>
                        <button onClick={handleAddSite} style={{ width: '100%', padding: '8px', marginTop: '6px', background: '#4CAF50', color: 'white', border: 'none', borderRadius: '5px', cursor: 'pointer' }}>Zapisz budowę</button>
                    </div>
                )}
                {sites.map(s => (
                    <div key={s.id} style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', background: '#fff', padding: '8px 10px', borderRadius: '6px', marginTop: '6px', fontSize: '13px' }}>
                        <span>📍 {s.name} <span style={{ color: '#999' }}>({Math.round(s.radiusMeters)} m)</span></span>
                        <button onClick={() => deleteSite(s.id)} style={{ background: 'transparent', border: 'none', color: '#f44336', cursor: 'pointer', fontSize: '16px' }}>✕</button>
                    </div>
                ))}

                {/* Flota */}
                <h4 style={{ marginTop: '18px' }}>🚜 Flota / maszyny</h4>
                {vehicleList.length === 0 && <div style={{ color: '#999', fontSize: '13px' }}>Brak maszyn. Uruchom symulację lub zaloguj kierowcę.</div>}
                {vehicleList.map(v => {
                    const isOffline = v.status === 'OFFLINE';
                    const isShowingHistory = viewingHistoryFor === v.vehicleId;
                    const interval = v.serviceIntervalHours || 250;
                    const servicePct = Math.min(100, (v.hoursSinceService / interval) * 100);
                    return (
                        <div key={v.vehicleId} style={{ background: isOffline ? '#e0e0e0' : '#e8f5e9', padding: '10px', marginBottom: '10px', borderRadius: '6px', borderLeft: `5px solid ${v.serviceDue ? '#f44336' : (isOffline ? '#9e9e9e' : '#4CAF50')}` }}>
                            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
                                <strong>{MACHINE_EMOJI[v.machineType] || '🚛'} {v.machineType} #{v.vehicleId}</strong>
                                <span style={{ color: isOffline ? '#757575' : '#4CAF50', fontWeight: 'bold', fontSize: '12px' }}>{isOffline ? '💤 OFFLINE' : '🟢 ONLINE'}</span>
                            </div>
                            <small>{v.driverName}</small>
                            {v.fault && !isOffline && (
                                <div style={{ background: '#b71c1c', color: 'white', padding: '4px 8px', borderRadius: '4px', fontSize: '12px', fontWeight: 'bold', marginTop: '5px' }}>🔧 USTERKA ZGŁOSZONA</div>
                            )}
                            <div style={{ fontSize: '13px', marginTop: '5px' }}>
                                📍 {v.onSite ? <strong style={{ color: '#2e7d32' }}>{v.currentSiteName}</strong> : <span style={{ color: '#e65100' }}>poza budową</span>}
                            </div>
                            <div style={{ display: 'flex', justifyContent: 'space-between', fontSize: '12px', marginTop: '4px' }}>
                                <span>{ACTIVITY_LABEL[v.activity] || v.activity || '—'}</span>
                                {v.loadCount > 0 && <span style={{ color: '#e65100', fontWeight: 'bold' }}>🚛 {v.loadCount} kursów</span>}
                            </div>
                            <div style={{ display: 'flex', justifyContent: 'space-between', fontSize: '12px', marginTop: '4px' }}>
                                <span>⚙️ {v.engineHours.toFixed(1)} mtg</span>
                                <span>{(v.speed || 0).toFixed(0)} km/h</span>
                                {v.idle && !isOffline && <span style={{ color: '#ff9800' }}>⏸ jałowy</span>}
                            </div>
                            {/* Pasek serwisowy */}
                            <div style={{ marginTop: '6px' }}>
                                <div style={{ fontSize: '11px', color: '#666' }}>Serwis: {v.hoursSinceService.toFixed(1)} / {interval} mtg {v.serviceDue && <strong style={{ color: '#f44336' }}>— WYMAGANY!</strong>}</div>
                                <div style={{ background: '#ccc', borderRadius: '4px', height: '6px', overflow: 'hidden' }}>
                                    <div style={{ width: `${servicePct}%`, height: '100%', background: v.serviceDue ? '#f44336' : '#4CAF50' }} />
                                </div>
                            </div>
                            {/* Sterowanie maszyną */}
                            <div style={{ display: 'flex', gap: '5px', marginTop: '8px' }}>
                                <select defaultValue={v.machineType} onChange={e => changeType(v.vehicleId, e.target.value)} style={{ flex: 1, padding: '4px', fontSize: '12px' }}>
                                    {MACHINE_TYPES.map(t => <option key={t} value={t}>{t}</option>)}
                                </select>
                                <button onClick={() => markServiced(v.vehicleId)} style={{ padding: '4px 8px', background: '#607d8b', color: 'white', border: 'none', borderRadius: '4px', cursor: 'pointer', fontSize: '12px' }}>🔧 Serwis OK</button>
                            </div>
                            {/* Przydział budowy docelowej */}
                            <div style={{ display: 'flex', gap: '5px', marginTop: '6px', alignItems: 'center' }}>
                                <span style={{ fontSize: '12px' }}>🎯</span>
                                <select value={v.assignedSiteId || ''} onChange={e => assignSite(v.vehicleId, e.target.value)} style={{ flex: 1, padding: '4px', fontSize: '12px' }}>
                                    <option value="">— brak przydziału —</option>
                                    {sites.map(s => <option key={s.id} value={s.id}>{s.name}</option>)}
                                </select>
                            </div>
                            {v.assignedSiteId && (
                                <div style={{ fontSize: '12px', marginTop: '4px', fontWeight: 'bold',
                                    color: v.onAssignedSite ? '#2e7d32' : (v.onSite ? '#c62828' : '#e65100') }}>
                                    {v.onAssignedSite ? '✅ Na przydzielonej budowie'
                                        : v.onSite ? `⚠️ Zła budowa (jest: ${v.currentSiteName})`
                                        : '🚚 W drodze do celu'}
                                </div>
                            )}

                            {isShowingHistory ? (
                                <div style={{ marginTop: '10px', background: '#f3e5f5', padding: '10px', borderRadius: '5px' }}>
                                    <small>Od:</small> <input type="date" value={historyStartDate} onChange={e => setHistoryStartDate(e.target.value)} style={{width:'100%', marginBottom:'5px'}} />
                                    <small>Do:</small> <input type="date" value={historyEndDate} onChange={e => setHistoryEndDate(e.target.value)} style={{width:'100%', marginBottom:'10px'}} />
                                    <button onClick={() => fetchHistoryData(v.vehicleId, historyStartDate, historyEndDate)} style={{width:'100%', padding:'5px', background:'#6a1b9a', color:'white', border:'none', borderRadius:'3px'}}>Szukaj</button>
                                    <button onClick={() => toggleHistory(v.vehicleId)} style={{width:'100%', padding:'5px', marginTop:'5px', background:'transparent', border:'1px solid #9c27b0'}}>Zamknij</button>
                                </div>
                            ) : (
                                <button onClick={() => toggleHistory(v.vehicleId)} style={{marginTop:'8px', width:'100%', padding:'5px', background:'white', border:'1px solid #9c27b0', borderRadius:'3px', cursor: 'pointer'}}>📜 Pokaż Historię</button>
                            )}
                        </div>
                    );
                })}
            </div>

            <div style={{ flexGrow: 1, zIndex: 1, height: '100%' }}>
                <MapContainer center={[51.76, 19.46]} zoom={12} style={{ height: '100%', width: '100%', cursor: addSiteMode ? 'crosshair' : '' }}>
                    <TileLayer url="https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png" attribution="&copy; OpenStreetMap" />
                    <SiteClickPicker active={addSiteMode} onPick={(lat, lng) => setNewSite(ns => ({ ...ns, latitude: lat.toFixed(6), longitude: lng.toFixed(6) }))} />
                    {viewingHistoryFor && historicalPath.length > 0 && <MapCenterUpdater center={historicalPath[0]} zoom={14} />}

                    {/* Obszary budów (geofence) */}
                    {sites.map(s => (
                        <Circle key={s.id} center={[s.latitude, s.longitude]} radius={s.radiusMeters}
                            pathOptions={{ color: '#ff9800', fillColor: '#ffcc80', fillOpacity: 0.25 }}>
                            <Popup>🏗️ {s.name}</Popup>
                        </Circle>
                    ))}
                    {/* Podgląd nowej budowy */}
                    {addSiteMode && newSite.latitude !== '' && (
                        <Circle center={[parseFloat(newSite.latitude), parseFloat(newSite.longitude)]} radius={parseFloat(newSite.radiusMeters) || 150}
                            pathOptions={{ color: '#4CAF50', dashArray: '6', fillOpacity: 0.15 }} />
                    )}

                    {vehicleList.map(v => {
                        const isOffline = v.status === 'OFFLINE';
                        const isShowingHistory = viewingHistoryFor === v.vehicleId;
                        if (v.latitude == null || v.longitude == null) return null;
                        return (
                            <React.Fragment key={v.vehicleId}>
                                {!isOffline && v.trail && v.trail.length > 1 && !isShowingHistory && <Polyline positions={v.trail} color="#2196F3" weight={4} opacity={0.7} />}
                                {isShowingHistory && historicalPath.length > 1 && <Polyline positions={historicalPath} color="#9c27b0" weight={6} />}
                                <Marker position={[v.latitude, v.longitude]} icon={machineIcon(v.machineType, isOffline)}>
                                    <Popup>
                                        <strong>{MACHINE_EMOJI[v.machineType]} {v.machineType} #{v.vehicleId}</strong><br/>
                                        {v.driverName}<br/>
                                        {v.onSite ? `Na budowie: ${v.currentSiteName}` : 'Poza budową'}<br/>
                                        {v.engineHours.toFixed(1)} mtg • {(v.speed || 0).toFixed(0)} km/h
                                    </Popup>
                                </Marker>
                            </React.Fragment>
                        );
                    })}
                </MapContainer>
            </div>

            {/* Modal raportu */}
            {showReport && (
                <div style={{ position: 'fixed', inset: 0, background: 'rgba(0,0,0,0.5)', zIndex: 2000, display: 'flex', justifyContent: 'center', alignItems: 'center', padding: '20px' }} onClick={() => setShowReport(false)}>
                    <div onClick={e => e.stopPropagation()} style={{ background: '#fff', borderRadius: '10px', padding: '20px', width: '600px', maxWidth: '95%', maxHeight: '85vh', overflowY: 'auto' }}>
                        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
                            <h2 style={{ margin: 0 }}>📊 Raport godzin na budowach</h2>
                            <button onClick={() => setShowReport(false)} style={{ background: 'transparent', border: 'none', fontSize: '22px', cursor: 'pointer' }}>✕</button>
                        </div>
                        <div style={{ display: 'flex', gap: '8px', alignItems: 'flex-end', margin: '15px 0' }}>
                            <label style={{ fontSize: '13px' }}>Od:<br/><input type="date" value={reportStart} onChange={e => setReportStart(e.target.value)} /></label>
                            <label style={{ fontSize: '13px' }}>Do:<br/><input type="date" value={reportEnd} onChange={e => setReportEnd(e.target.value)} /></label>
                            <button onClick={runReport} style={{ padding: '7px 16px', background: '#673ab7', color: 'white', border: 'none', borderRadius: '5px', cursor: 'pointer' }}>Odśwież</button>
                        </div>
                        <table style={{ width: '100%', borderCollapse: 'collapse', fontSize: '14px' }}>
                            <thead>
                                <tr style={{ background: '#ede7f6', textAlign: 'left' }}>
                                    <th style={{ padding: '8px' }}>Maszyna</th>
                                    <th style={{ padding: '8px' }}>Budowa</th>
                                    <th style={{ padding: '8px' }}>Godziny</th>
                                    <th style={{ padding: '8px' }}>Pobytów</th>
                                </tr>
                            </thead>
                            <tbody>
                                {reportRows === null && <tr><td colSpan={4} style={{ padding: '10px', color: '#999' }}>Ładowanie…</td></tr>}
                                {reportRows && reportRows.length === 0 && <tr><td colSpan={4} style={{ padding: '10px', color: '#999' }}>Brak danych za ten okres. Uruchom symulację, aby wygenerować wpisy pobytów.</td></tr>}
                                {reportRows && reportRows.map((r, i) => (
                                    <tr key={i} style={{ borderBottom: '1px solid #eee' }}>
                                        <td style={{ padding: '8px' }}>#{r.vehicleId}</td>
                                        <td style={{ padding: '8px' }}>{r.siteName}</td>
                                        <td style={{ padding: '8px', fontWeight: 'bold' }}>{r.hours} h</td>
                                        <td style={{ padding: '8px' }}>{r.visits}</td>
                                    </tr>
                                ))}
                            </tbody>
                        </table>
                    </div>
                </div>
            )}
        </div>
    );
}

function App() {
    const [user, setUser] = useState(null);
    const [error, setError] = useState(null);
    useEffect(() => { window.onerror = (msg) => setError(msg); }, []);
    if (error) return <div style={{ padding: '20px', color: 'red' }}><h1>Błąd krytyczny:</h1>{error}</div>;
    if (!user) return <LoginScreen onLogin={setUser} />;
    return user.role === 'ADMIN' ? <AdminDashboard onLogout={() => setUser(null)} /> : <DriverPanel user={user} onLogout={() => setUser(null)} />;
}
export default App;