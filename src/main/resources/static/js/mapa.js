/* mapa.js — o mapa (MapLibre + OpenFreeMap): pinos, satélite, linha do caminho, lugares guardados e mapa sem internet. */
import * as ML from './lib/maplibre/maplibre-gl.mjs';
import { PMTiles, Protocol, FileSource } from './lib/pmtiles/pmtiles.mjs';
import { estilo } from './estilo-mapa.js';
export { ML };

export const INICIO = { center: [-49.2648, -16.6869], zoom: 11.5 };   // Goiânia
export const LIVRE = { version: 8, sources: {}, layers: [{ id: 'fundo', type: 'background', paint: { 'background-color': '#F6F7F9' } }] };
const VAZIO = { type: 'FeatureCollection', features: [] };
const ESRI = 'https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}';

let map = null, guardado = false, sat = false, linha = VAZIO, pontos = VAZIO;

/* area: { id, blob } de um mapa guardado, ou null para usar o da internet. onde: { center, zoom } */
export async function abrir(alvo, area, onde) {
  map = new ML.Map({
    container: alvo, style: await desenho(area), ...(onde || INICIO), maxZoom: 19, maxPitch: 0, dragRotate: false, attributionControl: false, fadeDuration: 120,
    locale: { 'Map.Title': 'Mapa', 'Marker.Title': 'Pino' }
  });
  map.touchZoomRotate.disableRotation(); map.keyboard.disableRotation();
  map.on('error', () => {});   // um bloco que falhou não derruba o mapa
  await new Promise(ok => map.once('style.load', ok));
  camadas(); map.on('style.load', camadas);
  return map;
}
async function desenho(area) {
  guardado = !!area;
  return area ? estiloGuardado(area.id, area.blob) : navigator.onLine ? estilo() : LIVRE;
}
// a internet caiu ou voltou: troca o desenho sem perder o lugar, os pinos e a linha
export async function trocar(area) { map.setStyle(await desenho(area), { diff: false }); }

function camadas() {
  const s = map.getStyle(), letras = [guardado ? 'medium' : 'Noto Sans Bold'], nome = s.layers.find(l => l.type === 'symbol');
  // o satélite entra embaixo dos nomes: as ruas continuam escritas
  map.addSource('sat', { type: 'raster', tiles: [ESRI], tileSize: 256, maxzoom: 19 });
  map.addLayer({ id: 'sat', type: 'raster', source: 'sat', layout: { visibility: sat ? 'visible' : 'none' } }, nome && nome.id);
  map.addSource('rota', { type: 'geojson', data: linha });
  const l = { type: 'line', source: 'rota', layout: { 'line-cap': 'round', 'line-join': 'round' } };
  map.addLayer({ ...l, id: 'rota-b', paint: { 'line-color': '#fff', 'line-width': 10 } });
  map.addLayer({ ...l, id: 'rota-l', paint: { 'line-color': '#1A5FD6', 'line-width': 6 } });
  map.addSource('pts', { type: 'geojson', data: pontos, cluster: true, clusterRadius: 42, clusterMaxZoom: 14 });
  const borda = { 'circle-color': '#0B3A8C', 'circle-stroke-width': 3, 'circle-stroke-color': '#fff' };
  map.addLayer({ id: 'cl', type: 'circle', source: 'pts', filter: ['has', 'point_count'], paint: { ...borda, 'circle-radius': ['step', ['get', 'point_count'], 18, 10, 22, 50, 27] } });
  map.addLayer({ id: 'pt', type: 'circle', source: 'pts', filter: ['!', ['has', 'point_count']], paint: { ...borda, 'circle-radius': 10 } });
  if (!s.glyphs) return;   // sem letras (mapa vazio): só os pontos
  map.addLayer({ id: 'cl-n', type: 'symbol', source: 'pts', filter: ['has', 'point_count'],
    layout: { 'text-font': letras, 'text-field': ['to-string', ['get', 'point_count']], 'text-size': 14, 'text-allow-overlap': true }, paint: { 'text-color': '#fff' } });
  map.addLayer({ id: 'pt-n', type: 'symbol', source: 'pts', filter: ['!', ['has', 'point_count']],
    layout: { 'text-font': letras, 'text-field': ['get', 'nome'], 'text-size': 15, 'text-offset': [0, 1.1], 'text-anchor': 'top', 'text-max-width': 9 },
    paint: { 'text-color': '#0B3A8C', 'text-halo-color': '#fff', 'text-halo-width': 2 } });
}
const poe = (f, d) => { const s = map && map.getSource(f); if (s) s.setData(d); };
const feicao = (geometry, properties = {}) => ({ type: 'Feature', properties, geometry });

