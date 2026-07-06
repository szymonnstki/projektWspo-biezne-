// LiveFleet – minimalny service worker.
// Cel: instalowalność PWA ("Dodaj do ekranu głównego") + offline shell.
// ZASADA BEZPIECZEŃSTWA: nigdy nie cache'ujemy /api (w tym strumieni SSE
// EventSource) ani żądań innych niż GET – idą prosto do sieci.

const CACHE = 'livefleet-v1';
const SHELL = ['/'];

self.addEventListener('install', (event) => {
  event.waitUntil(caches.open(CACHE).then((c) => c.addAll(SHELL)));
  self.skipWaiting();
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches.keys().then((keys) =>
      Promise.all(keys.filter((k) => k !== CACHE).map((k) => caches.delete(k)))
    )
  );
  self.clients.claim();
});

self.addEventListener('fetch', (event) => {
  const req = event.request;
  const url = new URL(req.url);

  // Omijamy API, strumienie i wszystko poza GET.
  if (req.method !== 'GET' || url.pathname.startsWith('/api') || url.origin !== self.location.origin) {
    return; // domyślna obsługa sieci
  }

  // Nawigacje (otwarcie apki): najpierw sieć, offline -> cache shell.
  if (req.mode === 'navigate') {
    event.respondWith(
      fetch(req).catch(() => caches.match('/'))
    );
    return;
  }

  // Statyczne zasoby: cache-first z dociąganiem w tle.
  event.respondWith(
    caches.match(req).then((cached) => {
      const network = fetch(req).then((res) => {
        if (res && res.status === 200) {
          const copy = res.clone();
          caches.open(CACHE).then((c) => c.put(req, copy));
        }
        return res;
      }).catch(() => cached);
      return cached || network;
    })
  );
});
