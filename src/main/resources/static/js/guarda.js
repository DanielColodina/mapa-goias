/* guarda.js — o que fica neste aparelho: lugares guardados, buscas recentes, último caminho e mapas sem internet.
   Nada disso vai para o servidor. */
const le = (k, v) => { try { return JSON.parse(localStorage.getItem(k)) ?? v; } catch (_) { return v; } };
const poe = (k, v) => { try { localStorage.setItem(k, JSON.stringify(v)); } catch (_) { /* sem espaço ou navegação privada */ } };

export const lugares = () => le('mapa.lugares', []);   // [{ id, titulo, nome, lat, lng }]
export const salvaLugar = p => poe('mapa.lugares', [p, ...lugares().filter(x => x.id !== p.id)]);
export const tiraLugar = id => poe('mapa.lugares', lugares().filter(x => x.id !== id));

export const recentes = () => le('mapa.recentes', []);
export function lembra({ nome, lat, lng, precisao }) {
  if (nome && !/^(bairro|cidade)$/.test(precisao)) poe('mapa.recentes', [{ nome, lat, lng, precisao }, ...recentes().filter(r => r.nome !== nome)].slice(0, 5));
}
export const rotaGuardada = () => le('mapa.rota', null);
export const guardaRota = r => poe('mapa.rota', r);
export const vista = () => le('mapa.vista', null);
export const guardaVista = v => poe('mapa.vista', v);

/* mapas sem internet (IndexedDB): { id, nome, limites: [oeste, sul, leste, norte], blob, em } */
let banco = null;
const abre = () => banco || (banco = new Promise((ok, erro) => {
  const r = indexedDB.open('mapa-goias', 1);
  r.onupgradeneeded = () => r.result.createObjectStore('areas', { keyPath: 'id' });
  r.onsuccess = () => ok(r.result); r.onerror = () => { banco = null; erro(r.error); };
}));
async function faz(modo, f) {
  const t = (await abre()).transaction('areas', modo), r = f(t.objectStore('areas'));
  return new Promise((ok, erro) => { t.oncomplete = () => ok(r.result); t.onerror = t.onabort = () => erro(t.error); });
}
export const areas = () => faz('readonly', s => s.getAll()).then(l => l.sort((a, b) => b.em - a.em)).catch(() => []);
export const salvaArea = a => faz('readwrite', s => s.put(a));
export const tiraArea = id => faz('readwrite', s => s.delete(id));
export const cobre = (a, p) => p.lng >= a.limites[0] && p.lat >= a.limites[1] && p.lng <= a.limites[2] && p.lat <= a.limites[3];
