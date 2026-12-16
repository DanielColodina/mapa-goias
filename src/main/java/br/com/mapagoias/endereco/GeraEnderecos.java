package br.com.mapagoias.endereco;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.ZipInputStream;

/**
 * Gera a base de endereços de Goiás (dados/goias.bin) a partir do arquivo público do IBGE
 * (Cadastro Nacional de Endereços, Censo 2022: 52_GO.zip). Só precisa rodar de novo quando o IBGE publicar outra versão.
 * Não guarda nomes de pessoas nem de estabelecimentos: só rua, número, quadra, lote, bairro, cidade, CEP e coordenada.
 *
 * Uso: java -cp "target/classes;(jars do jackson)" br.com.mapagoias.endereco.GeraEnderecos 52_GO.zip dados/goias.bin
 */
public final class GeraEnderecos {

    static final String MUNICIPIOS = "https://servicodados.ibge.gov.br/api/v1/localidades/estados/52/municipios";
    private static final int BLOCO = 24_000;

    private static final class Rua {
        String mun, loc, nome;
        final ByteArrayOutputStream pontos = new ByteArrayOutputStream(24);
        final Map<String, Integer> ceps = new HashMap<>(2);
        int bloco, inicio, n;
        int lat, lng, la0, la1, lo0, lo1;
    }

    record Ponto(int num, String qd, String lt, int lat, int lng) {}

    public static void main(String[] a) throws Exception {
        Map<String, String> mun = new HashMap<>();
        try (var in = URI.create(MUNICIPIOS).toURL().openStream()) {
            for (JsonNode n : new ObjectMapper().readTree(in)) mun.put(n.path("id").asText(), n.path("nome").asText());
        }
        Path saida = Path.of(a[1]);
        if (saida.getParent() != null) Files.createDirectories(saida.getParent());
        try (var zip = new ZipInputStream(Files.newInputStream(Path.of(a[0])))) {
            zip.getNextEntry();
            gerar(new BufferedReader(new InputStreamReader(zip, StandardCharsets.UTF_8), 1 << 16), mun, saida);
        }
        System.out.println(Files.size(saida) / 1024 + " KB em " + saida);
    }