export const temSat = () => sat;
export function satelite(sim) { sat = sim; if (map.getLayer('sat')) map.setLayoutProperty('sat', 'visibility', sim ? 'visible' : 'none'); }
export function mostraRota(coords) {
  linha = coords ? { type: 'FeatureCollection', features: [feicao({ type: 'LineString', coordinates: coords })] } : VAZIO;
  poe('rota', linha);
}
export function mostraGuardados(lista) {
  pontos = { type: 'FeatureCollection', features: lista.map(p => feicao({ type: 'Point', coordinates: [p.lng, p.lat] }, { id: p.id, nome: p.titulo })) };
  poe('pts', pontos);
}
// o que está debaixo do dedo: { id } de um lugar guardado, { grupo: true } (o mapa aproxima) ou null
export function tocou({ x, y }) {
  const f = map.queryRenderedFeatures([[x - 8, y - 8], [x + 8, y + 8]], { layers: ['pt', 'cl'].filter(c => map.getLayer(c)) })[0];
  if (!f) return null;
  if (!f.properties.point_count) return { id: f.properties.id };
  map.getSource('pts').getClusterExpansionZoom(f.properties.cluster_id).then(zoom => map.easeTo({ center: f.geometry.coordinates, zoom })).catch(() => {});
  return { grupo: true };
}
// pino vermelho; com aoSoltar, dá para arrastar e acertar o ponto
export function pinoEm(m, p, aoSoltar) {
  const k = new ML.Marker({ color: '#EA4335', scale: 1.2, draggable: !!aoSoltar }).setLngLat([p.lng, p.lat]).addTo(m);
  if (aoSoltar) k.on('dragend', () => { const { lat, lng } = k.getLngLat(); aoSoltar({ lat, lng }); });
  else k.getElement().style.pointerEvents = 'none';
  return k;
}
export function enquadra(coords, padding) {
  const b = new ML.LngLatBounds(); for (const c of coords) b.extend(c);
  map.fitBounds(b, { padding, maxZoom: 16, duration: 700 });
}

/* ---------- Mapa guardado no aparelho (PMTiles): abre sem internet ---------- */
const BASE = new URL('./lib/basemap/', import.meta.url).href;
let protocolo = null, camadasBase = null;
function ligaProtocolos() {
  if (protocolo) return;
  protocolo = new Protocol();
  ML.addProtocol('pmtiles', protocolo.tile);
  // só as letras do português ficam guardadas; outros alfabetos ficam em branco em vez de dar erro
  ML.addProtocol('letras', async req => {
    const [fonte, faixa] = req.url.slice(9).split('/');
    if (!['0-255', '256-511', '8192-8447'].includes(faixa)) return { data: new ArrayBuffer(0) };
    return { data: await (await fetch(`${BASE}${fonte}-${faixa}.pbf`)).arrayBuffer() };
  });
}
// região que o mapa guardado cobre: [oeste, sul, leste, norte]
export async function limites(nome) { const h = await protocolo.get(nome).getHeader(); return [h.minLon, h.minLat, h.maxLon, h.maxLat]; }
export async function estiloGuardado(nome, blob) {
  ligaProtocolos();
  if (!camadasBase) camadasBase = await (await fetch(BASE + 'estilo.json')).json();
  protocolo.add(new PMTiles(new FileSource(new File([blob], nome))));
  return { version: 8, glyphs: 'letras://{fontstack}/{range}', sprite: BASE + 'light', layers: structuredClone(camadasBase), sources: { protomaps: { type: 'vector', url: 'pmtiles://' + nome } } };
}
