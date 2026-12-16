/* desenha.js — desenhar e corrigir um caminho à mão (Terra Draw sobre o mapa aberto).
   Duas etapas: 1) desenhar, tocando ponto por ponto; 2) corrigir, arrastando os pontos. */
import { TerraDraw, TerraDrawLineStringMode, TerraDrawSelectMode, TerraDrawModeUndoRedo } from './lib/terra-draw/terra-draw.mjs';
import { TerraDrawMapLibreGLAdapter } from './lib/terra-draw/adaptador.mjs';

const AZUL = '#1F6BFF', MARINHO = '#0B3A8C', BRANCO = '#FFFFFF';
let draw = null, linha = null, hist = [], avisa = null, raf = 0;

const r6 = v => Math.round(v * 1e6) / 1e6;
const feicao = () => draw && draw.getSnapshot().find(f => f.geometry.type === 'LineString');
const desenhando = () => draw.getMode() === 'linestring';
// enquanto desenha, o último ponto é só o que segue o mouse: ainda não foi marcado
function pontos() {
  const f = feicao();
  if (!f) return [];
  const c = f.properties.currentlyDrawing ? f.geometry.coordinates.slice(0, -1) : f.geometry.coordinates;
  return c.map(p => [r6(p[0]), r6(p[1])]).filter((p, i, l) => !i || p[0] !== l[i - 1][0] || p[1] !== l[i - 1][1]);
}
function metros(c) {
  const R = Math.PI / 180; let t = 0;
  for (let i = 1; i < c.length; i++) {
    const [x0, y0] = c[i - 1], [x1, y1] = c[i];
    const h = Math.sin((y1 - y0) * R / 2) ** 2 + Math.cos(y0 * R) * Math.cos(y1 * R) * Math.sin((x1 - x0) * R / 2) ** 2;
    t += 12742000 * Math.asin(Math.min(1, Math.sqrt(h)));
  }
  return Math.round(t);
}
const estado = () => { const c = pontos(), d = desenhando(); return { coords: c, metros: metros(c), desenhando: d, desfaz: d ? c.length > 0 : hist.length > 1 }; };
function conta() { if (!raf) raf = requestAnimationFrame(() => { raf = 0; if (draw && avisa) avisa(estado()); }); }

/* coords: caminho para corrigir, ou [] para começar; aoMudar({ coords, metros, desenhando, desfaz }) */
export function abrir(map, coords, aoMudar) {
  sair(); avisa = aoMudar;
  const ponto = { closingPointColor: MARINHO, closingPointWidth: 8, closingPointOutlineColor: BRANCO, closingPointOutlineWidth: 3,
    coordinatePointColor: BRANCO, coordinatePointWidth: 5, coordinatePointOutlineColor: AZUL, coordinatePointOutlineWidth: 3 };
  linha = new TerraDrawLineStringMode({
    showCoordinatePoints: true, pointerDistance: 24, keyEvents: { cancel: null, finish: 'Enter' },   // Esc não apaga o desenho
    styles: { lineStringColor: AZUL, lineStringWidth: 5, ...ponto }
  });
  draw = new TerraDraw({
    adapter: new TerraDrawMapLibreGLAdapter({ map }),
    modes: [linha, new TerraDrawSelectMode({
      pointerDistance: 24, keyEvents: null, allowManualDeselection: false,
      flags: { linestring: { feature: { draggable: false, coordinates: { draggable: true, deletable: true, midpoints: { draggable: true } } } } },
      styles: { selectedLineStringColor: AZUL, selectedLineStringWidth: 5,
        selectionPointColor: BRANCO, selectionPointWidth: 7, selectionPointOutlineColor: MARINHO, selectionPointOutlineWidth: 3,
        midPointColor: AZUL, midPointWidth: 5, midPointOutlineColor: BRANCO, midPointOutlineWidth: 2 }
    })],
    undoRedo: { modeLevel: new TerraDrawModeUndoRedo({ maxStackSize: 5000 }) }
  });
  draw.start();
  draw.on('change', conta);
  draw.on('finish', (id, ctx) => {
    if (ctx.mode === 'linestring') return setTimeout(() => { if (draw) corrigir(pontos()); }, 0);
    guarda();
  });
  if (coords.length > 1) corrigir(coords); else draw.setMode('linestring');
  conta();
}
export function sair() { cancelAnimationFrame(raf); raf = 0; if (draw) draw.stop(); draw = linha = avisa = null; hist = []; }

function guarda() {
  const c = pontos();
  if (JSON.stringify(c) !== JSON.stringify(hist.at(-1))) hist.push(c);
  conta();
}
function corrigir(c, semGuardar) {
  draw.clear();
  draw.setMode('select');
  const [r] = draw.addFeatures([{ type: 'Feature', properties: { mode: 'linestring' }, geometry: { type: 'LineString', coordinates: c } }]);
  if (!r.valid) { draw.setMode('linestring'); return conta(); }
  draw.selectFeature(r.id);
  if (!semGuardar) guarda(); else conta();
}

// botões da tela
export function terminar() {
  if (!draw || !desenhando() || pontos().length < 2) return false;
  linha.onKeyUp({ key: 'Enter', heldKeys: [], preventDefault() {} });   // o mesmo que tocar de novo no último ponto
  return true;
}
export function desfazer() {
  if (!draw) return;
  if (desenhando()) draw.undo();
  else if (hist.length > 1) { hist.pop(); corrigir(hist.at(-1), true); }
  conta();
}
export function recomecar() {
  if (!draw) return;
  draw.clear(); hist = [];
  draw.setMode('linestring');
  conta();
}
