package br.com.mapagoias.endereco;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * Tira do arquivo do Centro-Oeste (download.geofabrik.de, formato .osm.pbf) as ruas, os lugares com nome e os números de casa de Goiás,
 * nos três textos que o GeraLugares lê. Contorno do estado: malha do IBGE em GeoJSON.
 *
 * Uso, na pasta backend: ...LeOsm centro-oeste-latest.osm.pbf goias.json pasta-de-saida   (gera ruas.txt, lugares.txt e numeros.txt)
 */
public final class LeOsm {

    private static final String[] LUGAR = {"place", "amenity", "shop", "leisure", "tourism", "office", "building", "landuse"};

    /** Leitor mínimo de protobuf sobre um pedaço de bytes. */
    private static final class Pb {
        final byte[] b;
        int i, fim, campo;

        Pb(byte[] b, int i, int fim) { this.b = b; this.i = i; this.fim = fim; }

        long var() {
            long v = 0;
            for (int s = 0; ; s += 7) { byte c = b[i++]; v |= (long) (c & 127) << s; if (c >= 0) return v; }
        }

        long sinal() { long v = var(); return (v >>> 1) ^ -(v & 1); }

        /** Próximo campo; devolve o tipo, ou -1 no fim. */
        int proximo() {
            if (i >= fim) return -1;
            long k = var();
            campo = (int) (k >>> 3);
            return (int) (k & 7);
        }

        Pb dentro() { int n = (int) var(); var p = new Pb(b, i, i + n); i += n; return p; }

        void pula(int tipo) { switch (tipo) { case 0 -> var(); case 1 -> i += 8; case 2 -> { int n = (int) var(); i += n; } default -> i += 4; } }
    }

    private record Via(long id, long no, Map<String, String> tags) {}

    private static List<double[][]> contorno;
    private static double o0 = 180, o1 = -180, a0 = 90, a1 = -90;
    private static PrintWriter ruas, lugares, numeros;
    private static final Map<Long, List<Via>> esperam = new HashMap<>();   // nó do meio → vias

    public static void main(String[] a) throws Exception {
        contorno = new ArrayList<>();
        for (JsonNode f : new ObjectMapper().readTree(Path.of(a[1]).toFile()).path("features")) {
            JsonNode g = f.path("geometry"), c = g.path("coordinates");
            if (g.path("type").asText().equals("Polygon")) anel(c);
            else for (JsonNode p : c) anel(p);
        }
        Path pasta = Files.createDirectories(Path.of(a[2]));
        ruas = new PrintWriter(pasta.resolve("ruas.txt").toFile(), StandardCharsets.UTF_8);
        lugares = new PrintWriter(pasta.resolve("lugares.txt").toFile(), StandardCharsets.UTF_8);
        numeros = new PrintWriter(pasta.resolve("numeros.txt").toFile(), StandardCharsets.UTF_8);
        percorre(Path.of(a[0]), true);    // vias: guarda o nó do meio
        percorre(Path.of(a[0]), false);   // nós: coordenadas
        ruas.close();
        lugares.close();
        numeros.close();
    }

    private static void anel(JsonNode poligono) {
        for (JsonNode r : poligono) {
            double[][] p = new double[r.size()][];
            for (int i = 0; i < p.length; i++) {
                double x = r.get(i).get(0).asDouble(), y = r.get(i).get(1).asDouble();
                p[i] = new double[]{x, y};
                o0 = Math.min(o0, x); o1 = Math.max(o1, x); a0 = Math.min(a0, y); a1 = Math.max(a1, y);
            }
            contorno.add(p);
        }
    }

    /** Dentro de Goiás? O buraco do Distrito Federal é um anel interno: par ou ímpar resolve. */
    private static boolean goias(double lat, double lng) {
        if (lng < o0 || lng > o1 || lat < a0 || lat > a1) return false;
        boolean d = false;
        for (double[][] p : contorno) for (int i = 0, j = p.length - 1; i < p.length; j = i++)
            if (p[i][1] > lat != p[j][1] > lat && lng < (p[j][0] - p[i][0]) * (lat - p[i][1]) / (p[j][1] - p[i][1]) + p[i][0]) d = !d;
        return d;
    }

