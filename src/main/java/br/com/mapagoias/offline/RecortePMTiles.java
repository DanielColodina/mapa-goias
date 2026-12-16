package br.com.mapagoias.offline;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Recorta uma área de um mapa PMTiles v3 lendo só os pedaços necessários (o mesmo que "pmtiles extract --bbox").
 * Formato: https://github.com/protomaps/PMTiles/blob/main/spec/v3/spec.md
 */
public final class RecortePMTiles {

    /** De onde o mapa é lido: arquivo ou endereço que aceite pedaços (Range). */
    public interface Fonte { byte[] ler(long inicio, int tamanho) throws IOException; }

    /** vezes = quantos blocos seguidos usam o mesmo conteúdo; 0 = aponta para outro índice. */
    record Entrada(long id, long inicio, int tamanho, long vezes) {}

    private static final int CABECALHO = 127, RAIZ_MAX = 16384 - CABECALHO, POR_FOLHA = 2048, JUNTA = 128 * 1024, LEITURA = 4 << 20;

    private RecortePMTiles() {}

    /** bbox = [oeste, sul, leste, norte]. Diminui o zoom máximo até caber em maxBlocos e maxBytes. */
    public static byte[] recortar(Fonte f, double[] bbox, int zoomMax, int maxBlocos, long maxBytes) throws IOException {
        var h = ByteBuffer.wrap(f.ler(0, CABECALHO)).order(ByteOrder.LITTLE_ENDIAN);
        if (h.get(0) != 'P' || h.get(1) != 'M' || h.get(7) != 3) throw new IOException("O mapa de origem não é PMTiles v3");
        if (h.get(97) != 2) throw new IOException("Compressão do índice não suportada");
        var raiz = indice(f.ler(h.getLong(8), Math.toIntExact(h.getLong(16))));
        long folhas = h.getLong(40), dados = h.getLong(56);
        int z = Math.min(zoomMax, h.get(101));
        while (z > 0 && blocos(bbox, z) > maxBlocos) z--;

        var lidas = new HashMap<Long, List<Entrada>>();
        var achados = new TreeMap<Long, Entrada>();
        for (long id : ids(bbox, z)) {
            var e = procura(f, raiz, folhas, id, lidas);
            if (e != null) achados.put(id, e);
        }
        while (z > 0 && achados.values().stream().distinct().mapToLong(Entrada::tamanho).sum() > maxBytes)
            achados.tailMap(primeiro(z--)).clear();
        if (achados.isEmpty()) throw new IOException("Não há mapa para esta área");

        // conteúdos sem repetição, na ordem em que estão na origem
        var partes = new TreeMap<Long, Integer>();
        for (var e : achados.values()) partes.put(e.inicio(), e.tamanho());
        var novo = new HashMap<Long, Long>();
        var corpo = new ByteArrayOutputStream();
        baixa(f, dados, partes, novo, corpo);

        var saida = new ArrayList<Entrada>();
        for (var a : achados.entrySet()) {
            long ini = novo.get(a.getValue().inicio());
            var u = saida.isEmpty() ? null : saida.getLast();
            if (u != null && u.inicio() == ini && u.id() + u.vezes() == a.getKey())
                saida.set(saida.size() - 1, new Entrada(u.id(), ini, u.tamanho(), u.vezes() + 1));
            else saida.add(new Entrada(a.getKey(), ini, a.getValue().tamanho(), 1));
        }
        byte[] meta = f.ler(h.getLong(24), Math.toIntExact(h.getLong(32)));
        return monta(h, meta, saida, achados.size(), partes.size(), corpo.toByteArray(), bbox, z);
    }

