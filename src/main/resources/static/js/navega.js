/* navega.js — "Iniciar": mapa em tela cheia com o carrinho andando junto com o GPS do celular, até o destino.
   Só é carregado quando alguém toca em Iniciar. Sem internet, segue pelo caminho e pelo mapa já guardados.
   A posição fica neste aparelho: só vai ao nosso servidor para calcular o caminho, e ele não grava. */
import { ML, estiloGuardado, limites, pinoEm, LIVRE } from './mapa.js';
import { esc, ico, km, dur } from './base.js';
import * as C from './geo.js';
import { estilo } from './estilo-mapa.js';

const CARRO = '<svg viewBox="0 0 44 64" width="38" height="55" aria-hidden="true"><rect x="3" y="14" width="6" height="12" rx="2" fill="#0F1B33"/><rect x="35" y="14" width="6" height="12" rx="2" fill="#0F1B33"/><rect x="3" y="41" width="6" height="12" rx="2" fill="#0F1B33"/><rect x="35" y="41" width="6" height="12" rx="2" fill="#0F1B33"/><path d="M22 3c10 0 14 4 14 12v36c0 7-4 10-14 10S8 58 8 51V15C8 7 12 3 22 3z" fill="#1A5FD6" stroke="#fff" stroke-width="3"/><path d="M12 24c3-3 17-3 20 0l-2 8H14z" fill="#E3F3FF"/><path d="M14 49h16l2 5c-4 2-16 2-20 0z" fill="#E3F3FF"/></svg>';
let n = null;   // navegação aberta (uma por vez)

/* o: { nome, endereco, destino: { lat, lng }, coords, segundos, guardado: { nome, blob }, rota(origem) → { pontos, metros, segundos } } */
export function abrir(o) {
  fechar();
  const el = document.createElement('div');
  el.className = 'gps-t'; el.setAttribute('role', 'dialog'); el.setAttribute('aria-modal', 'true'); el.setAttribute('aria-label', 'Caminho até o destino');
  el.innerHTML = `<div class="gps-h"><div class="gps-n"><b data-km>Caminho até o destino</b><span data-tp></span></div><p data-st role="status">Procurando onde você está…</p></div>
    <div class="gps-m"><div data-mapa></div><button class="gps-c" data-volta hidden>${ico('gps')} Voltar ao carrinho</button></div>
    <div class="gps-r"><p><b>${esc(o.nome || 'Destino')}</b>${o.endereco ? `<span>${esc(o.endereco)}</span>` : ''}</p><button class="btn out" data-para>${ico('x')} Parar</button></div>`;
  document.body.append(el); document.body.classList.add('com-gps');
  const q = n = { o, el, map: null, pronto: false, carro: null, rota: null, m: 0, pos: null, alvo: null, ang: 0, seguindo: true, fora: 0, quando: 0, raf: 0, andou: 0, z: 16.6 };
  el.querySelector('[data-para]').onclick = fechar;
  el.querySelector('[data-volta]').onclick = () => segue(q);
  q.tecla = ev => { if (ev.key === 'Escape') fechar(); };
  q.visivel = () => { if (!document.hidden && !q.fim) { acorda(q); ouve(q); } };   // voltou de outro aplicativo: o celular pode ter parado o GPS
  addEventListener('keydown', q.tecla); document.addEventListener('visibilitychange', q.visivel);
  el.querySelector('[data-para]').focus({ preventScroll: true });
  if (!isSecureContext || !navigator.geolocation) return semGps(q, 'O celular só libera a localização no endereço seguro (https).', true);
  if (o.coords && o.coords.length > 1) poeRota(q, o.coords, o.segundos);
  ouve(q); acorda(q);
  abreMapa(q).catch(() => { if (n === q) q.el.querySelector('[data-mapa]').innerHTML = '<p class="vazio">O mapa não abriu. A distância continua aparecendo em cima.</p>'; });
}

export function fechar() {
  const q = n; n = null;
  if (!q) return;
  para(q);
  cancelAnimationFrame(q.raf); clearTimeout(q.espera);
  removeEventListener('keydown', q.tecla); document.removeEventListener('visibilitychange', q.visivel);
  if (q.map) q.map.remove();
  q.el.remove(); document.body.classList.remove('com-gps');
}
function para(q) {
  if (q.ouvindo != null) navigator.geolocation.clearWatch(q.ouvindo);
  q.ouvindo = null;
  if (q.luz) q.luz.release().catch(() => {});
  q.luz = null;
}
const diz = (q, t, cls = '') => { const p = q.el.querySelector('[data-st]'); if (p.textContent !== t) p.textContent = t; p.className = cls; };

