/* sw.js — abre o mapa sem internet. Rede primeiro; sem rede, o que já foi guardado. */
const CASCA = 'mapa-goias-casca-1', DADOS = 'mapa-goias-dados-1';
const LIB = 'js/lib/', BASE = LIB + 'basemap/';
const ARQ = ['./', 'app.css', 'icone.svg', 'manifest.webmanifest', ...['app', 'base', 'casas', 'desenha', 'estilo-mapa', 'geo', 'guarda', 'mapa', 'navega'].map(f => `js/${f}.js`),
  LIB + 'maplibre/maplibre-gl.css', LIB + 'maplibre/maplibre-gl.mjs', LIB + 'maplibre/maplibre-gl-worker.mjs', LIB + 'pmtiles/pmtiles.mjs', LIB + 'terra-draw/terra-draw.mjs', LIB + 'terra-draw/adaptador.mjs',
  BASE + 'estilo.json', ...['light.json', 'light.png', 'light@2x.json', 'light@2x.png'].map(f => BASE + f),
  ...['medium', 'regular'].flatMap(p => ['0-255', '256-511', '8192-8447'].map(f => `${BASE}${p}-${f}.pbf`))];

self.addEventListener('install', ev => ev.waitUntil(caches.open(CASCA).then(c => c.addAll(ARQ)).then(() => self.skipWaiting())));
self.addEventListener('activate', ev => ev.waitUntil(caches.keys()
  .then(ks => Promise.all(ks.filter(k => k.startsWith('mapa-goias-') && k !== CASCA && k !== DADOS).map(k => caches.delete(k)))).then(() => self.clients.claim())));
self.addEventListener('fetch', ev => {
  const r = ev.request, u = new URL(r.url);
  if (r.method !== 'GET' || u.origin !== location.origin) return;
  const api = u.pathname.includes('/api/');
  if (api && !/\/api\/(casas|lugares)\//.test(u.pathname)) return;   // busca, rota e posição nunca ficam guardadas aqui
  ev.respondWith((async () => {
    const c = await caches.open(api ? DADOS : CASCA);
    try {
      const x = await fetch(r);
      if (x.ok) ev.waitUntil(c.put(r, x.clone()).catch(() => {}));
      return x;
    } catch (e) {
      const x = await c.match(r) || r.mode === 'navigate' && await c.match('./');
      if (x) return x;
      throw e;
    }
  })());
});