    private static byte[] monta(ByteBuffer origem, byte[] meta, List<Entrada> l, int blocos, int conteudos, byte[] corpo, double[] b, int z) throws IOException {
        byte[] raiz = grava(l), folhas = {};
        if (raiz.length > RAIZ_MAX) {   // muitos blocos: índice em duas camadas
            var fs = new ByteArrayOutputStream();
            var topo = new ArrayList<Entrada>();
            for (int i = 0; i < l.size(); i += POR_FOLHA) {
                var parte = l.subList(i, Math.min(l.size(), i + POR_FOLHA));
                byte[] g = grava(parte);
                topo.add(new Entrada(parte.getFirst().id(), fs.size(), g.length, 0));
                fs.writeBytes(g);
            }
            raiz = grava(topo);
            folhas = fs.toByteArray();
        }
        var h = ByteBuffer.allocate(CABECALHO).order(ByteOrder.LITTLE_ENDIAN);
        h.put(origem.array(), 0, CABECALHO);   // tipo e compressão dos blocos continuam os mesmos
        long p = CABECALHO;
        h.putLong(8, p).putLong(16, raiz.length);
        p += raiz.length;
        h.putLong(24, p).putLong(32, meta.length);
        p += meta.length;
        h.putLong(40, p).putLong(48, folhas.length);
        p += folhas.length;
        h.putLong(56, p).putLong(64, corpo.length);
        h.putLong(72, blocos).putLong(80, l.size()).putLong(88, conteudos);
        h.put(96, (byte) 1).put(100, (byte) 0).put(101, (byte) z);
        for (int i = 0; i < 4; i++) h.putInt(102 + 4 * i, (int) Math.round(b[i] * 1e7));
        h.put(118, (byte) z).putInt(119, (int) Math.round((b[0] + b[2]) / 2 * 1e7)).putInt(123, (int) Math.round((b[1] + b[3]) / 2 * 1e7));
        var out = new ByteArrayOutputStream((int) p + corpo.length);
        for (byte[] x : new byte[][]{h.array(), raiz, meta, folhas, corpo}) out.writeBytes(x);
        return out.toByteArray();
    }

    /** Lê os conteúdos juntando os que estão perto, para fazer poucas viagens. */
    private static void baixa(Fonte f, long dados, TreeMap<Long, Integer> partes, Map<Long, Long> novo, ByteArrayOutputStream corpo) throws IOException {
        var grupo = new ArrayList<Map.Entry<Long, Integer>>();
        long fim = 0;
        for (var p : partes.entrySet()) {
            long ate = p.getKey() + p.getValue();
            if (!grupo.isEmpty() && (p.getKey() - fim > JUNTA || ate - grupo.getFirst().getKey() > LEITURA)) {
                descarrega(f, dados, grupo, fim, novo, corpo);
                grupo.clear();
            }
            fim = grupo.isEmpty() ? ate : Math.max(fim, ate);
            grupo.add(Map.entry(p.getKey(), p.getValue()));
        }
        descarrega(f, dados, grupo, fim, novo, corpo);
    }

    private static void descarrega(Fonte f, long dados, List<Map.Entry<Long, Integer>> grupo, long fim, Map<Long, Long> novo, ByteArrayOutputStream corpo) throws IOException {
        long ini = grupo.getFirst().getKey();
        byte[] b = f.ler(dados + ini, Math.toIntExact(fim - ini));
        for (var p : grupo) {
            novo.put(p.getKey(), (long) corpo.size());
            corpo.write(b, (int) (p.getKey() - ini), p.getValue());
        }
    }

    static Entrada procura(Fonte f, List<Entrada> dir, long folhas, long id, Map<Long, List<Entrada>> lidas) throws IOException {
        for (int nivel = 0; nivel < 4; nivel++) {
            int a = 0, b = dir.size() - 1, k = -1;
            while (a <= b) {
                int m = (a + b) >>> 1;
                if (dir.get(m).id() <= id) { k = m; a = m + 1; } else b = m - 1;
            }
            if (k < 0) return null;
            var e = dir.get(k);
            if (e.vezes() > 0) return id < e.id() + e.vezes() ? new Entrada(0, e.inicio(), e.tamanho(), 1) : null;
            dir = lidas.get(e.inicio());
            if (dir == null) {
                dir = indice(f.ler(folhas + e.inicio(), e.tamanho()));
                lidas.put(e.inicio(), dir);
            }
        }
        return null;
    }

    /* ---------- Índice: gzip com números de tamanho variável ---------- */

