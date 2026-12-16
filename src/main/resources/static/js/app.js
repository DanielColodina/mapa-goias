/* app.js — a tela: busca, ficha do lugar, caminho, desenho e mapa sem internet. */
import * as Mapa from './mapa.js';
import * as Casas from './casas.js';
import * as G from './guarda.js';
import { esc, ico, km, dur, aviso, LG, lgIco } from './base.js';
import { metros, lerCompartilhado, partesEnd, acha } from './geo.js';

const $ = s => document.querySelector(s);
const inp = $('#q'), res = $('#res'), pe = $('#pe'), jan = $('#jan');
let map, eu = null, bolinha = null, pino = null, cat = null;
let lugar = null;       // { lat, lng, nome, titulo, id, precisao, q } do pino
let rota = null;        // { pontos, metros, segundos } do caminho na tela
let modo = '';          // '' | 'inicio' (escolhendo de onde sair) | 'desenho'
let achados = [], vez = 0, desenho = null, lapis = null;

/* ---------- servidor ---------- */
async function pede(url, opc) {
  let r;
  try { r = await fetch('api/' + url, opc); } catch (_) { throw new TypeError('Sem conexão. Confira a internet.'); }
  if (r.ok) return r;
  const e = await r.json().catch(() => ({}));
  throw new Error(e.detail || 'Não deu certo. Tente de novo.');
}
const json = async url => (await pede(url)).json();
const meio = () => { const c = map.getCenter(); return { lat: c.lat, lng: c.lng }; };
const perto = () => map.getZoom() < 12 ? '' : `&perto=${meio().lat.toFixed(5)},${meio().lng.toFixed(5)}`;   // desempata a busca ("farmácia", "Rua 10")

/* ---------- folha com número, quadra, lote e lugares ---------- */
let raf = 0;
function pinta() {
  if (!raf) raf = requestAnimationFrame(() => {
    raf = 0;
    const p = lugar && map.project([lugar.lng, lugar.lat]);
    Casas.desenha(Mapa.temSat(), cat && { k: cat, cor: LG[cat][1], d: LG[cat][2] }, p && [p.x, p.y]);
  });
}

