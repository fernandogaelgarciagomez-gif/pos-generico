// Service worker mínimo: permite instalar la web como ícono. No guarda datos en caché (los números siempre se piden
// a la nube); si no hay internet, la página lo dice.
self.addEventListener('install', () => self.skipWaiting());
self.addEventListener('activate', (e) => e.waitUntil(self.clients.claim()));
self.addEventListener('fetch', () => {});