    static List<Entrada> indice(byte[] gz) throws IOException {
        ByteBuffer b;
        try (var g = new GZIPInputStream(new ByteArrayInputStream(gz))) { b = ByteBuffer.wrap(g.readAllBytes()); }
        int n = Math.toIntExact(numero(b));
        long[] id = new long[n], vezes = new long[n], tam = new long[n], ini = new long[n];
        for (int i = 0; i < n; i++) id[i] = (i == 0 ? 0 : id[i - 1]) + numero(b);
        for (int i = 0; i < n; i++) vezes[i] = numero(b);
        for (int i = 0; i < n; i++) tam[i] = numero(b);
        for (int i = 0; i < n; i++) {
            long v = numero(b);
            ini[i] = v == 0 && i > 0 ? ini[i - 1] + tam[i - 1] : v - 1;   // 0 = logo depois do anterior
        }
        var l = new ArrayList<Entrada>(n);
        for (int i = 0; i < n; i++) l.add(new Entrada(id[i], ini[i], Math.toIntExact(tam[i]), vezes[i]));
        return l;
    }

    static byte[] grava(List<Entrada> l) throws IOException {
        var b = new ByteArrayOutputStream();
        numero(b, l.size());
        long ant = 0, prox = -1;
        for (var e : l) { numero(b, e.id() - ant); ant = e.id(); }
        for (var e : l) numero(b, e.vezes());
        for (var e : l) numero(b, e.tamanho());
        for (var e : l) { numero(b, e.inicio() == prox ? 0 : e.inicio() + 1); prox = e.inicio() + e.tamanho(); }
        var o = new ByteArrayOutputStream();
        try (var g = new GZIPOutputStream(o)) { g.write(b.toByteArray()); }
        return o.toByteArray();
    }

    private static long numero(ByteBuffer b) {
        long v = 0;
        for (int s = 0; ; s += 7) {
            byte x = b.get();
            v |= (long) (x & 0x7f) << s;
            if (x >= 0) return v;
        }
    }

    private static void numero(ByteArrayOutputStream o, long v) {
        while (v > 0x7f) { o.write((int) (v & 0x7f | 0x80)); v >>>= 7; }
        o.write((int) v);
    }

    /* ---------- Blocos do mapa ---------- */

    /** Primeiro id de um zoom: soma dos blocos dos zooms anteriores. */
    static long primeiro(int z) { return ((1L << 2 * z) - 1) / 3; }

    /** Posição do bloco na curva de Hilbert, como o PMTiles numera. */
    static long id(int z, long x, long y) {
        long n = 1L << z, d = 0;
        for (long s = n / 2; s > 0; s /= 2) {
            long rx = (x & s) > 0 ? 1 : 0, ry = (y & s) > 0 ? 1 : 0;
            d += s * s * ((3 * rx) ^ ry);
            if (ry == 0) {
                if (rx == 1) { x = n - 1 - x; y = n - 1 - y; }
                long t = x;
                x = y;
                y = t;
            }
        }
        return primeiro(z) + d;
    }

    /** [x0, y0, x1, y1] */
    private static long[] quadro(double[] b, int z) {
        long n = 1L << z;
        return new long[]{coluna(b[0], n), linha(b[3], n), coluna(b[2], n), linha(b[1], n)};
    }

    private static long coluna(double lng, long n) { return Math.max(0, Math.min(n - 1, (long) Math.floor((lng + 180) / 360 * n))); }

    private static long linha(double lat, long n) {
        double s = Math.sin(Math.toRadians(Math.max(-85.05, Math.min(85.05, lat))));
        return Math.max(0, Math.min(n - 1, (long) Math.floor((0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI)) * n)));
    }

    private static long blocos(double[] b, int z) {
        var q = quadro(b, z);
        return (q[2] - q[0] + 1) * (q[3] - q[1] + 1);
    }

    private static long[] ids(double[] b, int zMax) {
        var l = new ArrayList<Long>();
        for (int z = 0; z <= zMax; z++) {
            var q = quadro(b, z);
            for (long x = q[0]; x <= q[2]; x++) for (long y = q[1]; y <= q[3]; y++) l.add(id(z, x, y));
        }
        long[] r = l.stream().mapToLong(Long::longValue).toArray();
        Arrays.sort(r);
        return r;
    }
}
