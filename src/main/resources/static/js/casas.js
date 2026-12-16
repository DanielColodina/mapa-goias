/* casas.js — escreve número, quadra e lote em cima do mapa, pinta o quarteirão escolhido e mostra os lugares por tipo.
   O mapa é do MapLibre; isto é uma folha transparente (canvas) que anda junto com ele. */
const mund = (lat, lng) => { const s = Math.sin(lat * Math.PI / 180); return [(lng + 180) / 360, 0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI)]; };
const geo = (x, y) => [Math.atan(Math.sinh(Math.PI * (1 - 2 * y))) * 180 / Math.PI, x * 360 - 180];

let map = null, cv = null, avisa = () => {};
// liga ao mapa aberto; `fim` é chamado quando chega dado novo, para redesenhar
export function ligar(m, fim) {
  map = m; avisa = fim;
  cv = document.createElement('canvas'); cv.className = 'numeros'; cv.setAttribute('aria-hidden', 'true');
  m.getCanvas().after(cv);   // em cima do mapa e embaixo dos pinos
}

/* ---------- número, quadra e lote (base do IBGE, pelo servidor) ---------- */
const LADO = 250, MAX = 48;   // quadradinhos de 0,004 grau (uns 430 m), os mesmos do servidor
const celas = new Map();      // "y/x" → { p: [...casas], q: [...quadras] } ou null enquanto baixa
let quadras = [], mudou = false;

function pede(k) {
  celas.set(k, null);
  fetch('api/casas/' + k).then(r => r.ok ? r.json() : Promise.reject()).then(l => {
    celas.set(k, l.map(([la, lo, num, qd, lt]) => {
      const [x, y] = mund(la / 1e5, lo / 1e5);
      return { x, y, qd, perto: num ? String(num) : lt ? 'Lt ' + lt : '', tudo: num && lt ? `${num} · Lt ${lt}` : num ? String(num) : lt ? 'Lt ' + lt : '' };
    }));
    while (celas.size > MAX) celas.delete(celas.keys().next().value);
    mudou = true; avisa();
  }).catch(() => setTimeout(() => celas.delete(k), 5000));   // sem rede: tenta de novo daqui a pouco
}
// meio de cada quadra: junta as casas com a mesma quadra que estão perto umas das outras
function contaQuadras() {
  mudou = false;
  const g = new Map(), R = 150 / 40075016 / 0.957;
  for (const c of celas.values()) for (const p of c || []) {
    if (!p.qd) continue;
    const l = g.get(p.qd) || g.set(p.qd, []).get(p.qd);
    const q = l.find(q => Math.hypot(q.x / q.n - p.x, q.y / q.n - p.y) < R);
    if (q) { q.x += p.x; q.y += p.y; q.n++; } else l.push({ x: p.x, y: p.y, n: 1, t: 'Qd ' + p.qd });
  }
  quadras = [...g.values()].flat().filter(q => q.n > 1).map(q => ({ t: q.t, n: q.n, x: q.x / q.n, y: q.y / q.n })).sort((a, b) => b.n - a.n);
}

/* ---------- a quadra escolhida: acha a casa da base mais perto do ponto e junta as vizinhas com a mesma quadra ---------- */
let foco = null;
const baixadas = new Map();
const baixa = k => baixadas.get(k) || baixadas.set(k, fetch('api/casas/' + k).then(r => r.ok ? r.json() : Promise.reject()).catch(() => { baixadas.delete(k); return []; })).get(k);
/* O quarteirão do pino: desenha só as ruas do mapa num quadro pequeno e "enche de tinta" a partir do ponto, até bater nas ruas.
   Assim a quadra aparece pintada mesmo onde a base não tem o número dela. Devolve { cv, x, y, l, dentro(lat, lng) } ou null. */
