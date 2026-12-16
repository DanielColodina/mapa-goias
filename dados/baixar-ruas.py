# Ruas e estradas de Goiás para o sistema achar o caminho sozinho (Overture Maps / OpenStreetMap, atualizado todo mês).
# Uso, na pasta dados: pip install duckdb  |  python baixar-ruas.py ruas.bin 2026-11-18.0
import sys, gzip, struct, math, duckdb
saida, versao = sys.argv[1], sys.argv[2]
pronto = sys.argv[3] if len(sys.argv) > 3 else ''      # banco já baixado (teste)
c = duckdb.connect(pronto, read_only=True) if pronto else duckdb.connect()
if not pronto:
    c.execute("INSTALL httpfs; LOAD httpfs; INSTALL spatial; LOAD spatial; SET s3_region='us-west-2'")
    c.execute(f"""CREATE TABLE ruas AS SELECT id, class, connectors, access_restrictions, ST_AsWKB(geometry) g
        FROM read_parquet('s3://overturemaps-us-west-2/release/{versao}/theme=transportation/type=segment/*')
        WHERE bbox.xmax>=-53.3 AND bbox.xmin<=-45.8 AND bbox.ymax>=-19.6 AND bbox.ymin<=-12.3 AND subtype='road'""")
# mesma ordem das velocidades em MalhaRuas.java; calçada, escada, trilha e ciclovia ficam de fora
TIPO = {'motorway': 0, 'trunk': 1, 'primary': 2, 'secondary': 3, 'tertiary': 4, 'unclassified': 5, 'residential': 6, 'living_street': 7, 'service': 8, 'track': 9, 'unknown': 6}
def ponto(w):
    n, = struct.unpack_from('<I', w, 5)
    v = struct.unpack_from('<%dd' % (2 * n), w, 9)
    return [(v[i], v[i + 1]) for i in range(0, 2 * n, 2)]
def dist(a, b): return math.hypot((b[1] - a[1]), (b[0] - a[0]) * math.cos(math.radians((a[1] + b[1]) / 2)))
def acesso(l):
    """bits: 16 = só ida, 32 = só volta; None = fechado de verdade"""
    f, fechado = 0, False
    for r in l or []:
        if r.get('access_type') != 'denied': continue
        q = r.get('when') or {}
        if q.get('mode') and not set(q['mode']) & {'vehicle', 'motor_vehicle', 'car'}: continue
        if q.get('using') or q.get('during') or q.get('recognized') or q.get('vehicle'): continue
        h = q.get('heading')
        if h == 'backward': f |= 16
        elif h == 'forward': f |= 32
        else: fechado = True
    return 10 if fechado or f == 48 else f                 # particular: passa, mas bem devagar (último recurso)
nos, trechos = {}, []
def no(id_, p):
    if id_ not in nos: nos[id_] = [round(p[1] * 1e5), round(p[0] * 1e5)]
    return id_
cur = c.execute("SELECT id, class, connectors, access_restrictions, g FROM ruas")
while True:
    bloco = cur.fetchmany(20000)
    if not bloco: break
    for id_, cl, con, ar, g in bloco:
        if cl not in TIPO: continue
        l = ponto(bytes(g)); tot = [0.0]
        for a, b in zip(l, l[1:]): tot.append(tot[-1] + dist(a, b))
        if tot[-1] == 0: continue
        ac = acesso(ar); t = 10 if ac == 10 else TIPO[cl] | ac
        cs = sorted({(min(1, max(0, k['at'])), k['connector_id']) for k in con or []})
        if not cs or cs[0][0] > 1e-6: cs.insert(0, (0, id_ + 'a'))
        if cs[-1][0] < 1 - 1e-6: cs.append((1, id_ + 'b'))
        def em(f):
            d = f * tot[-1]
            for i in range(1, len(l)):
                if tot[i] >= d:
                    q = (d - tot[i - 1]) / ((tot[i] - tot[i - 1]) or 1)
                    return (l[i - 1][0] + q * (l[i][0] - l[i - 1][0]), l[i - 1][1] + q * (l[i][1] - l[i - 1][1]))
            return l[-1]
        for (f1, a), (f2, b) in zip(cs, cs[1:]):
            meio = [(round(p[1] * 1e5), round(p[0] * 1e5)) for p, d in zip(l, tot) if f1 * tot[-1] + 1e-9 < d < f2 * tot[-1] - 1e-9]
            trechos.append((no(a, em(f1)), no(b, em(f2)), t, meio))
# só a malha ligada: pedaço solto não leva a lugar nenhum
pai = {k: k for k in nos}
def raiz(x):
    while pai[x] != x: pai[x] = pai[pai[x]]; x = pai[x]
    return x
for a, b, _, _ in trechos: pai[raiz(a)] = raiz(b)
cont = {}
for k in nos: r = raiz(k); cont[r] = cont.get(r, 0) + 1
maior = max(cont, key=cont.get)
fica = [k for k in nos if raiz(k) == maior]
fica.sort(key=lambda k: (nos[k][0] // 500, nos[k][1]))     # vizinhos perto no arquivo: comprime melhor
idx = {k: i for i, k in enumerate(fica)}
trechos = sorted((idx[a], idx[b], t, m) for a, b, t, m in trechos if a in idx and b in idx and (a != b or m))
o = bytearray()
def num(v):
    while v > 127: o.append(v & 127 | 128); v >>= 7
    o.append(v)
def zig(v): num(v << 1 if v >= 0 else (-v << 1) - 1)
num(len(fica)); y = x = 0
for k in fica: zig(nos[k][0] - y); zig(nos[k][1] - x); y, x = nos[k]
num(len(trechos)); u = 0
for a, b, t, m in trechos:
    zig(a - u); zig(b - a); u = a; o.append(t); num(len(m)); y, x = nos[fica[a]]
    for p in m: zig(p[0] - y); zig(p[1] - x); y, x = p
with open(saida, 'wb') as f: f.write(gzip.compress(bytes(o), 9, mtime=0))
print(versao, len(nos), 'cruzamentos,', len(fica), 'ligados,', len(trechos), 'trechos')