function semGps(q, t, prepara) {
  para(q); q.semGps = true; diz(q, t, 'ruim');
  q.el.querySelector('[data-mapa]').innerHTML = `<div class="gps-x">${ico('gps')}<b>${prepara ? 'Abra pelo endereço seguro' : 'A localização está bloqueada'}</b>
    <p>${prepara ? 'O endereço precisa começar com https.' : /iPhone|iPad/.test(navigator.userAgent) ? 'No iPhone: Ajustes → Privacidade → Serviços de Localização → Safari → Durante o uso. Depois toque em Iniciar de novo.' : 'Toque no cadeado ao lado do endereço, libere a Localização e toque em Iniciar de novo.'}</p></div>`;
}
// a tela não apaga durante o trajeto (nem todo celular permite)
async function acorda(q) {
  try { if (navigator.wakeLock) { const l = await navigator.wakeLock.request('screen'); if (n === q && !q.fim) q.luz = l; else l.release(); } } catch (_) { /* sem suporte */ }
}
function ouve(q) {
  if (q.ouvindo != null) navigator.geolocation.clearWatch(q.ouvindo);
  q.ouvindo = navigator.geolocation.watchPosition(g => { if (n === q && !q.fim) chegou(q, g); },
    e => { if (n !== q) return; if (e.code === 1) semGps(q, 'Sem a localização o carrinho não anda.'); else if (!q.pos) diz(q, 'Procurando o sinal do GPS… Vá para um lugar aberto.'); },
    { enableHighAccuracy: true, maximumAge: 1000, timeout: 20000 });
}

/* ---------- Mapa ---------- */
async function abreMapa(q) {
  const g = q.o.guardado;
  let st = null;
  if (g) try { st = await estiloGuardado(g.nome, g.blob); q.lim = await limites(g.nome); } catch (_) { st = null; q.lim = null; }
  if (!st) st = navigator.onLine ? await estilo() : LIVRE;
  if (n !== q || q.semGps) return;
  const d = q.o.destino, ini = q.alvo || (q.rota ? { lng: q.rota.l[0][0], lat: q.rota.l[0][1] } : d);
  const m = q.map = new ML.Map({ container: q.el.querySelector('[data-mapa]'), style: st, center: [ini.lng, ini.lat], zoom: q.pos ? q.z : 14, maxZoom: 19, maxPitch: 0,
    attributionControl: { compact: true, customAttribution: '© OpenStreetMap' } });
  q.el.querySelector('.gps-m').classList.add('tem');
  m.on('style.load', () => { if (n === q) { desenha(q); q.pronto = true; linha(q); } });
  m.on('error', () => {});   // um bloco que faltou não para o carrinho
  pinoEm(m, d);
  // mexeu no mapa: solta o carrinho e volta sozinho depois de 12 s sem tocar
  const solta = () => { q.seguindo = false; clearTimeout(q.espera); q.espera = setTimeout(() => { if (n === q) segue(q); }, 12000); if (q.pos) q.el.querySelector('[data-volta]').hidden = false; };
  for (const ev of ['pointerdown', 'wheel']) m.getCanvasContainer().addEventListener(ev, solta, { passive: true });
  if (q.alvo) poeCarro(q);
}
function desenha(q) {
  const m = q.map, vazio = { type: 'FeatureCollection', features: [] };
  if (m.getSource('gps')) return;
  m.addSource('gps', { type: 'geojson', data: vazio });
  const l = { type: 'line', source: 'gps', layout: { 'line-cap': 'round', 'line-join': 'round' } };
  m.addLayer({ ...l, id: 'gps-b', paint: { 'line-color': '#fff', 'line-width': 12 } });
  m.addLayer({ ...l, id: 'gps-v', filter: ['==', ['get', 'k'], 'feito'], paint: { 'line-color': '#A9B4C6', 'line-width': 7 } });
  m.addLayer({ ...l, id: 'gps-l', filter: ['==', ['get', 'k'], 'falta'], paint: { 'line-color': '#1A5FD6', 'line-width': 7 } });
}
// a parte que já passou fica cinza
function linha(q) {
  if (!q.pronto || !q.rota) return;
  const s = q.map.getSource('gps'); if (!s) return;
  const [a, b] = C.cortaCaminho(q.rota, q.m), f = (k, c) => ({ type: 'Feature', properties: { k }, geometry: { type: 'LineString', coordinates: c } });
  s.setData({ type: 'FeatureCollection', features: [...(a.length > 1 ? [f('feito', a)] : []), ...(b.length > 1 ? [f('falta', b)] : [])] });
}
function poeRota(q, pontos, segundos) {
  q.rota = C.caminho(pontos); q.rota.seg = segundos || 0; q.m = 0; q.fora = 0;
  linha(q);
  // o mapa guardado só cobre a região do caminho: fora dela, usa o mapa da internet
  if (q.lim && navigator.onLine && q.map && pontos.some(([x, y]) => x < q.lim[0] || y < q.lim[1] || x > q.lim[2] || y > q.lim[3])) {
    q.lim = null; q.pronto = false;
    estilo().then(st => { if (n === q) q.map.setStyle(st, { diff: false }); }).catch(() => {});
  }
}