const QL = 440, QN = 440;   // lado do quadro em metros e em pontos
const espera = ms => new Promise(ok => setTimeout(ok, ms));
async function quarteirao(lat, lng) {
  for (let i = 0; i < 70 && !map.areTilesLoaded(); i++) await espera(200);
  const fonte = Object.keys(map.getStyle().sources).find(s => map.getSource(s).type === 'vector');
  if (!fonte) return null;
  const kx = 111320 * Math.cos(lat * Math.PI / 180), e = QN / QL, cv = document.createElement('canvas'), cx = cv.getContext('2d', { willReadFrequently: true });
  const tela = (la, lo) => [(lo - lng) * kx * e + QN / 2, (lat - la) * 111320 * e + QN / 2];
  cv.width = cv.height = QN; cx.lineCap = cx.lineJoin = 'round'; cx.strokeStyle = '#000';
  let ruas = 0;
  for (const f of map.querySourceFeatures(fonte, { sourceLayer: 'transportation' })) {
    const c = f.properties.class, g = f.geometry;
    if (/path|track|rail|transit|ferry|pier|aerialway|raceway/.test(c) || c === 'service' || f.properties.brunnel === 'tunnel' || !/LineString/.test(g.type)) continue;
    cx.lineWidth = (/motorway|trunk|primary/.test(c) ? 16 : /secondary|tertiary/.test(c) ? 12 : 8) * e; cx.beginPath();
    for (const l of g.type === 'LineString' ? [g.coordinates] : g.coordinates) l.forEach(([lo, la], i) => { const p = tela(la, lo); i ? cx.lineTo(...p) : cx.moveTo(...p); });
    cx.stroke(); ruas++;
  }
  if (!ruas) return null;
  const im = cx.getImageData(0, 0, QN, QN), px = im.data, livre = i => px[i * 4 + 3] < 100, m = QN / 2;
  // o pino pode ter caído em cima da rua: começa no primeiro lugar livre por perto (até 18 m)
  let ini = -1;
  for (let r = 0; r <= 18 * e && ini < 0; r++) for (let a = 0; a < 16; a++) { const x = Math.round(m + r * Math.cos(a * Math.PI / 8)), y = Math.round(m + r * Math.sin(a * Math.PI / 8)); if (livre(y * QN + x)) { ini = y * QN + x; break; } }
  if (ini < 0) return null;
  const cheio = new Uint8Array(QN * QN), fila = [ini]; cheio[ini] = 1; let n = 0;
  while (fila.length) {
    const i = fila.pop(), x = i % QN, y = (i / QN) | 0; n++;
    if (!x || !y || x === QN - 1 || y === QN - 1) return null;   // não é um quarteirão fechado (beira da cidade, chácara)
    for (const j of [i - 1, i + 1, i - QN, i + QN]) if (!cheio[j] && livre(j)) { cheio[j] = 1; fila.push(j); }
  }
  if (n / e / e < 300) return null;
  for (let i = 0; i < QN * QN; i++) {
    const d = i * 4, borda = cheio[i] && !(cheio[i - 2] && cheio[i + 2] && cheio[i - 2 * QN] && cheio[i + 2 * QN]);
    px[d] = 26; px[d + 1] = 115; px[d + 2] = 232; px[d + 3] = borda ? 235 : cheio[i] ? 42 : 0;
  }
  cx.putImageData(im, 0, 0);
  const [x0, y0] = mund(lat + QL / 2 / 111320, lng - QL / 2 / kx), [x1, y1] = mund(lat - QL / 2 / 111320, lng + QL / 2 / kx);
  return { cv, x: x0, y: y0, w: x1 - x0, h: y1 - y0, dentro: (dx, dy) => { const x = Math.round(dx * e + m), y = Math.round(m - dy * e); return x >= 0 && y >= 0 && x < QN && y < QN && !!cheio[y * QN + x]; } };
}
// pedida: quadra que já veio escrita no endereço. Devolve { qd, lt, num, d } (d = metros até essa casa) ou null
export async function quadraDe(lat, lng, pedida, comMapa) {
  let bloco = null;
  // o mapa pode ainda estar chegando nesse lugar (ruas incompletas): tenta de novo por alguns segundos
  for (let i = 0; comMapa && !bloco && i < 7; i++) { if (i) await espera(700); bloco = await quarteirao(lat, lng).catch(() => null); }
  const R = .0016, ks = new Set();
  for (const a of [lat - R, lat + R]) for (const b of [lng - R, lng + R]) ks.add(Math.floor(a * LADO) + '/' + Math.floor(b * LADO));
  if (baixadas.size > 40) baixadas.clear();
  const kx = 111320 * Math.cos(lat * Math.PI / 180), igual = t => String(t || '').toUpperCase().replace(/[^A-Z0-9]/g, '').replace(/^0+(?=.)/, '');
  const ps = (await Promise.all([...ks].map(k => baixa(k)))).flat().filter(p => p[3]).map(([la, lo, num, qd, lt]) => ({ x: (lo / 1e5 - lng) * kx, y: (la / 1e5 - lat) * 111320, num, qd, lt }));
  for (const p of ps) p.d = Math.hypot(p.x, p.y);
  const perto = (l, max) => l.reduce((m, p) => p.d < max && (!m || p.d < m.d) ? p : m, null);
  // dentro do quarteirão pintado, vale a quadra que mais se repete; sem ele, a da casa mais perto
  const casa = bloco ? ps.filter(p => bloco.dentro(p.x, p.y)) : [], votos = new Map();
  for (const p of casa) votos.set(igual(p.qd), (votos.get(igual(p.qd)) || 0) + 1);
  const eleita = [...votos].sort((a, b) => b[1] - a[1])[0];
  const c = pedida ? perto(ps.filter(p => igual(p.qd) === igual(pedida)), 150) : eleita ? perto(casa.filter(p => igual(p.qd) === eleita[0]), 999) : bloco ? null : perto(ps, 45);
  if (!c) return bloco ? { qd: '', lt: '', num: 0, d: 0, forma: [], bloco } : null;
  // vizinhas em corrente (até 35 m uma da outra), para não juntar outra quadra de mesmo número
  const resta = ps.filter(p => p !== c && igual(p.qd) === igual(c.qd) && Math.hypot(p.x - c.x, p.y - c.y) < 170), grupo = [c];
  for (let i = 0; i < grupo.length; i++) for (let j = resta.length - 1; j >= 0; j--) if (Math.hypot(resta[j].x - grupo[i].x, resta[j].y - grupo[i].y) < 35) grupo.push(...resta.splice(j, 1));
  return { qd: String(c.qd), lt: String(c.lt || ''), num: c.num || 0, d: bloco && !pedida ? 0 : c.d, bloco, forma: contorno(grupo).map(([x, y]) => mund(lat + y / 111320, lng + x / kx)) };
}
// contorno do grupo de casas, com uma folga de 7 m
function contorno(g) {
  const p = g.map(q => [q.x, q.y]).sort((a, b) => a[0] - b[0] || a[1] - b[1]), lado = l => {
    const h = [];
    for (const q of l) { while (h.length > 1 && (h.at(-1)[0] - h.at(-2)[0]) * (q[1] - h.at(-2)[1]) - (h.at(-1)[1] - h.at(-2)[1]) * (q[0] - h.at(-2)[0]) <= 0) h.pop(); h.push(q); }
    return h.slice(0, -1);
  };
  const h = [...lado(p), ...lado(p.reverse())];
  if (h.length < 3) return [];
  const mx = h.reduce((s, q) => s + q[0], 0) / h.length, my = h.reduce((s, q) => s + q[1], 0) / h.length;
  return h.map(([x, y]) => { const d = Math.hypot(x - mx, y - my) || 1; return [x + (x - mx) / d * 7, y + (y - my) / d * 7]; });
}
export function pinta(q) { foco = q; }