    static void gerar(BufferedReader csv, Map<String, String> municipios, Path saida) throws IOException {
        String[] cab = csv.readLine().split(";", -1);
        Map<String, Integer> c = new HashMap<>();
        for (int i = 0; i < cab.length; i++) c.put(cab[i], i);
        int cMun = c.get("COD_MUNICIPIO"), cLoc = c.get("DSC_LOCALIDADE"), cTipo = c.get("NOM_TIPO_SEGLOGR"), cTit = c.get("NOM_TITULO_SEGLOGR"),
                cNom = c.get("NOM_SEGLOGR"), cNum = c.get("NUM_ENDERECO"), cCep = c.get("CEP"), cE1 = c.get("NOM_COMP_ELEM1"),
                cLat = c.get("LATITUDE"), cLng = c.get("LONGITUDE"), cNv = c.get("NV_GEO_COORD");

        Map<String, Rua> ruas = new HashMap<>(400_000);
        long linhas = 0;
        for (String l; (l = csv.readLine()) != null; ) {
            String[] v = l.split(";", -1);
            if (v.length < cab.length || v[cLat].isEmpty()) continue;
            linhas++;
            int lat = (int) Math.round(Double.parseDouble(v[cLat]) * 1e5), lng = (int) Math.round(Double.parseDouble(v[cLng]) * 1e5);
            // coordenada só do setor/localidade (níveis 4 a 6) não diz onde fica a casa
            boolean boa = v[cNv].compareTo("3") <= 0;
            String qd = "", lt = "", lugar = null;
            for (int i = 0; i < 5; i++) {
                String nome = v[cE1 + 2 * i], val = v[cE1 + 2 * i + 1].trim();
                if (val.isEmpty()) continue;
                switch (nome) {
                    case "QUADRA" -> qd = TextoEndereco.codigo(val);
                    case "LOTE" -> lt = TextoEndereco.codigo(val);
                    case "FAZENDA", "EDIFICIO", "CONDOMINIO" -> { if (val.matches("[A-Z ]{4,40}")) lugar = nome + " " + val; }
                    default -> { }
                }
            }
            if (qd.length() > 12) qd = "";
            if (lt.length() > 12) lt = "";
            int num = v[cNum].matches("\\d{1,6}") ? Integer.parseInt(v[cNum]) : 0;
            String nome = (v[cTipo] + " " + v[cTit] + " " + v[cNom]).trim().replaceAll("\\s+", " ");
            String m = municipios.getOrDefault(v[cMun], v[cMun]);
            junta(ruas, m, v[cLoc].trim(), nome, v[cCep], boa ? num : 0, boa ? qd : "", boa ? lt : "", lat, lng);
            if (lugar != null && boa) junta(ruas, m, v[cLoc].trim(), lugar, v[cCep], 0, "", "", lat, lng);
        }

        List<Rua> ordem = new ArrayList<>(ruas.values());
        ordem.sort(Comparator.comparing((Rua r) -> r.mun).thenComparing(r -> r.loc).thenComparing(r -> r.nome));

        // blocos de endereços, comprimidos, gravados primeiro num arquivo à parte
        Path tmp = Files.createTempFile("enderecos", ".bin");
        List<int[]> blocos = new ArrayList<>();
        long pontos = 0;
        try (OutputStream fs = Files.newOutputStream(tmp)) {
            var buf = new ByteArrayOutputStream();
            for (Rua r : ordem) {
                var ps = resume(r);
                r.bloco = blocos.size();
                r.inicio = buf.size();
                r.n = ps.size();
                pontos += r.n;
                escreve(new DataOutputStream(buf), r, ps);
                if (buf.size() >= BLOCO) fecha(buf, fs, blocos);
            }
            if (buf.size() > 0) fecha(buf, fs, blocos);
        }

        var dic = new TreeMap<String, Integer>();
        Map<String, Integer> idMun = new LinkedHashMap<>(), idLoc = new LinkedHashMap<>();
        for (Rua r : ordem) {
            idMun.putIfAbsent(r.mun, idMun.size());
            idLoc.putIfAbsent(r.mun + "\t" + r.loc, idLoc.size());
            for (String t : List.of(r.mun, r.loc, r.nome)) for (String w : TextoEndereco.palavras(t)) dic.put(w, 0);
        }
        int k = 0;
        for (var e : dic.entrySet()) e.setValue(k++);

        var idx = new ByteArrayOutputStream(1 << 22);
        try (var d = new DataOutputStream(new DeflaterOutputStream(idx, new Deflater(9)))) {
            d.writeInt(dic.size());
            for (String w : dic.keySet()) d.writeUTF(w);
            d.writeInt(idMun.size());
            for (String m : idMun.keySet()) { d.writeUTF(m); palavras(d, dic, m); }
            d.writeInt(idLoc.size());
            for (String x : idLoc.keySet()) {
                String[] p = x.split("\t", -1);
                d.writeShort(idMun.get(p[0]));
                d.writeUTF(p[1]);
                palavras(d, dic, p[1]);
            }
            d.writeInt(ordem.size());
            for (Rua r : ordem) {
                d.writeInt(idLoc.get(r.mun + "\t" + r.loc));
                d.writeUTF(r.nome);
                palavras(d, dic, r.nome);
                d.writeInt(r.ceps.entrySet().stream().max(Map.Entry.comparingByValue()).map(e -> e.getKey().matches("\\d{8}") ? Integer.parseInt(e.getKey()) : 0).orElse(0));
                for (int x : new int[]{r.lat, r.lng, r.lat - r.la0, r.la1 - r.lat, r.lng - r.lo0, r.lo1 - r.lng}) d.writeInt(x);
                d.writeInt(r.bloco);
                d.writeInt(r.inicio);
                d.writeInt(r.n);
            }
            d.writeInt(blocos.size());
            for (int[] b : blocos) { d.writeInt(b[0]); d.writeInt(b[1]); }
        }
        try (var out = new DataOutputStream(Files.newOutputStream(saida))) {
            out.writeInt(BaseEnderecos.MARCA);
            out.writeInt(idx.size());
            idx.writeTo(out);
            Files.copy(tmp, out);
        }
        Files.delete(tmp);
        System.out.println(linhas + " endereços do IBGE, " + idMun.size() + " cidades, " + idLoc.size() + " bairros, " + ordem.size() + " ruas, " + pontos + " pontos distintos");
    }

    private static void junta(Map<String, Rua> ruas, String mun, String loc, String nome, String cep, int num, String qd, String lt, int lat, int lng) throws IOException {
        Rua r = ruas.computeIfAbsent(mun + "\t" + loc + "\t" + nome, k -> { var x = new Rua(); x.mun = mun; x.loc = loc; x.nome = nome; return x; });
        r.ceps.merge(cep, 1, Integer::sum);
        var d = new DataOutputStream(r.pontos);
        d.writeInt(num);
        d.writeUTF(qd);
        d.writeUTF(lt);
        d.writeInt(lat);
        d.writeInt(lng);
    }