/* ---------- busca ---------- */
// "Avenida T 63, 1200 - Setor Bueno, Goiânia/GO" → o endereço e onde fica
const PONTO = /^-?\d+\.\d+, -?\d+\.\d+$/;
function partes(nome) {
  if (PONTO.test(nome)) return ['Ponto no mapa', nome];
  const t = String(nome || '').replace(/\/GO$/, ''), i = t.lastIndexOf(' - ');
  if (i > 0 && t.length - i > 6) return [t.slice(0, i), t.slice(i + 3)];
  const p = t.split(/, | - /); let n = 1;
  while (n < p.length && /^(n?[º°. ]*\d|s\/n|qd|q\.|quadra|lt|l\.|lote)/i.test(p[n])) n++;
  return [p.slice(0, n).join(', '), p.slice(n).join(', ')];
}
const TIPO = [['posto', /^(auto )?posto(?! de sa)|\(posto/], ['farmacia', /^(droga|farm)|\(farm/], ['mercado', /mercad|mercearia|atacad/], ['obra', /ferrag|constru|madeireira|vidra|serralh/],
  ['escola', /escola|col[eé]gio|cmei|creche|faculdade|universidade/], ['igreja', /igreja|par[oó]quia|capela|bas[ií]lica|santu[aá]rio|assembleia de deus|catedral/],
  ['saude', /hospital|cl[ií]nica|sa[uú]de|maternidade|\bupa\b|cais/], ['comida', /restaurante|pizza|lanch|padaria|panif|cafeteria|churrasc|pamonh/]];
const AVISO = { parecido: 'Confira a rua', perto: 'Perto do número', quadra: 'Só a quadra', rua: 'Sem o número' };
const soArea = p => /^(bairro|cidade)$/.test(p);
function linha(a, i) {
  const [t, onde] = a.titulo ? [a.titulo, a.nome] : partes(a.nome), tipo = /\(([^)]+)\)$/.exec(t), d = metros(eu || meio(), a);
  const k = a.precisao === 'lugar' && (TIPO.find(([, r]) => r.test(t.toLowerCase())) || [])[0];
  return `<button class="sug" data-a="achado" data-v="${i}"><span class="s-ic"${k ? ` style="background:${LG[k][1]}"` : ''}>${k ? lgIco(k) : ico(a.id ? 'salvar' : a.rec ? 'relogio' : soArea(a.precisao) ? 'mapa' : 'pin')}</span>
    <span class="s-tx"><b>${esc(tipo ? t.slice(0, tipo.index).trim() : t)}</b><small>${esc([tipo && tipo[1], onde].filter(Boolean).join(' · '))}</small>${AVISO[a.precisao] ? `<em>${AVISO[a.precisao]}</em>` : ''}</span>${d < 1e5 ? `<span class="s-km">${km(d)}</span>` : ''}</button>`;
}
const guardados = q => acha(q, G.lugares(), p => [p.titulo, p.nome]).slice(0, 3);
function lista(l, vazio = '') { achados = l; res.innerHTML = l.length ? l.map(linha).join('') : vazio && `<p>${esc(vazio)}</p>`; }
const fechaLista = () => { vez++; lista([]); };
const ehPonto = q => /https?:|goo\.gl|^geo:/i.test(q) || /^-?\d{1,2}[.,]\d+\s*[,; ]/.test(q) || /\d°/.test(q);

async function sugere() {
  const q = inp.value.trim(), n = ++vez;
  if (!q) return lista(G.recentes().map(r => ({ ...r, rec: 1 })));
  if (q.length < 3 || ehPonto(q)) return lista([]);
  const meus = guardados(q);
  try { const l = await json('sugerir?q=' + encodeURIComponent(q.slice(0, 200)) + perto()); if (n === vez) lista([...meus, ...l]); }
  catch (_) { if (n === vez) lista(meus); }
}
async function busca() {
  const q = inp.value.trim();
  if (!q) return;
  inp.blur();
  const n = ++vez;
  try {
    const c = lerCompartilhado(q);   // aceita endereço, coordenada, mensagem do WhatsApp e link de mapa
    if (c.lat != null && (c.exato || !c.link)) return escolhe({ lat: c.lat, lng: c.lng, nome: c.end, titulo: c.lugar });
    if (c.link) {
      lista([], 'Lendo o link…');
      const r = await json('link?url=' + encodeURIComponent(c.link));
      if (n !== vez) return;
      if (r.lat != null) return escolhe({ lat: r.lat, lng: r.lng, nome: c.end || r.texto || '' });
      if (!r.texto) return lista([], 'Não achei o ponto desse link.');
      c.end = inp.value = r.texto;
    }
    lista([], 'Procurando…');
    const l = [...guardados(q), ...await json('buscar?q=' + encodeURIComponent((c.end || q).slice(0, 200)) + perto())];
    if (n === vez) lista(l, 'Não achei. Tente só a rua e o bairro.');
  } catch (e) { if (n === vez) lista([], e.message); }
}

/* ---------- o lugar escolhido ---------- */
const larga = () => innerWidth > 899;
const folga = () => larga() ? { top: 60, bottom: 60, left: 480, right: 90 } : { top: 130, bottom: pe.offsetHeight + 40, left: 40, right: 80 };
function escolhe(p, zoom = 18) {
  fechaLista();
  if (soArea(p.precisao)) { limpa(); return map.flyTo({ center: [p.lng, p.lat], zoom: p.precisao === 'cidade' ? 12.5 : 14, duration: 900 }); }
  tiraRota(); lugar = { ...p };
  if (p.nome) G.lembra(p);
  poePino(); cartao(); quadra(lugar);
  if (zoom) map.flyTo({ center: [p.lng, p.lat], zoom: Math.max(zoom, map.getZoom()), duration: 900, offset: [larga() ? 120 : 0, larga() ? 0 : -60] });
  if (!p.nome) endereco(lugar);
}
function poePino() {
  if (pino) pino.remove();
  pino = Mapa.pinoEm(map, lugar, p => {
    // ajuste pequeno continua sendo o mesmo endereço; longe, é outro lugar
    const mesmo = lugar.nome && metros(lugar, p) < 150;
    tiraRota();
    lugar = mesmo ? { ...lugar, ...p, precisao: 'ajustado' } : { ...p, nome: '' };
    if (mesmo && lugar.id) { const { id, titulo, nome } = lugar; G.salvaLugar({ id, titulo, nome, ...p }); atualizaGuardados(); }
    cartao(); quadra(lugar); if (!mesmo) endereco(lugar);
  });
}
async function endereco(p) {
  let t = '';
  try { t = (await json(`endereco?lat=${p.lat}&lng=${p.lng}`)).endereco; } catch (_) { /* sem internet: fica o ponto */ }
  if (lugar !== p) return;
  p.nome = t || `${p.lat.toFixed(6)}, ${p.lng.toFixed(6)}`; cartao();
}
// quadra, lote e número em letras grandes, e o quarteirão pintado no mapa
async function quadra(p) {
  Casas.pinta(null); pinta();
  for (const comMapa of [false, true]) {
    const q = await Casas.quadraDe(p.lat, p.lng, partesEnd(p.nome).qd, comMapa).catch(() => null);
    if (lugar !== p) return;
    p.q = q; Casas.pinta(q); cartao(); pinta();
  }
}
function ficha() {
  const p = partesEnd(lugar.nome), q = lugar.q, mesma = q && p.num && String(q.num) === p.num, qd = p.qd || q && q.qd, lt = p.lt || mesma && q.lt;
  const c = [qd && [p.qd || mesma || q.d < 12 ? 'Quadra' : 'Quadra perto', qd], lt && ['Lote', lt], p.num && ['Número', p.num]].filter(Boolean);
  return c.length ? `<div class="fic">${c.map(([t, v]) => `<div><small>${t}</small><b>${esc(v)}</b></div>`).join('')}</div>` : '';
}
function limpa() {
  tiraRota(); lugar = null; if (pino) pino.remove(); pino = null;
  Casas.pinta(null); cartao(); pinta();
}

/* ---------- cartão de baixo ---------- */
const bt = (a, i, t, cls = 'out') => `<button class="btn ${cls}" data-a="${a}">${ico(i)}<span>${t}</span></button>`;
const redondo = (a, i, t) => `<button class="rd" data-a="${a}" aria-label="${t}" title="${t}">${ico(i)}</button>`;
let ultimo = '';
function cartao() {
  const topo = (b, s, sai, rot) => `<div class="c-h"><div><b>${b}</b>${s}</div>${redondo(sai, 'x', rot)}</div>`;
  let h = '';
  if (modo === 'desenho') {
    const d = desenho || { metros: 0, coords: [], desenhando: true };
    h = topo(d.coords.length > 1 ? km(d.metros) : 'Toque no mapa', `<small>${d.desenhando ? 'Toque ponto por ponto' : 'Arraste os pontos para corrigir'}</small>`, 'sairDesenho', 'Fechar o desenho')
      + `<div class="acs">${d.desenhando ? bt('terminar', 'check', 'Terminar', '') : bt('baixar', 'baixar', 'Baixar', '')}${redondo('desfazer', 'undo', 'Desfazer')}${redondo('recomecar', 'lixo', 'Começar de novo')}</div>`;
  } else if (modo === 'inicio') h = topo('De onde você sai?', '<small>Toque no mapa</small>', 'cancelaInicio', 'Cancelar');
  else if (rota) {
    h = topo(`${km(rota.metros)} · ${dur(rota.segundos)}`, `<small>${esc(nomeCurto() || 'Destino')}</small>`, 'fechaRota', 'Fechar o caminho')
      + `<div class="acs">${bt('iniciar', 'nav', 'Iniciar', '')}${redondo('inicio', 'troca', 'Sair de outro lugar')}${redondo('baixar', 'baixar', 'Baixar o caminho')}</div>`;
  } else if (lugar) {
    const [a, b] = partes(lugar.nome), t = lugar.titulo, av = AVISO[lugar.precisao];
    h = topo(esc(t || a || 'Procurando o endereço…'), `<small>${esc(t ? lugar.nome : b)}</small>${av ? `<em>${av}. Arraste o pino para acertar.</em>` : ''}`, 'limpa', 'Fechar')
      + `${ficha()}<div class="acs">${bt('caminho', 'nav', 'Caminho', '')}${redondo('salvar', lugar.id ? 'check' : 'salvar', lugar.id ? 'Lugar guardado' : 'Guardar o lugar')}${redondo('enviar', 'enviar', 'Enviar')}</div>`;
  }
  if (h !== ultimo) pe.innerHTML = ultimo = h;
  pe.hidden = !h;
}
const nomeCurto = () => lugar && (lugar.titulo || partes(lugar.nome)[0]) || '';

/* ---------- onde eu estou ---------- */
function gps() {
  return new Promise((ok, nao) => {
    if (!isSecureContext || !navigator.geolocation) return nao(new Error('A localização só funciona em endereço https.'));
    navigator.geolocation.getCurrentPosition(g => {
      eu = { lat: g.coords.latitude, lng: g.coords.longitude };
      if (!bolinha) { const e = document.createElement('div'); e.className = 'eu'; bolinha = new Mapa.ML.Marker({ element: e }).setLngLat([eu.lng, eu.lat]).addTo(map); }
      bolinha.setLngLat([eu.lng, eu.lat]);
      ok(eu);
    }, e => nao(new Error(e.code === 1 ? 'Libere a localização no navegador.' : 'Não achei o sinal do GPS.')), { enableHighAccuracy: true, timeout: 12000, maximumAge: 30000 });
  });
}

/* ---------- caminho pelas ruas ---------- */
const pedeRota = (de, p) => json(`rotas?deLat=${de.lat}&deLng=${de.lng}&lat=${p.lat}&lng=${p.lng}`);
function tiraRota() { rota = null; if (modo === 'inicio') modo = ''; Mapa.mostraRota(null); }
async function caminho(de) {
  const p = lugar;
  if (!p) return;
  if (!de) try { de = await gps(); } catch (e) { if (lugar === p) { aviso(e.message); modo = 'inicio'; cartao(); } return; }
  try {
    let r;
    try { r = await pedeRota(de, p); } catch (e) {
      const g = G.rotaGuardada();   // sem internet: vale o último caminho feito até este lugar
      if (!(e instanceof TypeError) || !g || metros(g.ate, p) > 60) throw e;
      r = g;
    }
    if (lugar !== p) return;
    rota = r; modo = '';
    G.guardaRota({ pontos: r.pontos, metros: r.metros, segundos: r.segundos, ate: { lat: p.lat, lng: p.lng } });
    Mapa.mostraRota(r.pontos); cartao(); Mapa.enquadra(r.pontos, folga());
  } catch (e) { aviso(e.message); if (lugar === p) { modo = ''; cartao(); } }
}
async function iniciar() {
  const p = lugar, r = rota, N = await import('./navega.js'), a = navigator.onLine ? null : await areaDe(p);
  if (p && r) N.abrir({ nome: nomeCurto(), endereco: p.titulo ? p.nome : partes(p.nome)[1], destino: p, coords: r.pontos, segundos: r.segundos,
    guardado: a && { nome: a.id, blob: a.blob }, rota: de => pedeRota(de, p) });
}

/* ---------- desenhar à mão ---------- */
async function desenhar() {
  jan.close(); limpa();
  lapis = await import('./desenha.js'); modo = 'desenho'; document.body.classList.add('desenha');
  lapis.abrir(map, [], d => { desenho = d; cartao(); }); cartao();
}
function sairDesenho() { lapis.sair(); modo = ''; desenho = null; document.body.classList.remove('desenha'); cartao(); }

/* ---------- janelas ---------- */
function janela(t, h) {
  jan.innerHTML = `<div class="j-h"><h2>${t}</h2>${redondo('fechar', 'x', 'Fechar')}</div>${h}`;
  if (!jan.open) jan.showModal();
}
async function menu() {
  const l = G.lugares(), ar = await G.areas();
  const item = (p, a, i, t, s, del) => `<li><button data-a="${a}" data-v="${p}">${ico(i)}<span><b>${esc(t)}</b><small>${esc(s)}</small></span></button><button class="rd" data-a="${del}" data-v="${p}" aria-label="Apagar ${esc(t)}">${ico('lixo')}</button></li>`;
  janela('Menu', `${bt('desenhar', 'lapis', 'Desenhar um caminho')}${bt('baixarArea', 'baixar', 'Guardar esta área sem internet')}
    ${l.length ? `<h3>Meus lugares</h3><ul>${l.map(p => item(p.id, 'abreLugar', 'salvar', p.titulo, p.nome === p.titulo ? '' : p.nome, 'tiraLugar')).join('')}</ul>` : ''}
    ${ar.length ? `<h3>Áreas sem internet</h3><ul>${ar.map(a => item(a.id, 'abreArea', 'mapa', a.nome, (a.blob.size / 1048576).toLocaleString('pt-BR', { maximumFractionDigits: 1 }) + ' MB', 'tiraArea')).join('')}</ul>` : ''}
    <p class="fontes">Dados: <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener">OpenStreetMap</a>, IBGE (Censo 2022), Overture Maps, OpenFreeMap e Protomaps. Ícones: Organic Maps. Satélite: Esri.</p>`);
}
const novoId = () => Date.now().toString(36) + Math.random().toString(36).slice(2, 6);
const atualizaGuardados = () => Mapa.mostraGuardados(G.lugares());

async function baixaCaminho(formato) {
  const cs = modo === 'desenho' ? desenho && desenho.coords : rota && rota.pontos, nome = modo === 'desenho' ? 'Caminho desenhado' : 'Caminho até ' + (nomeCurto() || 'o destino');
  jan.close();
  if (!cs || cs.length < 2) return aviso('Desenhe pelo menos 2 pontos.');
  try {
    const r = await pede('exportar/' + formato, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ nome: nome.slice(0, 120), geometria: { type: 'LineString', coordinates: cs } }) });
    const a = document.createElement('a'); a.href = URL.createObjectURL(await r.blob());
    a.download = (/filename="?([^";]+)/.exec(r.headers.get('Content-Disposition')) || [0, 'caminho.' + formato])[1];
    a.click(); setTimeout(() => URL.revokeObjectURL(a.href), 30000);
  } catch (e) { aviso(e.message); }
}