/* ---------- lugares de um tipo (posto, farmácia…), pelo servidor ---------- */
const GRAU = 25, MAXL = 40;   // quadrados de 0,04 grau (uns 4 km), os mesmos do servidor
const lug = new Map();        // "tipo/y/x" → [...lugares] ou null enquanto baixa
let vistos = [], glifos = {};
function pedeLug(k) {
  lug.set(k, null);
  fetch('api/lugares/' + k).then(r => r.ok ? r.json() : Promise.reject()).then(l => {
    lug.set(k, l.map(([la, lo, nome, onde]) => { const lat = la / 1e5, lng = lo / 1e5, [x, y] = mund(lat, lng); return { x, y, lat, lng, nome, onde }; }));
    while (lug.size > MAXL) lug.delete(lug.keys().next().value);
    avisa();
  }).catch(() => setTimeout(() => lug.delete(k), 5000));
}
// lugar debaixo do dedo
export function tocado(sx, sy) {
  let m = null, d = 24;
  for (const v of vistos) { const k = Math.hypot(v.sx - sx, v.sy - sy); if (k < d) { d = k; m = v.p; } }
  return m;
}
export const quantos = () => [...lug.values()].includes(null) ? -1 : vistos.length;   // -1: ainda baixando
function lugares(cx, cat, sat, lados, tela, cheio, fonte) {
  const [n, o, s, l] = lados, { x0, y0, k, W, H } = tela, ps = [];
  let nc = 0;
  for (let y = Math.floor(s * GRAU); y <= Math.floor(n * GRAU); y++) for (let x = Math.floor(o * GRAU); x <= Math.floor(l * GRAU); x++) {
    if (++nc > 30) break;
    const c = `${cat.k}/${y}/${x}`;
    if (!lug.has(c)) pedeLug(c);
    for (const p of lug.get(c) || []) { const sx = (p.x - x0) * k, sy = (p.y - y0) * k; if (sx > -14 && sy > -14 && sx < W + 14 && sy < H + 14) ps.push({ p, sx, sy }); }
  }
  // onde não cabem dois, um vira bolinha (como nos mapas de celular)
  const grandes = [], bolinhas = [];
  for (const v of ps) (grandes.some(g => Math.abs(g.sx - v.sx) < 30 && Math.abs(g.sy - v.sy) < 30) ? bolinhas : grandes).push(v);
  const bola = (v, r, b) => { cx.beginPath(); cx.arc(v.sx, v.sy, r + b, 0, 7); cx.fillStyle = '#fff'; cx.fill(); cx.beginPath(); cx.arc(v.sx, v.sy, r, 0, 7); cx.fillStyle = cat.cor; cx.fill(); };
  for (const v of bolinhas) bola(v, 4, 1.5);
  const g = glifos[cat.k] || (glifos[cat.k] = new Path2D(cat.d));
  for (const v of grandes) {
    bola(v, 14, 2);
    cx.save(); cx.translate(v.sx - 13, v.sy - 13); cx.scale(26 / 24, 26 / 24); cx.fillStyle = '#fff'; cx.fill(g); cx.restore();
    cheio.push([v.sx - 16, v.sy - 16, v.sx + 16, v.sy + 16]);
  }
  if (tela.z >= 14.6) {
    cx.font = `700 13px ${fonte}`; cx.lineWidth = 4; cx.fillStyle = sat ? '#fff' : cat.cor;
    for (const v of grandes) {
      const t = v.p.nome.replace(/ \([^)]*\)$/, ''), c = t.length > 24 ? t.slice(0, 23).trim() + '…' : t, w = cx.measureText(c).width / 2 + 2, x = v.sx, y = v.sy + 26;
      if (cheio.some(q => x - w < q[2] && x + w > q[0] && y - 8 < q[3] && y + 8 > q[1])) continue;
      cheio.push([x - w, y - 8, x + w, y + 8]); cx.strokeText(c, x, y); cx.fillText(c, x, y);
    }
  }
  vistos = [...grandes, ...bolinhas];
}