/* ---------- O GPS mandou uma posição nova ---------- */
function chegou(q, g) {
  const c = g.coords, p = { lng: c.longitude, lat: c.latitude }, ac = c.accuracy || 50, ag = Date.now();
  const salto = q.pos ? C.metros(q.pos, p) : 0, dt = q.pos ? Math.max(.2, (ag - q.hora) / 1000) : 1;
  const vel = c.speed != null && c.speed >= 0 ? c.speed : ac < 50 ? salto / dt : 0;
  const rumo = c.heading != null && !isNaN(c.heading) && vel > 1 ? c.heading : salto > Math.max(8, ac / 2) ? C.rumo(q.pos, p) : null;
  const prim = !q.pos;
  if (prim) q.ini = p;
  if (prim || salto > 3) { q.pos = p; }
  q.ult = p; q.hora = ag;
  q.andou = Math.max(q.andou, C.metros(q.ini, p));

  let alvo = p, ang = rumo, falta = null;
  if (q.rota) {
    const a = C.noCaminho(q.rota, p, prim ? null : q.m), perto = a.d <= Math.max(30, Math.min(ac, 60));
    const contra = rumo != null && vel > 3 && Math.abs(C.giro(rumo, a.ang)) > 120;   // indo para o lado errado
    if (perto && !contra) { q.fora = 0; q.m = a.m; alvo = { lng: a.lng, lat: a.lat }; ang = q.rota.tot - a.m > 25 ? C.rumo(alvo, C.pontoEm(q.rota, a.m + 25)) : a.ang; }   // olha um pouco à frente: vira suave na esquina
    else if (prim) q.fora = 3;
    else if (ac <= 80) q.fora++;
    falta = q.rota.tot - a.m + (perto ? 0 : a.d);
  }
  const reta = C.metros(p, q.o.destino);
  if (ac <= 80 && (reta <= 40 || falta != null && !q.fora && falta <= 20 && reta <= 150)) return fim(q, alvo, ang);
  if (!q.rota || q.fora >= 3) refaz(q, p);
  vai(q, alvo, ang == null ? q.ang : ang, prim ? 0 : Math.min(1500, Math.max(300, dt * 1000)));
  q.z += ((vel > 18 ? 15.4 : 16.6) - q.z) * .3;
  if (q.rota && !q.fora) linha(q);
  mostra(q, falta == null ? reta : falta, ac);
}
function mostra(q, falta, ac) {
  const fa = km(falta < 1000 ? Math.round(falta / 10) * 10 : falta), tp = q.el.querySelector('[data-tp]');
  q.el.querySelector('[data-km]').textContent = q.rota ? 'Faltam ' + fa : fa + ' em linha reta';
  if (q.rota && q.rota.seg && q.rota.tot) {
    const s = q.rota.seg * falta / q.rota.tot, h = new Date(Date.now() + s * 1000);
    tp.textContent = `${dur(s)} · chega ${String(h.getHours()).padStart(2, '0')}:${String(h.getMinutes()).padStart(2, '0')}`;
  } else tp.textContent = '';
  if (q.pedindo) return diz(q, q.rota ? 'Fazendo outro caminho…' : 'Fazendo o caminho…');
  if (q.falha && (!q.rota || q.fora)) return diz(q, q.falha, 'ruim');
  if (ac > 150) return diz(q, 'Sinal do GPS fraco: a posição pode estar longe da certa', 'ruim');
  diz(q, q.fora >= 3 ? 'Você saiu do caminho' : q.andou < 20 ? 'Pode sair: o carrinho anda junto com você' : 'Siga a linha azul');
}
// saiu do caminho (ou ainda não tem um): pede outro a partir daqui
async function refaz(q, p) {
  if (q.pedindo || Date.now() - q.quando < 12000) return;
  q.quando = Date.now();
  const sem = q.rota ? 'Sem conexão: volte para a linha azul' : 'Sem conexão: siga para o pino vermelho';
  if (!navigator.onLine) { q.falha = sem; return; }
  q.pedindo = true;
  try {
    const r = await Promise.race([q.o.rota(p), new Promise((_, e) => setTimeout(() => e(new TypeError('demorou')), 10000))]);
    if (n !== q || q.fim) return;
    q.falha = ''; poeRota(q, r.pontos, r.segundos);
    q.pedindo = false;
    if (q.ult) chegou(q, { coords: { longitude: q.ult.lng, latitude: q.ult.lat, accuracy: 30 } });
  } catch (e) { q.falha = e instanceof TypeError ? sem : e.message; if (n === q && !q.fim) diz(q, q.falha, 'ruim'); }
  finally { q.pedindo = false; }
}
function fim(q, alvo, ang) {
  q.fim = true; para(q);
  vai(q, alvo, ang == null ? q.ang : ang, 600);
  if (q.rota) { q.m = q.rota.tot; linha(q); }
  q.el.querySelector('[data-km]').textContent = 'Você chegou'; q.el.querySelector('[data-tp]').textContent = '';
  diz(q, 'É aqui. Confira o número no endereço.', 'bom');
  const b = q.el.querySelector('[data-para]'); b.className = 'btn'; b.innerHTML = ico('check') + ' Pronto';
}