    private static void percorre(Path arq, boolean vias) throws IOException, DataFormatException {
        try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(arq), 1 << 20))) {
            while (true) {
                int n;
                try { n = in.readInt(); } catch (EOFException e) { return; }
                byte[] cab = in.readNBytes(n);
                var h = new Pb(cab, 0, n);
                String tipo = "";
                int tam = 0;
                for (int t; (t = h.proximo()) >= 0; ) {
                    if (h.campo == 1) { var s = h.dentro(); tipo = new String(cab, s.i, s.fim - s.i, StandardCharsets.UTF_8); }
                    else if (h.campo == 3) tam = (int) h.var();
                    else h.pula(t);
                }
                byte[] blob = in.readNBytes(tam);
                if (blob.length < tam) throw new EOFException("Arquivo incompleto");
                if (!tipo.equals("OSMData")) continue;
                var p = new Pb(blob, 0, tam);
                byte[] dados = null;
                int bruto = 0;
                Pb z = null;
                for (int t; (t = p.proximo()) >= 0; ) {
                    if (p.campo == 1) { var s = p.dentro(); dados = java.util.Arrays.copyOfRange(blob, s.i, s.fim); }
                    else if (p.campo == 2) bruto = (int) p.var();
                    else if (p.campo == 3) z = p.dentro();
                    else p.pula(t);
                }
                if (dados == null) {
                    if (z == null) throw new IOException("Compressão não suportada");
                    dados = new byte[bruto];
                    var inf = new Inflater();
                    inf.setInput(blob, z.i, z.fim - z.i);
                    int k = 0;
                    while (k < bruto) { int r = inf.inflate(dados, k, bruto - k); if (r == 0) throw new IOException("Bloco danificado"); k += r; }
                    inf.end();
                }
                bloco(dados, vias);
            }
        }
    }

    private static void bloco(byte[] d, boolean vias) {
        var textos = new ArrayList<String>();
        var grupos = new ArrayList<Pb>();
        long gran = 100, dLat = 0, dLng = 0;
        var p = new Pb(d, 0, d.length);
        for (int t; (t = p.proximo()) >= 0; ) switch (p.campo) {
            case 1 -> { var s = p.dentro(); while (s.proximo() >= 0) { var x = s.dentro(); textos.add(new String(d, x.i, x.fim - x.i, StandardCharsets.UTF_8)); } }
            case 2 -> grupos.add(p.dentro());
            case 17 -> gran = p.var();
            case 19 -> dLat = p.var();
            case 20 -> dLng = p.var();
            default -> p.pula(t);
        }
        for (Pb g : grupos) for (int t; (t = g.proximo()) >= 0; ) {
            if (g.campo == 3 && vias) via(g.dentro(), textos);
            else if (g.campo == 2 && !vias) densos(g.dentro(), textos, gran, dLat, dLng);
            else g.pula(t);
        }
    }

    private static void via(Pb w, List<String> textos) {
        long id = 0;
        Pb ks = null, vs = null, refs = null;
        for (int t; (t = w.proximo()) >= 0; ) switch (w.campo) {
            case 1 -> id = w.var();
            case 2 -> ks = w.dentro();
            case 3 -> vs = w.dentro();
            case 8 -> refs = w.dentro();
            default -> w.pula(t);
        }
        if (ks == null || vs == null || refs == null) return;
        var tags = new HashMap<String, String>();
        while (ks.i < ks.fim) tags.put(textos.get((int) ks.var()), textos.get((int) vs.var()));
        if (!serve(tags)) return;
        var nos = new ArrayList<Long>();
        long n = 0;
        while (refs.i < refs.fim) nos.add(n += refs.sinal());
        if (nos.isEmpty()) return;
        long meio = nos.get(nos.size() / 2);
        esperam.computeIfAbsent(meio, k -> new ArrayList<>(1)).add(new Via(id, meio, tags));
    }

    private static boolean serve(Map<String, String> t) {
        if (t.containsKey("addr:street") && t.containsKey("addr:housenumber")) return true;
        if (!t.containsKey("name")) return false;
        if (t.containsKey("highway")) return true;
        for (String k : LUGAR) if (t.containsKey(k)) return true;
        return false;
    }

    private static void densos(Pb g, List<String> textos, long gran, long dLat, long dLng) {
        Pb ids = null, las = null, los = null, kv = null;
        for (int t; (t = g.proximo()) >= 0; ) switch (g.campo) {
            case 1 -> ids = g.dentro();
            case 8 -> las = g.dentro();
            case 9 -> los = g.dentro();
            case 10 -> kv = g.dentro();
            default -> g.pula(t);
        }
        if (ids == null || las == null || los == null) return;
        long id = 0, la = 0, lo = 0;
        while (ids.i < ids.fim) {
            id += ids.sinal();
            la += las.sinal();
            lo += los.sinal();
            Map<String, String> tags = null;
            if (kv != null) for (long k; kv.i < kv.fim && (k = kv.var()) != 0; ) {
                if (tags == null) tags = new HashMap<>();
                tags.put(textos.get((int) k), textos.get((int) kv.var()));
            }
            boolean meu = tags != null && serve(tags);
            var vs = esperam.get(id);
            if (!meu && vs == null) continue;
            double lat = 1e-9 * (dLat + gran * la), lng = 1e-9 * (dLng + gran * lo);
            if (!goias(lat, lng)) continue;
            if (meu) grava("node", id, lat, lng, tags);
            if (vs != null) for (Via v : vs) grava("way", v.id, lat, lng, v.tags);
        }
    }

    private static void grava(String tipo, long id, double lat, double lng, Map<String, String> t) {
        String onde = String.format(Locale.ROOT, "%.6f|%.6f", lat, lng);
        if (t.containsKey("addr:street") && t.containsKey("addr:housenumber"))
            numeros.println(onde + "|" + campo(t, "addr:street") + "|" + campo(t, "addr:housenumber") + "|" + campo(t, "addr:suburb") + "|" + campo(t, "addr:city") + "|" + campo(t, "addr:postcode"));
        if (!t.containsKey("name")) return;
        String outro = campo(t, "alt_name").isEmpty() ? campo(t, "short_name") : campo(t, "alt_name");
        String inicio = tipo + "|" + id + "|" + onde + "|" + campo(t, "name") + "|" + outro;
        if (t.containsKey("highway")) { ruas.println(inicio + "|" + campo(t, "highway")); return; }
        var sb = new StringBuilder(inicio);
        boolean algum = false;
        for (String k : LUGAR) { sb.append('|').append(campo(t, k)); algum |= t.containsKey(k); }
        if (algum) lugares.println(sb);
    }

    private static String campo(Map<String, String> t, String k) { return t.getOrDefault(k, "").replace('|', ' ').replace('\n', ' ').replace('\r', ' ').trim(); }
}
