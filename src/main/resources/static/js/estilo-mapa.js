/* estilo-mapa.js — cores limpas para o mapa, no jeito dos mapas de celular: chão claro, ruas cinza-azuladas, água e parques suaves
   e nomes de rua maiores. Parte do desenho "liberty" do OpenFreeMap; se não der para baixar, usa o original. */
const ENDERECO = 'https://tiles.openfreemap.org/styles/liberty';
const RUA = '#DCE2EB', MEDIA = '#C6D0DF', GRANDE = '#B2C0D3', RODOVIA = '#8FA5C2';
// [parte do nome da camada, propriedade, valor] — a última regra que servir é a que vale
const CORES = [
  [/^background$/, 'background-color', '#F6F7F9'], [/^landuse_residential$/, 'fill-color', '#F1F3F6'],
  [/^park$/, 'fill-color', '#CDECD2'], [/^park$/, 'fill-opacity', 1], [/^park$/, 'fill-outline-color', 'rgba(0,0,0,0)'],
  [/^landcover_(wood|grass)$/, 'fill-color', '#D6EFDA'], [/^landcover_(wood|grass)$/, 'fill-opacity', .75],
  [/^landuse_(pitch|track)$/, 'fill-color', '#BFE6C6'], [/^landuse_cemetery$/, 'fill-color', '#DCEBDD'],
  [/^landuse_hospital$/, 'fill-color', '#FCE9E9'], [/^landuse_school$/, 'fill-color', '#E9ECF6'],
  [/^water$/, 'fill-color', '#9ADBEE'], [/^waterway_(tunnel|river|other)$/, 'line-color', '#9ADBEE'],
  [/^building$/, 'fill-color', '#E8EAEF'], [/^building$/, 'fill-outline-color', '#D3D8E1'],
  [/^(road|bridge|tunnel)_(minor|street|service_track|link)(_casing)?$/, 'line-color', RUA],
  [/^(road|bridge|tunnel)_secondary_tertiary(_casing)?$/, 'line-color', MEDIA],
  [/^(road|bridge|tunnel)_trunk_primary(_casing)?$/, 'line-color', GRANDE],
  [/^(road|bridge|tunnel)_motorway(_link)?(_casing)?$/, 'line-color', RODOVIA],
  [/^(road|bridge|tunnel)_path_pedestrian$/, 'line-color', '#CFE3D4'],
  [/^highway-name-(minor|major)$/, 'text-color', '#46526A'], [/^highway-name-(minor|major)$/, 'text-halo-color', '#fff'], [/^highway-name-(minor|major)$/, 'text-halo-width', 2],
  [/^poi_/, 'text-color', '#5A6478'], [/^label_/, 'text-color', '#1F2A3D'], [/^label_/, 'text-halo-width', 2], [/^label_other$/, 'text-color', '#5A6478']
];
// aumenta o texto em todos os formatos que o desenho usa: número, { stops } e ["interpolate", …]
function maior(t, k) {
  if (typeof t === 'number') return Math.round(t * k * 10) / 10;
  if (t && t.stops) return { ...t, stops: t.stops.map(([z, v]) => [z, maior(v, k)]) };
  if (Array.isArray(t) && t[0] === 'interpolate') return t.map((v, i) => i > 3 && i % 2 === 0 ? maior(v, k) : v);
  return t;
}
function pinta(s) {
  s.layers = s.layers.filter(l => l.id !== 'natural_earth' && l.id !== 'building-3d');
  delete s.sources.ne2_shaded;
  for (const l of s.layers) {
    for (const [nome, prop, v] of CORES) if (nome.test(l.id)) (l.paint = l.paint || {})[prop] = v;
    if (l.layout && l.layout['text-size'] != null && /^(highway-name|poi_|label_)/.test(l.id)) l.layout['text-size'] = maior(l.layout['text-size'], 1.08);
  }
  return s;
}
let pronto = null;
// devolve uma cópia: cada mapa mexe no seu
export async function estilo() {
  if (!pronto) pronto = Promise.race([fetch(ENDERECO).then(r => r.json()).then(pinta), new Promise((_, n) => setTimeout(n, 4000))]).catch(() => { pronto = null; return ENDERECO; });
  const s = await pronto;
  return typeof s === 'string' ? s : structuredClone(s);
}
