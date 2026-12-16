import { test as t } from 'node:test';
import assert from 'node:assert';
import * as C from '../src/main/resources/static/js/geo.js';

t('carrinho: posição, direção e quanto falta no caminho', () => {
  const k = 1 / 111195, r = C.caminho([[0, 0], [0, 1000 * k], [1000 * k, 1000 * k], [1000 * k, 0]].map(([x, y]) => [x - 49, y]));   // 1 km norte, 1 km leste, 1 km sul
  assert(Math.abs(r.tot - 3000) < 5);
  const a = C.noCaminho(r, { lng: -49 + 10 * k, lat: 400 * k }, null);
  assert(Math.abs(a.m - 400) < 3 && Math.abs(a.d - 10) < 1 && a.ang < 1);
  assert(Math.abs(C.noCaminho(r, { lng: -49 + 500 * k, lat: 1000 * k }, 1450).ang - 90) < 1);
  // caminho que volta pela mesma rua: continua de onde estava, não pula para o fim
  const v = C.caminho([[-49, 0], [-49, 1000 * k], [-49, 0]]);
  assert(C.noCaminho(v, { lng: -49, lat: 300 * k }, 290).m < 310); assert(C.noCaminho(v, { lng: -49, lat: 300 * k }, 1650).m > 1690);
  assert.strictEqual(C.giro(350, 10), 20); assert.strictEqual(C.giro(10, 350), -20);
  const [p, f] = C.cortaCaminho(r, 1500); assert(Math.abs(C.caminho(p).tot - 1500) < 3 && Math.abs(C.caminho(f).tot - 1500) < 5);
  assert.deepStrictEqual(C.cortaCaminho(r, 0)[0], []); assert.deepStrictEqual(C.cortaCaminho(r, r.tot)[1], []);
});

t('endereço compartilhado: pega só o essencial', () => {
  const L = C.lerCompartilhado, ponto = (x, la, lo, ex = true) => { const r = L(x); assert.deepStrictEqual([r.lat, r.lng, r.exato], [la, lo, ex], x); return r; };
  // localização do WhatsApp
  ponto('https://maps.google.com/?q=-16.680300,-49.253300', -16.6803, -49.2533);
  ponto('Localização: https://maps.google.com/?q=-16.6803%2C-49.2533&z=17', -16.6803, -49.2533);
  ponto('geo:-16.6803,-49.2533?q=-16.6803,-49.2533(Obra)', -16.6803, -49.2533);
  ponto('geo:0,0?q=-16.6803,-49.2533(Obra)', -16.6803, -49.2533);
  ponto('https://waze.com/ul?ll=-16.6803%2C-49.2533&navigate=yes', -16.6803, -49.2533);
  ponto('https://maps.apple.com/?ll=-16.6803,-49.2533&q=Obra', -16.6803, -49.2533);
  ponto('-16.6803, -49.2533', -16.6803, -49.2533);
  ponto('16°40\'49.1"S 49°15\'11.9"W', -16.680306, -49.253306);
  // o lugar vale mais que o meio da tela; só o meio da tela não é exato
  ponto('https://www.google.com/maps/place/X/@-16.6,-49.2,17z/data=!3d-16.6803!4d-49.2533', -16.6803, -49.2533);
  ponto('https://www.google.com/maps/@-16.6803,-49.2533,17z', -16.6803, -49.2533, false);
  // do iPhone: Mapas da Apple (link novo e curto) e Waze com o ponto em código
  ponto('https://maps.apple.com/place?address=Rua%2010,%20Trindade&coordinate=-16.6803,-49.2533&name=Obra', -16.6803, -49.2533);
  assert.strictEqual(L('https://maps.apple.com/place?address=Rua%2010,%20Trindade&coordinate=-16.6803,-49.2533').end, 'Rua 10, Trindade');
  assert.strictEqual(L('https://maps.apple/p/AbC123').link, 'https://maps.apple/p/AbC123');
  const wz = L('Use o Waze para dirigir até Obra: https://waze.com/ul/h75cm3vdzbx'); assert(wz.exato && Math.abs(wz.lat) <= 90);
  { const g = L('https://waze.com/ul/hu4pruydqqvj'); assert(g.exato && Math.abs(g.lat - 57.64911) < 1e-4 && Math.abs(g.lng - 10.40744) < 1e-4); }   // exemplo conhecido de geohash
  let r = L('Casa do João\nhttps://maps.app.goo.gl/AbC123');
  assert.strictEqual(r.link, 'https://maps.app.goo.gl/AbC123'); assert.strictEqual(r.lat, null); assert.strictEqual(r.end, '');
  // mensagem com conversa, telefone e endereço
  r = L('Bom dia, tudo bem?\nMeu endereço é Rua 10, Qd. 5 Lt. 12, Setor Central, Trindade - GO\nMeu número é (62) 99999-1234\nObrigado!');
  assert.strictEqual(r.end, 'Rua 10, Qd. 5 Lt. 12, Setor Central, Trindade - GO'); assert.strictEqual(r.tel, '62999991234');
  r = L('[15/12/2025 14:22] João Silva: Av. T-63, 1200, Setor Bueno\n[15/12/2025 14:23] João Silva: https://maps.google.com/?q=-16.71,-49.27');
  assert.strictEqual(r.nome, 'João Silva'); assert.strictEqual(r.end, 'Av. T-63, 1200, Setor Bueno'); assert.strictEqual(r.lat, -16.71);
  r = L('https://maps.google.com/?q=Rua+10,+250,+Trindade+-+GO&ftid=0x1:0x2');
  assert.strictEqual(r.end, 'Rua 10, 250, Trindade - GO'); assert.strictEqual(r.lat, null); assert(r.link);
  // CEP e quadra não viram telefone nem ponto
  r = L('Rua das Flores, 120, Vila Maria, 75380-000'); assert.strictEqual(r.tel, ''); assert.strictEqual(r.lat, null); assert.strictEqual(r.end, 'Rua das Flores, 120, Vila Maria, 75380-000');
  assert.deepStrictEqual(Object.values(L('oi, pode vir amanhã?')).filter(Boolean), []);
});

