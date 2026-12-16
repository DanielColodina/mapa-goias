/* geo.js — contas de mapa e leitura de endereços. Sem tela e sem internet: testado em testes/geo.test.js. */
const RAD = Math.PI / 180;
const dig = t => String(t ?? '').replace(/\D/g, '');

/* ---------- Endereço que chegou pelo WhatsApp, Maps, Waze… ----------
   Separa o essencial: o ponto (exato = é o próprio lugar; "@" do Maps é só o meio da tela), o link, o endereço escrito, o telefone e o nome. */
// "Torresmo com Mandioca - Av. Raimundo de Aquino, 110 - Vila Pai Eterno" → nome do lugar e endereço, separados
function separaLugar(t) {
  t = String(t || '').trim();
  const VIA = '(?:rua|r\\.|avenida|av\\.?|alameda|al\\.|travessa|tv\\.?|rodovia|rod\\.|estrada|viela|pra[çc]a|pç\\.?|[bg][ro]-?\\s?\\d|quadra|qd\\.?)(?=[\\s.\\d])';
  if (new RegExp('^' + VIA, 'i').test(t)) return { lugar: '', end: t };
  const m = new RegExp('^(.{3,80}?)\\s*(?: [-–·] |, )(?=' + VIA + ')', 'i').exec(t);
  return m ? { lugar: m[1].trim(), end: t.slice(m[0].length).trim() } : { lugar: '', end: t };
}
// endereço escrito → rua, número, quadra, lote, bairro e cidade, cada um no seu lugar
function partesEnd(t) {
  const r = { rua: '', num: '', qd: '', lt: '', bairro: '', cidade: '', resto: '' };
  t = String(t || '').replace(/\s+/g, ' ').replace(/,?\s*\b\d{5}-?\d{3}\b/, '').replace(/,?\s*Brasil\s*$/i, '').trim();
  if (!t || /^https?:/i.test(t) || /^-?\d{1,2}[.,]\d+\s*[,;]/.test(t)) return r;
  const tira = (re, k) => { t = t.replace(re, (_, v) => { r[k] = v.toUpperCase(); return ','; }); };
  tira(/[\s,-]*\b(?:quadra|qda?\b\.?|q\.)\s*:?\s*([a-z]{0,2}-?\d+[a-z]?(?:-[a-z0-9]{1,3})?|[a-z](?=[\s,]|$))\b/i, 'qd');
  tira(/[\s,-]*\b(?:lotes?|lts?\b\.?|l\.)\s*:?\s*(\d+[a-z]?(?:[/-]\d+[a-z]?)?)\b/i, 'lt');
  t = t.replace(/[\s,-]+(?:GO|Goi[áa]s)\.?\s*$/i, '').replace(/\/GO\s*$/i, '');
  const p = t.split(/\s*,\s*|\s+[-–]\s+/).map(x => x.replace(/^[\s\-–.]+|[\s\-–.]+$/g, '')).filter(Boolean);
  if (!p.length) return r;
  const fim = p.length - 1, cid = /^(.{4,}?)\s+(goi[âa]nia|trindade|aparecida de goi[âa]nia|senador canedo|goianira|an[áa]polis|inhumas)$/i.exec(p[fim]);
  if (cid && !/^(?:vila|setor|jardim|parque|rua|avenida|av\.?)$/i.test(cid[1])) p.splice(fim, 1, cid[1], cid[2]);
  const BAI = /^(?:setor|st\.?|bairro|jardim|jd\.?|vila|parque|residencial|res\.?|conjunto|conj\.?|condom[ií]nio|cond\.?|loteamento|ch[áa]cara|centro)\b/i;
  if (!BAI.test(p[0])) r.rua = p.shift();
  if (p.length && /^(?:n[º°.]?\s*)?\d{1,5}\s?[a-z]?$/i.test(p[0])) r.num = p.shift().replace(/^n[º°.]?\s*/i, '');
  else { const m = /^(.*\p{L}{3}.*?)\s+(?:n[º°.]\s*)?(\d{1,5})$/u.exec(r.rua); if (m && !/^(?:rua|avenida|av\.?|r\.|travessa|viela|alameda|rodovia)(?: \p{L}{1,3}-?)?$/iu.test(m[1])) { r.rua = m[1]; r.num = m[2]; } }
  const b = p.findIndex(x => BAI.test(x));
  if (b >= 0) { r.bairro = p[b]; r.cidade = p[b + 1] || ''; r.resto = p.slice(0, b).concat(p.slice(b + 2)).join(', '); }
  else if (p.length > 1) { r.cidade = p.pop(); r.bairro = p.pop(); r.resto = p.join(', '); }
  else if (p.length) r[/^(?:goi[âa]nia|trindade|aparecida de goi[âa]nia|senador canedo|goianira|an[áa]polis|inhumas|abadia de goi[áa]s|guap[óo])$/i.test(p[0]) ? 'cidade' : 'bairro'] = p[0];
  return r;
}