/* ---------- mapa sem internet ---------- */
const areaDe = async p => (await G.areas()).find(a => G.cobre(a, p)) || null;
let baixando = false;
async function baixarArea() {
  jan.close();
  if (baixando) return aviso('Já estou guardando uma área.');
  const b = map.getBounds(), o = b.getWest(), s = b.getSouth(), l = b.getEast(), n = b.getNorth(), c = meio();
  if (l - o > .38 || n - s > .38) return aviso('Aproxime mais o mapa e tente de novo.');
  baixando = true; aviso('Guardando o mapa. Pode levar um minuto…');
  try {
    const blob = await (await pede(`offline/mapa.pmtiles?oeste=${o}&sul=${s}&leste=${l}&norte=${n}`)).blob();
    const e = await json(`endereco?lat=${c.lat}&lng=${c.lng}`).catch(() => ({}));
    await G.salvaArea({ id: 'area-' + novoId(), nome: partes(e.endereco)[1] || 'Área guardada', blob, em: Date.now(),
      limites: [Math.floor(o * 100) / 100, Math.floor(s * 100) / 100, Math.ceil(l * 100) / 100, Math.ceil(n * 100) / 100] });
    await numeros(o, s, l, n);
    if (navigator.storage && navigator.storage.persist) navigator.storage.persist().catch(() => {});
    aviso('Pronto. Esta área abre sem internet.');
  } catch (e) { aviso(e.message || 'Não consegui guardar. Confira o espaço do aparelho.'); }
  baixando = false;
}
// números, quadras e lotes da área: passam pelo service worker, que guarda cada quadradinho
async function numeros(o, s, l, n) {
  const ks = [];
  for (let y = Math.floor(s * 250); y <= Math.floor(n * 250); y++) for (let x = Math.floor(o * 250); x <= Math.floor(l * 250); x++) ks.push(y + '/' + x);
  if (ks.length > 900) return;   // área grande: guarda só o mapa
  await Promise.all(Array.from({ length: 6 }, async () => { while (ks.length) await fetch('api/casas/' + ks.pop()).then(r => r.arrayBuffer()).catch(() => {}); }));
}
async function rede() {
  document.body.classList.toggle('semrede', !navigator.onLine);
  if (map) await Mapa.trocar(navigator.onLine ? null : await areaDe(meio()) || (await G.areas())[0]).catch(() => {});
  if (navigator.onLine && lugar && PONTO.test(lugar.nome)) { lugar.nome = ''; endereco(lugar); }   // marcado sem internet: agora dá para saber o endereço
}