    /** Um ponto por número/quadra/lote: o do meio entre os registros repetidos (vários apartamentos, por exemplo). */
    private static List<Ponto> resume(Rua r) throws IOException {
        record Chave(String qd, String lt, int num) {}
        var mapa = new HashMap<Chave, List<int[]>>();
        var todos = new ArrayList<int[]>();
        byte[] b = r.pontos.toByteArray();
        var in = new DataInputStream(new ByteArrayInputStream(b));
        while (in.available() > 0) {
            int num = in.readInt();
            String qd = in.readUTF(), lt = in.readUTF();
            int[] p = {in.readInt(), in.readInt()};
            todos.add(p);
            if (num > 0 || !qd.isEmpty() || !lt.isEmpty()) mapa.computeIfAbsent(new Chave(qd, lt, num), k -> new ArrayList<>()).add(p);
        }
        int[] m = representante(todos);
        r.lat = m[0];
        r.lng = m[1];
        int[] la = todos.stream().mapToInt(p -> p[0]).sorted().toArray(), lo = todos.stream().mapToInt(p -> p[1]).sorted().toArray();
        r.la0 = la[0]; r.la1 = la[la.length - 1]; r.lo0 = lo[0]; r.lo1 = lo[lo.length - 1];
        var out = new ArrayList<Ponto>();
        for (var e : mapa.entrySet()) {
            int[] p = representante(e.getValue());
            out.add(new Ponto(e.getKey().num, e.getKey().qd, e.getKey().lt, p[0], p[1]));
        }
        out.sort(Comparator.comparing(Ponto::qd, GeraEnderecos::natural).thenComparing(Ponto::lt, GeraEnderecos::natural).thenComparingInt(Ponto::num));
        return out;
    }

    static int natural(String a, String b) {
        int x = a.matches("\\d{1,8}.*") ? Integer.parseInt(a.replaceAll("^(\\d{1,8}).*", "$1")) : -1, y = b.matches("\\d{1,8}.*") ? Integer.parseInt(b.replaceAll("^(\\d{1,8}).*", "$1")) : -1;
        return x != y ? Integer.compare(x, y) : a.compareTo(b);
    }

    /** O ponto real mais perto do meio: nunca cai no meio do nada. */
    private static int[] representante(List<int[]> ps) {
        int[] la = ps.stream().mapToInt(p -> p[0]).sorted().toArray(), lo = ps.stream().mapToInt(p -> p[1]).sorted().toArray();
        int a = la[la.length / 2], o = lo[lo.length / 2];
        return ps.stream().min(Comparator.comparingLong(p -> (long) (p[0] - a) * (p[0] - a) + (long) (p[1] - o) * (p[1] - o))).orElseThrow();
    }

    private static void escreve(DataOutputStream d, Rua r, List<Ponto> ps) throws IOException {
        String qd = null;
        int lat = r.lat, lng = r.lng;
        for (Ponto p : ps) {
            boolean igual = p.qd.equals(qd);
            d.writeByte((igual ? 1 : 0) | (p.num > 0 ? 2 : 0));
            if (!igual) d.writeUTF(p.qd);
            d.writeUTF(p.lt);
            if (p.num > 0) varint(d, p.num);
            varint(d, zig(p.lat - lat));
            varint(d, zig(p.lng - lng));
            qd = p.qd;
            lat = p.lat;
            lng = p.lng;
        }
    }

    private static int zig(int v) { return (v << 1) ^ (v >> 31); }

    private static void varint(DataOutputStream d, int v) throws IOException {
        while ((v & ~0x7F) != 0) { d.writeByte((v & 0x7F) | 0x80); v >>>= 7; }
        d.writeByte(v);
    }

    private static void fecha(ByteArrayOutputStream buf, OutputStream fs, List<int[]> blocos) throws IOException {
        var z = new ByteArrayOutputStream();
        try (var o = new DeflaterOutputStream(z, new Deflater(9))) { buf.writeTo(o); }
        z.writeTo(fs);
        blocos.add(new int[]{z.size(), buf.size()});
        buf.reset();
    }

    private static void palavras(DataOutputStream d, Map<String, Integer> dic, String t) throws IOException {
        int[] ids = TextoEndereco.palavras(t).stream().mapToInt(dic::get).toArray();
        int n = Math.min(ids.length, 20);
        d.writeByte(n);
        for (int i : Arrays.copyOf(ids, n)) d.writeInt(i);
    }
}