/* ---------- Busca (lugares guardados e recentes) ----------
   Sem acento, em qualquer ordem, por pedaço de palavra, por número com ou sem pontos, e perdoa uma letra errada.
   acha(q, lista, campos) → a lista filtrada, do mais parecido para o menos. campos(x) = [nome, ...outros textos]. */
const simples = t => String(t ?? '').normalize('NFD').replace(/\p{M}/gu, '').toLowerCase();
function quase(a, b) {   // no máximo uma letra trocada, sobrando, faltando ou invertida
  if (Math.abs(a.length - b.length) > 1) return false;
  let i = 0; while (i < a.length && a[i] === b[i]) i++;
  const x = a.slice(i), y = b.slice(i);
  return x.slice(1) === y.slice(1) || x.slice(1) === y || x === y.slice(1) || (x[0] === y[1] && x[1] === y[0] && x.slice(2) === y.slice(2));
}
function acha(q, lista, campos) {
  const ps = simples(q).replace(/(\d)[.\-/()](?=\d)/g, '$1').split(/[^a-z0-9]+/).filter(Boolean);
  if (!ps.length) return lista.slice();
  const todos = dig(q), soNum = !/\p{L}/u.test(q) && todos.length > 2;
  const ver = erro => lista.map((x, i) => {
    const [nome, ...outros] = campos(x).map(simples), tudo = [nome, ...outros].join(' '), num = [nome, ...outros].map(dig).join(' ');
    if (soNum && num.includes(todos)) return { x, i, n: 2 };
    const pn = nome.split(/[^a-z0-9]+/), pt = erro ? tudo.split(/[^a-z0-9]+/) : null;
    let n = nome.startsWith(simples(q).trim()) ? 4 : 0;
    for (const p of ps) {
      if (pn.some(w => w.startsWith(p))) n += 3;
      else if (nome.includes(p)) n += 2;
      else if (/^\d{1,2}$/.test(p) ? tudo.split(/[^a-z0-9]+/).includes(p) : tudo.includes(p) || /^\d+$/.test(p) && num.includes(p)) n += 1;
      else if (erro && p.length > 3 && pt.some(w => quase(p, w) || w.length > p.length && quase(p, w.slice(0, p.length)))) n += .5;
      else return null;
    }
    return { x, i, n };
  }).filter(Boolean).sort((a, b) => b.n - a.n || a.i - b.i).map(r => r.x);
  const l = ver(false);
  return l.length ? l : ver(true);
}

// o link traz rua e número; a base de Goiás sabe a quadra e o lote da mesma casa
function completaEnd(end, perto) {
  const a = partesEnd(end), b = partesEnd(perto), rua = t => simples(t).split(/[^a-z0-9]+/).filter(w => w.length > 2 && !/^(rua|avenida|das|dos|del)$/.test(w)).pop();
  if (!b.qd || a.qd || !a.num || a.num !== b.num || rua(a.rua) !== rua(b.rua)) return end;
  return end.replace(/(, \d{1,5})(?= |,|$)/, `$1, Qd. ${b.qd}${b.lt ? ' Lt. ' + b.lt : ''}`);
}

// ponto de um geohash (link "waze.com/ul/h…")
function geohash(g) {
  const B = '0123456789bcdefghjkmnpqrstuvwxyz', f = [[-180, 180], [-90, 90]];
  let k = 0;
  for (const c of g) { const n = B.indexOf(c); for (let b = 16; b; b >>= 1) { const r = f[k++ % 2]; r[n & b ? 0 : 1] = (r[0] + r[1]) / 2; } }
  return [(f[1][0] + f[1][1]) / 2, (f[0][0] + f[0][1]) / 2];
}