/* ---------- toques ---------- */
const ACOES = {
  achado: v => { const a = achados[v]; if (a) { inp.value = a.titulo || partes(a.nome)[0]; escolhe(a); } },
  limpaBusca: () => { inp.value = ''; fechaLista(); inp.focus(); },
  limpa, caminho: () => caminho(), iniciar,
  fechaRota: () => { tiraRota(); cartao(); }, inicio: () => { modo = 'inicio'; cartao(); }, cancelaInicio: () => { modo = ''; cartao(); },
  cat: v => { cat = cat === v ? null : v; chips(); if (cat && map.getZoom() < 12) map.easeTo({ zoom: 13.5 }); pinta(); },
  zoom: v => map.zoomTo(Math.round(map.getZoom()) + +v),
  sat: () => { Mapa.satelite(!Mapa.temSat()); sat(); pinta(); },
  gps: () => gps().then(p => map.flyTo({ center: [p.lng, p.lat], zoom: Math.max(16, map.getZoom()) })).catch(e => aviso(e.message)),
  menu, fechar: () => jan.close(),
  desenhar, sairDesenho, terminar: () => { if (!lapis.terminar()) aviso('Toque em pelo menos 2 pontos.'); }, desfazer: () => lapis.desfazer(), recomecar: () => lapis.recomecar(),
  salvar: () => {
    if (lugar.id) return aviso('Este lugar já está em Meus lugares.');
    janela('Guardar o lugar', `<label for="nomeL">Nome</label><input id="nomeL" maxlength="60" value="${esc(nomeCurto())}">${bt('confirmaLugar', 'check', 'Guardar', '')}`);
    $('#nomeL').select();
  },
  confirmaLugar: () => {
    const titulo = $('#nomeL').value.trim();
    if (!titulo) return $('#nomeL').focus();
    const { nome, lat, lng } = lugar, id = novoId();
    Object.assign(lugar, { id, titulo }); G.salvaLugar({ id, titulo, nome, lat, lng });
    jan.close(); atualizaGuardados(); cartao();
  },
  abreLugar: v => { const p = G.lugares().find(x => x.id === v); jan.close(); if (p) escolhe(p); },
  tiraLugar: v => { G.tiraLugar(v); if (lugar && lugar.id === v) lugar.id = undefined; atualizaGuardados(); cartao(); menu(); },
  baixarArea, abreArea: async v => { const a = (await G.areas()).find(x => x.id === v); jan.close(); if (a) map.fitBounds([a.limites.slice(0, 2), a.limites.slice(2)]); },
  tiraArea: async v => { await G.tiraArea(v); menu(); },
  baixar: () => janela('Baixar o caminho', [['gpx', 'GPX', 'Organic Maps, OsmAnd, relógio'], ['kml', 'KML', 'Google Earth'], ['geojson', 'GeoJSON', 'Programas de mapa']]
    .map(([f, t, s]) => `<button class="btn out" data-a="formato" data-v="${f}">${ico('baixar')}<span>${t}<small>${s}</small></span></button>`).join('')),
  formato: baixaCaminho,
  enviar: async () => {
    const la = lugar.lat.toFixed(6), lo = lugar.lng.toFixed(6), url = `https://www.openstreetmap.org/?mlat=${la}&mlon=${lo}#map=18/${la}/${lo}`, text = [lugar.titulo, lugar.nome].filter(Boolean).join('\n');
    try { if (navigator.share) await navigator.share({ text, url }); else { await navigator.clipboard.writeText(text + '\n' + url); aviso('Copiado.'); } } catch (_) { /* fechou a janela de enviar */ }
  }
};
document.addEventListener('click', ev => {
  const b = ev.target.closest('[data-a]');
  if (b && ACOES[b.dataset.a]) ACOES[b.dataset.a](b.dataset.v);
  else if (ev.target === jan) jan.close();
});
let digita = 0;
inp.addEventListener('input', () => { clearTimeout(digita); digita = setTimeout(sugere, 220); });
inp.addEventListener('focus', sugere);
$('#busca').addEventListener('submit', ev => { ev.preventDefault(); clearTimeout(digita); busca(); });
jan.addEventListener('keydown', ev => { if (ev.key === 'Enter' && ev.target.id === 'nomeL') { ev.preventDefault(); ACOES.confirmaLugar(); } });
addEventListener('keydown', ev => { if (ev.key === 'Escape' && !jan.open) fechaLista(); });