/* ---------- Carrinho: desliza de uma posição para a outra e o mapa vai junto ---------- */
function poeCarro(q) {
  if (!q.map || q.carro) return;
  const e = document.createElement('div'); e.className = 'gps-carro'; e.innerHTML = CARRO;
  q.carro = new ML.Marker({ element: e, rotationAlignment: 'map', pitchAlignment: 'map' }).setLngLat([q.alvo.lng, q.alvo.lat]).setRotation(q.ang).addTo(q.map);
  q.aqui = { ...q.alvo }; camera(q);
}
function camera(q) {
  if (!q.seguindo || !q.map) return;
  const h = q.map.getContainer().clientHeight;
  q.map.jumpTo({ center: [q.aqui.lng, q.aqui.lat], bearing: q.ang, zoom: q.z, padding: { top: Math.round(h * .42), bottom: 0, left: 0, right: 0 } });   // carrinho mais embaixo: sobra vista para a frente
}
function segue(q) {
  clearTimeout(q.espera); q.seguindo = true; q.el.querySelector('[data-volta]').hidden = true;
  if (q.aqui) camera(q);
}
function vai(q, alvo, ang, ms) {
  q.alvo = alvo;
  if (!q.map) { q.ang = ang; return; }
  if (!q.carro) { q.ang = ang; return poeCarro(q); }
  const de = { ...q.aqui }, a0 = q.ang, gira = C.giro(a0, ang), t0 = performance.now();
  if (C.metros(de, alvo) > 500) ms = 0;
  cancelAnimationFrame(q.raf);
  if (C.metros(de, alvo) < .5 && Math.abs(gira) < 2) return camera(q);   // parado: não gasta bateria
  const passo = t => {
    if (n !== q) return;
    const f = ms ? Math.min(1, Math.max(0, (t - t0) / ms)) : 1, fg = Math.min(1, f * 2);
    q.aqui = { lng: de.lng + (alvo.lng - de.lng) * f, lat: de.lat + (alvo.lat - de.lat) * f };
    q.ang = (a0 + gira * fg + 360) % 360;
    q.carro.setLngLat([q.aqui.lng, q.aqui.lat]).setRotation(q.ang); camera(q);
    if (f < 1) q.raf = requestAnimationFrame(passo);
  };
  q.raf = requestAnimationFrame(passo);
}