function lerCompartilhado(txt) {
  let t = String(txt || '').replace(/[\u200B-\u200F\u202A-\u202E\uFEFF]/g, '').trim();
  const r = { lat: null, lng: null, exato: false, link: '', end: '', tel: '', nome: '', lugar: '' };
  const poe = (la, lo, ex) => {
    la = +String(la).replace(',', '.'); lo = +String(lo).replace(',', '.');
    if (r.lat != null && (r.exato || !ex) || !(Math.abs(la) <= 90 && Math.abs(lo) <= 180) || !la && !lo) return;
    r.lat = Math.round(la * 1e6) / 1e6; r.lng = Math.round(lo * 1e6) / 1e6; r.exato = ex;
  };
  // quem mandou, quando a mensagem foi copiada: "[15/12/2025 14:22] João Silva: …"
  t = t.replace(/^\[?\d{1,2}\/\d{1,2}(?:\/\d{2,4})?,? \d{1,2}:\d{2}(?::\d{2})?\]?(?: -)? ([^:\n]{2,40}): /gm, (_, n) => { if (!r.nome && !/^\+?[\d\s()-]+$/.test(n)) r.nome = n.trim(); return ''; });
  const N = '(-?\\d{1,3}\\.\\d+)';
  t = t.replace(/(?:https?:\/\/|geo:)\S+|\b(?:maps\.app\.goo\.gl|goo\.gl\/maps|maps\.google\.com|maps\.apple(?:\.com)?|waze\.com)\/\S+/gi, u => {
    let d = u; try { d = decodeURIComponent(u.replace(/\+/g, ' ')); } catch (_) { /* link com % solto */ }
    let m = new RegExp('!3d' + N + '!4d' + N).exec(d) || new RegExp('[?&](?:q|query|ll|destination|center|daddr|coordinate|sll)=(?:loc:)?' + N + ',\\s*' + N).exec(d)
      || new RegExp('/(?:search|place|dir)/(?:[^@]*/)?' + N + ',\\s*' + N).exec(d) || new RegExp('^geo:(?!0,0)' + N + ',' + N).exec(d);
    const w = m ? null : /waze\.com\/ul\/h([0-9b-hjkmnp-z]{8,12})(?![a-z0-9])/i.exec(d);
    if (w) poe(...geohash(w[1].toLowerCase()), true);
    if (m) poe(m[1], m[2], true);
    else if ((m = new RegExp('@' + N + ',' + N).exec(d))) poe(m[1], m[2], false);
    if (!r.link && /goo\.gl|google\.|\/\/maps\.apple|^maps\.apple/i.test(u)) r.link = /^https?:/i.test(u) ? u : 'https://' + u;
    if (!r.end && (m = /[?&](?:q|query|address|daddr|destination)=([^&#]+)/.exec(d)) && !/^\s*(?:loc:)?-?\d+\.\d+,/.test(m[1]) && /\p{L}{3}/u.test(m[1])) r.end = m[1].trim();
    return '\n';
  });
  // o ponto pode vir solto no texto: "-16.68, -49.25" ou 16°40'49.1"S 49°15'11.9"W
  t = t.replace(/(-?\d{1,2}[.,]\d{4,})\s*[,; ]\s*(-?\d{1,3}[.,]\d{4,})/, (_, a, b) => { poe(a, b, true); return '\n'; });
  t = t.replace(/(\d{1,2})°\s*(\d{1,2})['′]\s*(\d{1,2}(?:[.,]\d+)?)["″]\s*([NS])[\s,]*(\d{1,3})°\s*(\d{1,2})['′]\s*(\d{1,2}(?:[.,]\d+)?)["″]\s*([WOEL])/i, (_, a, b, c, h, d, e, f, k) => {
    const g = (x, y, z) => +x + y / 60 + String(z).replace(',', '.') / 3600;
    poe(g(a, b, c) * (/s/i.test(h) ? -1 : 1), g(d, e, f) * (/[wo]/i.test(k) ? -1 : 1), true); return '\n';
  });
  t = t.replace(/(?:\+?55\s*)?\(?\b\d{2}\)?\s*9?\s?\d{4}[-\s]?\d{4}\b/, x => { const d = dig(x); if (d.length < 10) return x; r.tel = d.length > 11 ? d.slice(-11) : d; return '\n'; });
  // linhas com cara de endereço; conversa ("bom dia, pode vir amanhã") fica de fora
  const CARA = /(?:^|[^\p{L}])(?:rua|r\.|av\.?|avenida|alameda|al\.|travessa|tv\.?|rodovia|rod\.|br[- ]?\d|go[- ]?\d|estrada|viela|pra[çc]a|qd\.?|q\.? ?\d|quadra|lt\.?|lote|setor|st\.|bairro|jd\.?|jardim|vila|res\.?|residencial|cond\.?|condom[ií]nio|conjunto|conj\.?|parque|loteamento|fazenda|ch[áa]cara|cep|n[º°])(?=[^\p{L}]|$)/iu;
  const ini = /^.{0,30}?\b(?:meu endere[çc]o|endere[çc]o|localiza[çc][ãa]o|fica|moro|local|obra)(?: (?:da|do|de|[ée]|na|no|aqui|atual|obra|casa|servi[çc]o))*\s*[:\-–]?\s+/i;
  const ls = t.split(/\n+/).map(l => l.replace(/[*_~]/g, '').replace(/\s+/g, ' ').trim()).filter(l => l.length > 2);
  const bons = ls.filter(l => CARA.test(l) || /\p{L}{3}.*,\s*\d{1,5}\b/u.test(l)).map(l => { const c = l.replace(ini, ''); return CARA.test(c) ? c : l; });
  if (bons.length) r.end = bons.join(', ');
  else if (!r.end && r.lat == null && !r.link && ls.length === 1 && /\d/.test(ls[0])) r.end = ls[0];
  r.end = r.end.replace(/,?\s*(?:Brasil|Brazil)\s*$/i, '').replace(/[,;.\s]+$/, '').slice(0, 200);
  Object.assign(r, separaLugar(r.end));
  return r;
}

/* ---------- Trajeto (carrinho do GPS) ----------
   caminho: pontos [lng, lat] com os metros andados até cada um. */
function metros(a, b) {
  const h = Math.sin((b.lat - a.lat) * RAD / 2) ** 2 + Math.cos(a.lat * RAD) * Math.cos(b.lat * RAD) * Math.sin((b.lng - a.lng) * RAD / 2) ** 2;
  return 12742000 * Math.asin(Math.min(1, Math.sqrt(h)));
}
// direção em graus: 0 = norte, 90 = leste
const rumo = (a, b) => (Math.atan2((b.lng - a.lng) * Math.cos((a.lat + b.lat) / 2 * RAD), b.lat - a.lat) / RAD + 360) % 360;
const giro = (de, ate) => ((ate - de) % 360 + 540) % 360 - 180;   // volta mais curta, de -180 a 180
const pt = p => ({ lng: p[0], lat: p[1] });
function caminho(l) {
  const ac = [0];
  for (let i = 1; i < l.length; i++) ac.push(ac[i - 1] + metros(pt(l[i - 1]), pt(l[i])));
  return { l, ac, tot: ac[ac.length - 1] };
}
// ponto do caminho mais perto de p. de = metros já andados: procura primeiro ali na frente, porque o caminho pode passar duas vezes pela mesma rua
function noCaminho(r, p, de) {
  const kx = 111195 * Math.cos(p.lat * RAD), ky = 111195;
  const busca = (ini, fim) => {
    let m = null;
    for (let i = 0; i + 1 < r.l.length; i++) {
      if (r.ac[i + 1] < ini || r.ac[i] > fim) continue;
      const [ax, ay] = r.l[i], [bx, by] = r.l[i + 1], dx = (bx - ax) * kx, dy = (by - ay) * ky, q = dx * dx + dy * dy;
      if (!q) continue;
      const f = Math.max(0, Math.min(1, ((p.lng - ax) * kx * dx + (p.lat - ay) * ky * dy) / q)), lng = ax + (bx - ax) * f, lat = ay + (by - ay) * f;
      const d = Math.hypot((p.lng - lng) * kx, (p.lat - lat) * ky);
      if (!m || d < m.d) m = { d, m: r.ac[i] + (r.ac[i + 1] - r.ac[i]) * f, lng, lat, ang: rumo(pt(r.l[i]), pt(r.l[i + 1])) };
    }
    return m;
  };
  const ali = de == null ? null : busca(de - 60, de + 400);
  return ali && ali.d <= 35 ? ali : busca(0, Infinity) || { d: metros(p, pt(r.l[0])), m: 0, lng: r.l[0][0], lat: r.l[0][1], ang: 0 };
}
// ponto a m metros do começo
function pontoEm(r, m) {
  let i = 1; while (i < r.l.length - 1 && r.ac[i] < m) i++;
  const t = r.ac[i] - r.ac[i - 1], f = t ? Math.max(0, Math.min(1, (m - r.ac[i - 1]) / t)) : 0, a = r.l[i - 1], b = r.l[i];
  return { lng: a[0] + (b[0] - a[0]) * f, lat: a[1] + (b[1] - a[1]) * f };
}
// separa o que já passou do que falta
function cortaCaminho(r, m) {
  let i = 1; while (i < r.l.length - 1 && r.ac[i] < m) i++;
  const t = r.ac[i] - r.ac[i - 1], f = t ? Math.max(0, Math.min(1, (m - r.ac[i - 1]) / t)) : 0, a = r.l[i - 1], b = r.l[i], c = [a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f];
  return [m > 0 ? [...r.l.slice(0, i), c] : [], m < r.tot ? [c, ...r.l.slice(i)] : []];
}

export { metros, rumo, giro, caminho, noCaminho, pontoEm, cortaCaminho, lerCompartilhado, separaLugar, partesEnd, completaEnd, acha, simples };