function toque(ev) {
  if (modo === 'desenho') return;
  if (res.innerHTML) return fechaLista();
  const aqui = { lat: Math.round(ev.lngLat.lat * 1e6) / 1e6, lng: Math.round(ev.lngLat.lng * 1e6) / 1e6 };
  if (modo === 'inicio') return caminho(aqui);
  const g = Mapa.tocou(ev.point);
  if (g) { const p = g.id && G.lugares().find(x => x.id === g.id); if (p) escolhe(p, 0); return; }
  const l = cat && Casas.tocado(ev.point.x, ev.point.y);
  escolhe(l ? { lat: l.lat, lng: l.lng, titulo: l.nome, nome: l.onde || l.nome, precisao: 'lugar' } : { ...aqui, nome: '' }, 0);
}
function chips() {
  $('#cats').innerHTML = Object.entries(LG).map(([k, [t, c]]) => `<button class="chip${cat === k ? ' on' : ''}" style="--c:${c}" data-a="cat" data-v="${k}" aria-pressed="${cat === k}">${lgIco(k)}${t}</button>`).join('');
}
function sat() {
  const s = Mapa.temSat();
  $('#sat span').textContent = s ? 'Mapa' : 'Satélite';
  $('#fontes').textContent = s ? 'Imagens © Esri, Maxar, Earthstar · © OpenStreetMap' : '© OpenStreetMap · OpenMapTiles · OpenFreeMap · IBGE';
}