// cat: { k, cor, d } do tipo ligado, ou null; pino: [x, y] do pino na tela, ou null
export function desenha(sat, cat, pino) {
  if (!map) return;
  const el = map.getContainer(), ce = map.getCenter(), M = { z: map.getZoom() + 1 };   // o MapLibre conta 512 px por bloco; aqui são 256
  [M.x, M.y] = mund(ce.lat, ce.lng);
  const W = el.clientWidth, H = el.clientHeight, d = Math.min(2, devicePixelRatio || 1), cx = cv.getContext('2d');
  if (cv.width !== Math.round(W * d) || cv.height !== Math.round(H * d)) { cv.width = Math.round(W * d); cv.height = Math.round(H * d); }
  cx.setTransform(d, 0, 0, d, 0, 0); cx.clearRect(0, 0, W, H);
  vistos = [];
  if (M.z < 16.6 && !(cat && M.z >= 12.5)) return;
  const k = 256 * 2 ** M.z, x0 = M.x - W / 2 / k, y0 = M.y - H / 2 / k, x1 = x0 + W / k, y1 = y0 + H / k;
  const [n, o] = geo(x0, y0), [s, l] = geo(x1, y1), usa = [];
  const cheio = pino ? [[pino[0] - 18, pino[1] - 46, pino[0] + 18, pino[1] + 4]] : [];   // não escreve embaixo do pino
  const fonte = getComputedStyle(document.body).fontFamily;
  cx.textAlign = 'center'; cx.textBaseline = 'middle'; cx.lineJoin = 'round';
  cx.strokeStyle = sat ? 'rgba(0,0,0,.8)' : 'rgba(255,255,255,.95)';
  if (foco && foco.bloco && M.z >= 15) { const q = foco.bloco; cx.drawImage(q.cv, (q.x - x0) * k, (q.y - y0) * k, q.w * k, q.h * k); }
  else if (foco && foco.forma.length && M.z >= 15.5) {
    cx.save(); cx.beginPath();
    for (const [x, y] of foco.forma) cx.lineTo((x - x0) * k, (y - y0) * k);
    cx.closePath(); cx.fillStyle = sat ? 'rgba(255,226,122,.22)' : 'rgba(26,115,232,.14)'; cx.fill();
    cx.strokeStyle = sat ? '#FFE27A' : '#1A73E8'; cx.lineWidth = 2.5; cx.stroke(); cx.restore();
  }
  if (cat) lugares(cx, cat, sat, [n, o, s, l], { x0, y0, k, W, H, z: M.z }, cheio, fonte);
  if (M.z < 16.6) return;
  for (let y = Math.floor(s * LADO); y <= Math.floor(n * LADO); y++) for (let x = Math.floor(o * LADO); x <= Math.floor(l * LADO); x++) {
    const c = y + '/' + x;
    if (usa.length >= 30) break;
    usa.push(c);
    if (!celas.has(c)) pede(c); else { const v = celas.get(c); celas.delete(c); celas.set(c, v); }   // usado por último sai por último
  }
  if (mudou) contaQuadras();
  const escreve = (t, wx, wy, tam) => {
    const x = (wx - x0) * k, y = (wy - y0) * k;
    if (x < -20 || y < -10 || x > W + 20 || y > H + 10) return;
    const w = cx.measureText(t).width / 2 + 2, h = tam / 2 + 1;
    for (const c of cheio) if (x - w < c[2] && x + w > c[0] && y - h < c[3] && y + h > c[1]) return;
    cheio.push([x - w, y - h, x + w, y + h]);
    cx.strokeText(t, x, y); cx.fillText(t, x, y);
  };
  cx.font = `700 15px ${fonte}`; cx.lineWidth = 4; cx.fillStyle = sat ? '#FFE27A' : '#0B4FB3';
  for (const q of quadras) escreve(q.t, q.x, q.y, 15);
  if (M.z < 17.6) return;
  cx.font = `600 13.5px ${fonte}`; cx.lineWidth = 3; cx.fillStyle = sat ? '#FFFFFF' : '#39424E';
  for (const c of usa) for (const p of celas.get(c) || []) { const t = M.z >= 18.6 ? p.tudo : p.perto; if (t) escreve(t, p.x, p.y, 13.5); }
}