t('endereço em partes: quadra, lote, número', () => {
  const p = (x, o) => { const r = C.partesEnd(x); for (const k in o) assert.strictEqual(r[k], o[k], x + ' → ' + k); };
  p('Av. das Palmeiras, 110 - Vila Modelo, Trindade - GO', { rua: 'Av. das Palmeiras', num: '110', bairro: 'Vila Modelo', cidade: 'Trindade', qd: '' });
  p('Rua 10, Qd. 12 Lt. 5 - Setor Bueno, Goiânia/GO', { rua: 'Rua 10', num: '', qd: '12', lt: '5', bairro: 'Setor Bueno', cidade: 'Goiânia' });
  p('Rua C-234, Qd. B Lt. 1/2 - Nova Suíça, Goiânia/GO', { rua: 'Rua C-234', qd: 'B', lt: '1/2' });
  p('Rua JB-5, Quadra 14, Lote 2, Jardim Balneário, Goiânia - GO, 74590-000', { rua: 'Rua JB-5', qd: '14', lt: '2', cidade: 'Goiânia' });
  p('Avenida T 63, 1200 - Setor Bueno, Goiânia/GO', { num: '1200', qd: '' });
  p('Vila Maria, Trindade', { rua: '', bairro: 'Vila Maria', cidade: 'Trindade' });
  p('https://maps.app.goo.gl/AbC123', { rua: '', num: '' });
  assert.strictEqual(C.completaEnd('Av. das Palmeiras, 110 - Vila Modelo, Trindade - GO', 'Avenida das Palmeiras, 110, Qd. 3 Lt. 9 - Vila Modelo, Trindade/GO'), 'Av. das Palmeiras, 110, Qd. 3 Lt. 9 - Vila Modelo, Trindade - GO');
  assert.strictEqual(C.completaEnd('Av. das Palmeiras, 110 - X', 'Avenida das Palmeiras, 90, Qd. 3 - X'), 'Av. das Palmeiras, 110 - X');   // outra casa: não inventa
  assert.deepStrictEqual(C.separaLugar('Padaria Modelo - Av. Brasil, 10 - Centro'), { lugar: 'Padaria Modelo', end: 'Av. Brasil, 10 - Centro' });
});

t('busca única: sem acento, em pedaços, por telefone e com uma letra errada', () => {
  const l = [['João da Silva', '(62) 99999-1234', 'Rua 10, Trindade'], ['Maria Souza', '62988887777', 'Setor Bueno'], ['Joana Araújo', '', 'Rua São João']];
  const a = q => C.acha(q, l, x => x).map(x => x[0]);
  assert.deepStrictEqual(a('joao'), ['João da Silva', 'Joana Araújo']);
  assert.deepStrictEqual(a('silva joao'), ['João da Silva']);
  assert.deepStrictEqual(a('99999 1234'), ['João da Silva']);
  assert.deepStrictEqual(a('62 98888'), ['Maria Souza']);
  assert.deepStrictEqual(a('mraia'), ['Maria Souza']);
  assert.deepStrictEqual(a('trindade 10'), ['João da Silva']);
  assert.deepStrictEqual(a('xyz'), []);
  assert.strictEqual(a('').length, 3);
});