/* ---------- começo ---------- */
for (const el of document.querySelectorAll('[data-i]')) el.insertAdjacentHTML('afterbegin', ico(el.dataset.i));
chips(); sat();
document.body.classList.toggle('semrede', !navigator.onLine);
try {
  const v = G.vista() || Mapa.INICIO, c = { lng: v.center[0], lat: v.center[1] }, area = navigator.onLine ? null : await areaDe(c) || (await G.areas())[0] || null;
  const [o, s, l, n] = area ? area.limites : [];
  map = await Mapa.abrir($('#mapa'), area, area && !G.cobre(area, c) ? { center: [(o + l) / 2, (s + n) / 2], zoom: 14 } : v);
  Casas.ligar(map, pinta);
  map.on('move', pinta); map.on('resize', pinta); map.on('click', toque);
  map.on('moveend', () => { const m = meio(); G.guardaVista({ center: [m.lng, m.lat], zoom: map.getZoom() }); });
  atualizaGuardados(); pinta();
  document.body.classList.add('pronto');
} catch (e) { console.error(e); $('#mapa').innerHTML = '<p>Este aparelho não conseguiu abrir o mapa.</p>'; }
addEventListener('online', rede); addEventListener('offline', rede);
if ('serviceWorker' in navigator && isSecureContext) navigator.serviceWorker.register('sw.js').catch(() => {});
