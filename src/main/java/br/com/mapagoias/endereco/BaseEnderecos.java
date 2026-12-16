package br.com.mapagoias.endereco;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

/**
 * Endereços de Goiás com coordenada (IBGE, Censo 2022), num arquivo só. Na memória fica apenas a lista de ruas (alguns MB);
 * os números, quadras e lotes são lidos do disco, aos pedaços, só da rua procurada. Não usa a internet.
 */
public final class BaseEnderecos implements Closeable {

    static final int MARCA = 0x43524731;   // "CRG1"

    /** exato = o próprio endereço; perto = número vizinho; quadra = só a quadra; rua = meio da rua; bairro e cidade = só a região; lugar = shopping, hospital, igreja… */
    public enum Precisao { exato, perto, quadra, rua, bairro, cidade, lugar }

    /** nota: ordem da lista; certeza: 1 = tudo o que foi digitado combina (sem a vantagem das cidades preferidas). */
    public record Achado(String nome, double lat, double lng, Precisao precisao, double nota, double certeza) {
        Achado(String nome, double lat, double lng, Precisao precisao, double nota) { this(nome, lat, lng, precisao, nota, nota); }
    }

    private record Ponto(int num, String qd, String lt, int lat, int lng) {}

    private static final Pattern QD = Pattern.compile("(?<![A-Z0-9])(?:(?:QUADRA|QDA|QD|Q)[ .:\\-]*(?:N[ .º°]*)?((?:[A-Z]{1,2}[ \\-]?)?\\d[A-Z0-9]*(?:-[A-Z0-9]{1,3}| (?![LNESO][ .\\d]|[AE] \\d)[A-Z](?![A-Z]))?)"
            + "|(?:QUADRA|QDA|QD)[ .:\\-]+([A-Z]{1,2})(?![A-Z0-9]))");
    private static final Pattern LT = Pattern.compile("(?<![A-Z0-9])(?:(?:LOTES|LOTE|LTS|LT|L)[ .:\\-]*(?:N[ .º°]*)?(\\d[A-Z0-9]*(?:[/\\-][A-Z0-9]{1,4}| (?:AO?|E) \\d+[A-Z]?(?![A-Z0-9])| (?![NSEAO][ .])[A-Z](?![A-Z0-9]))*)"
            + "|(?:LOTES|LOTE|LTS|LT)[ .:\\-]+([A-Z]{1,2})(?![A-Z0-9]))");
    private static final Pattern JUNTOS = Pattern.compile("^(\\d+)[A-Z]?(?:AO|A|E|/|-)(\\d+)[A-Z]?$");
    private static final Pattern COLADO = Pattern.compile("(QD|QUADRA|Q)[ .]*(\\d+[A-Z]?)[ .,\\-]*(LT|LOTE|L)[ .]*(\\d)");
    private static final Pattern CEP = Pattern.compile("(?<!\\d)(7[2-6]\\d{3})-?(\\d{3})(?!\\d)");
    private static final Pattern NUM = Pattern.compile("(?:,\\s*|(?<![A-Z])N[ .]*[º°O]?[ .]*)(?:N[ .]*[º°O]?[ .]*)?(\\d{1,5})(?![\\d]|\\s*(?:DE|A)\\s|-?[A-Z]?\\d)(?=\\s*(?:[A-Z](?![A-Z]))?\\s*(?:,|-|$|\\s))");
    private static final Pattern COMPLEMENTO = Pattern.compile("(?<![A-Z])(?:APTO|APT|APARTAMENTO|CASA|SALA|LOJA|BLOCO|BL|TORRE|ANDAR|FUNDOS|SOBRADO)(?![A-Z])[ .:]*(?:\\d+[A-Z]?|[A-Z](?![A-Z]))?");

    /* O que as pessoas escrevem em volta do endereço e não é o endereço */
    private static final Pattern SALA = Pattern.compile("(?<![A-Z])(?:SALAS?|SLS?|LOJAS?|LJS?|PISO|BOX|UNIDADE|SUBLOJA|ESCRITORIO)[ .:]*\\d+[A-Z]?(?:\\s*(?:/|E|A|-)\\s*\\d+[A-Z]?)*(?![A-Z0-9])|(?<!\\d)\\d{1,2}\\s*[º°O]?\\s*ANDAR(?![A-Z])");
    private static final String VIA = "(?:RUA|R|AVENIDA|AV|ALAMEDA|AL|TRAVESSA|TV|PRACA|PC|RODOVIA|ROD|VIELA)";
    private static final Pattern ESQUINA_ANTES = Pattern.compile("^\\s*(?:NA )?ESQ(?:UINA)?[ .]*(?:COM|C/|C)?\\s*(?:AS? )?[\\s,\\-]*");
    private static final Pattern ESQUINA = Pattern.compile("[\\s,\\-]+(?:NA )?ESQ(?:UINA)?(?![A-Z])[^,]*|\\s+(?:COM|C/) *(?:AS? )?(?=" + VIA + "[. ])[^,]*?(?=,|$|\\s(?:QUADRA|QD|Q|NUMERO|N)[ .º°]*\\d)");
    private static final Pattern PERTO_DE = Pattern.compile("(?<![A-Z])(?:PROXIMO|PROX|AO LADO|EM FRENTE|EM CIMA|ATRAS|DENTRO D[OA]|PERTO D[OAE])(?![A-Z])[^,]*?(?=,|$| - )");
    private static final Pattern COMECO_VIA = Pattern.compile("(?<![A-Z0-9])" + VIA + "(?=[. ])");

    /** Tira esquina, sala, andar, "próximo a…", faixa de números e parênteses; o texto já vem sem acento. */
    static String limpa(String t) {
        String x = t.replace('⁰', 'º').replaceAll("\\([^)]*\\)?", " , ").replaceAll("(?<=[, º°])(\\d{1,2})\\.(\\d{3})(?![\\d])", "$1$2");
        x = x.replaceAll("^\\s*(\\d{1,5})[ ,]+(" + VIA + "[. ][^,]*)", "$2, $1 ");   // "2199 Avenida T-3"
        x = ESQUINA_ANTES.matcher(x).replaceFirst("");
        x = ESQUINA.matcher(x).replaceAll(" , ");
        x = PERTO_DE.matcher(x).replaceAll(" , ");
        x = SALA.matcher(x).replaceAll(" , ");
        x = x.replaceAll("(,\\s*(?:N[ .º°]*)?\\d{1,5})\\s*-\\s*\\d{1,5}(?![\\dA-Z])", "$1 ").replaceAll("(?<![A-Z])GO[ ,]+7\\d{4}(?!\\d|-)", " GO ");
        return TextoEndereco.palavras(x).isEmpty() ? t : x;
    }

    private static final Set<String> VIAS = Set.of("RUA", "AVENIDA", "ALAMEDA", "TRAVESSA", "RODOVIA", "ESTRADA", "VIELA", "VIA", "BECO", "ACESSO", "MARGINAL", "ANEL", "R.", "AV.", "AV");

    /** Vantagem das cidades preferidas quando a cidade não foi digitada. */
    private static final double PREFERE = .18;
    /** Vantagem do que está perto de onde o mapa está aberto: desempata as muitas "Rua 10", sem passar por cima do que foi escrito. */
    private static final double PERTO = .1, ALCANCE = 8000;

    private final FileChannel arq;
    private final long inicioBlocos;
    private final String[] dic, sons;
    private final Map<String, Integer> idDic = new HashMap<>();
    private final boolean[] tipo;
    private final String[] mun, loc;
    private final int[][] pMun, pLoc;
    private final boolean[] preferida;       // cidades que ganham o desempate
    private final int[] locMun, locIni;      // ruas do bairro: locIni[l] .. locIni[l+1]
    private final int[] rLoc, rCep, rLat, rLng, rSul, rNorte, rOeste, rLeste, rBloco, rInicio, rN, rPal, rNome;
    private final int[] pal;                 // palavras de todas as ruas, em sequência
    private final byte[] nomes;
    private final boolean[] lugar;           // nome de lugar conhecido, não de rua
    private final long[] bPos;
    private final int[] bTam;

    private final Map<Integer, byte[]> cache = new LinkedHashMap<>(32, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Integer, byte[]> e) { return size() > 64; }
    };

    public BaseEnderecos(Path arquivo) throws IOException { this(arquivo, Set.of()); }

    public BaseEnderecos(Path arquivo, Set<String> cidades) throws IOException {
        arq = FileChannel.open(arquivo);
        var cab = new DataInputStream(Channels.newInputStream(arq));
        if (cab.readInt() != MARCA) throw new IOException("Arquivo de endereços inválido: " + arquivo);
        int tam = cab.readInt();
        inicioBlocos = 8L + tam;
        try (var d = new DataInputStream(new BufferedInputStream(new InflaterInputStream(new ByteArrayInputStream(cab.readNBytes(tam))), 1 << 16))) {
            dic = new String[d.readInt()];
            sons = new String[dic.length];
            tipo = new boolean[dic.length];
            for (int i = 0; i < dic.length; i++) {
                dic[i] = d.readUTF();
                sons[i] = TextoEndereco.som(dic[i]);
                tipo[i] = TextoEndereco.TIPOS.contains(dic[i]);
                idDic.put(dic[i], i);
            }
            mun = new String[d.readInt()];
            pMun = new int[mun.length][];
            preferida = new boolean[mun.length];
            for (int i = 0; i < mun.length; i++) { mun[i] = d.readUTF(); pMun[i] = ids(d); preferida[i] = cidades.contains(mun[i]); }
            loc = new String[d.readInt()];
            pLoc = new int[loc.length][];
            locMun = new int[loc.length];
            for (int i = 0; i < loc.length; i++) { locMun[i] = d.readShort(); loc[i] = d.readUTF(); pLoc[i] = ids(d); }
            int n = d.readInt();
            rLoc = new int[n]; rCep = new int[n]; rLat = new int[n]; rLng = new int[n]; rSul = new int[n]; rNorte = new int[n]; rOeste = new int[n];
            rLeste = new int[n]; rBloco = new int[n]; rInicio = new int[n]; rN = new int[n]; rPal = new int[n + 1]; rNome = new int[n + 1];
            int[] ps = new int[n * 4];
            int np = 0;
            var txt = new ByteArrayOutputStream(n * 20);
            locIni = new int[loc.length + 1];
            Arrays.fill(locIni, -1);
            for (int i = 0; i < n; i++) {
                rLoc[i] = d.readInt();
                if (locIni[rLoc[i]] < 0) locIni[rLoc[i]] = i;
                rNome[i] = txt.size();
                txt.writeBytes(d.readUTF().getBytes(StandardCharsets.UTF_8));
                int[] w = ids(d);
                if (np + w.length > ps.length) ps = Arrays.copyOf(ps, ps.length * 2);
                rPal[i] = np;
                for (int x : w) ps[np++] = x;
                rCep[i] = d.readInt();
                rLat[i] = d.readInt();
                rLng[i] = d.readInt();
                rSul[i] = rLat[i] - d.readInt();
                rNorte[i] = rLat[i] + d.readInt();
                rOeste[i] = rLng[i] - d.readInt();
                rLeste[i] = rLng[i] + d.readInt();
                rBloco[i] = d.readInt();
                rInicio[i] = d.readInt();
                rN[i] = d.readInt();
            }
            locIni[loc.length] = n;
            rPal[n] = np;
            rNome[n] = txt.size();
            pal = Arrays.copyOf(ps, np);
            nomes = txt.toByteArray();
            lugar = new boolean[n];
            // a base do IBGE é toda em maiúsculas e só tem endereços
            String amostra = new String(nomes, StandardCharsets.UTF_8);
            if (!amostra.equals(amostra.toUpperCase())) for (int i = 0; i < n; i++) lugar[i] = ehLugar(i);
            int nb = d.readInt();
            bPos = new long[nb + 1];
            bTam = new int[nb];
            bPos[0] = inicioBlocos;
            for (int i = 0; i < nb; i++) { bPos[i + 1] = bPos[i] + d.readInt(); bTam[i] = d.readInt(); }
        }
    }

    private static int[] ids(DataInputStream d) throws IOException {
        int[] v = new int[d.readUnsignedByte()];
        for (int i = 0; i < v.length; i++) v[i] = d.readInt();
        return v;
    }

    public int ruas() { return rLoc.length; }

    @Override public void close() throws IOException { arq.close(); }

    /* ---------- leitura dos endereços de uma rua ---------- */

    private byte[] bloco(int b) {
        synchronized (cache) {
            byte[] c = cache.get(b);
            if (c != null) return c;
        }
        try {
            var z = ByteBuffer.allocate((int) (bPos[b + 1] - bPos[b]));
            while (z.hasRemaining()) if (arq.read(z, bPos[b] + z.position()) < 0) throw new IOException("Arquivo de endereços incompleto");
            byte[] out = new byte[bTam[b]];
            var inf = new Inflater();
            try {
                inf.setInput(z.array());
                int n = 0;
                while (n < out.length) {
                    int k = inf.inflate(out, n, out.length - n);
                    if (k == 0) throw new IOException("Arquivo de endereços danificado");
                    n += k;
                }
            } finally { inf.end(); }
            synchronized (cache) { cache.put(b, out); }
            return out;
        } catch (DataFormatException e) {
            throw new UncheckedIOException(new IOException(e));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private List<Ponto> pontos(int rua) {
        var out = new ArrayList<Ponto>(rN[rua]);
        if (rN[rua] == 0) return out;
        byte[] b = bloco(rBloco[rua]);
        try (var d = new DataInputStream(new ByteArrayInputStream(b, rInicio[rua], b.length - rInicio[rua]))) {
            String qd = "";
            int lat = rLat[rua], lng = rLng[rua];
            for (int i = 0; i < rN[rua]; i++) {
                int f = d.readByte();
                if ((f & 1) == 0) qd = d.readUTF();
                String lt = d.readUTF();
                int num = (f & 2) != 0 ? varint(d) : 0;
                lat += zag(varint(d));
                lng += zag(varint(d));
                out.add(new Ponto(num, qd, lt, lat, lng));
            }
        } catch (IOException e) { throw new UncheckedIOException(e); }
        return out;
    }

    private static int varint(DataInputStream d) throws IOException {
        int v = 0, s = 0, b;
        do { b = d.readByte(); v |= (b & 0x7F) << s; s += 7; } while ((b & 0x80) != 0);
        return v;
    }

    private static int zag(int v) { return (v >>> 1) ^ -(v & 1); }

    private String nomeRua(int r) { return TextoEndereco.bonito(new String(nomes, rNome[r], rNome[r + 1] - rNome[r], StandardCharsets.UTF_8)); }

    private String nomeLoc(int l) { return (loc[l].isEmpty() ? "" : TextoEndereco.bonito(loc[l]) + ", ") + mun[locMun[l]] + "/GO"; }

    private static String complemento(Ponto p) {
        var sb = new StringBuilder();
        if (p.num > 0) sb.append(", ").append(p.num);
        if (!p.qd.isEmpty()) sb.append(", Qd. ").append(p.qd);
        if (!p.lt.isEmpty()) sb.append(p.qd.isEmpty() ? ", " : " ").append("Lt. ").append(p.lt);
        return sb.toString();
    }

    /* ---------- busca: texto → pontos ---------- */

    /** O que foi digitado, já separado. */
    private static final class Pedido {
        String qd, lt;
        int num, cep, cidade = -1;   // cidade escrita no fim do endereço
        List<String> pal;
        float[] peso;
        Map<Integer, float[]> casa = new HashMap<>();   // palavra da base → quanto combina com cada palavra digitada
        boolean[] numero;
        double[] onde;      // lat, lng do mapa aberto; null = mapa afastado
        boolean[] prefere;  // cidades que ganham o desempate nesta busca

        double perto(int lat, int lng) {
            if (onde == null) return 0;
            double m = Math.hypot((lat / 1e5 - onde[0]) * 111_320, (lng / 1e5 - onde[1]) * 106_500);
            return PERTO * Math.max(0, 1 - m / ALCANCE);
        }
    }

    private Pedido ler(String texto, boolean separaQuadra) {
        var p = new Pedido();
        String t = " " + limpa(TextoEndereco.semAcento(texto).replace('\n', ' ').trim()) + " ";
        Matcher m = CEP.matcher(t);
        if (m.find()) { p.cep = Integer.parseInt(m.group(1) + m.group(2)); t = m.replaceFirst(" "); }
        if (separaQuadra) {
            t = COLADO.matcher(t).replaceAll("$1 $2 $3 $4");
            m = QD.matcher(t);
            if (m.find()) { p.qd = TextoEndereco.codigo(m.group(1) != null ? m.group(1) : m.group(2)); t = m.replaceFirst(" , "); }
            m = LT.matcher(t);
            if (m.find()) { p.lt = TextoEndereco.codigo(m.group(1) != null ? m.group(1) : m.group(2)); t = m.replaceFirst(" , "); }
        }
        t = COMPLEMENTO.matcher(t).replaceAll(" , ").replaceAll("(?<![A-Z])S ?/? ?N(?:[º°])?(?![A-Z])", " ");
        m = NUM.matcher(t);
        // "Rua 10" não é número de casa: só depois do nome da rua
        while (m.find()) if (!TextoEndereco.palavras(t.substring(0, m.start())).isEmpty()) {
            p.num = Integer.parseInt(m.group(1));
            t = t.substring(0, m.start()) + " , " + t.substring(m.end());
            break;
        }
        // "…, Goiânia - GO, Brasil": só o país sai; "Avenida Brasil" e "Banco do Brasil" ficam
        t = t.replaceAll("(?<=[,/\\-] {0,3}|(?<![A-Z])GO |(?<![A-Z])GOIAS |GOIANIA )BRASIL\\s*$", " ")
                .replaceAll("(?<![A-Z])GO(?![A-Z]|[ -]*\\d)", " ").replaceAll("(?<![A-Z])ESTADO DE GOIAS\\s*$", " ")
                .replaceAll("[,/\\-]\\s*GOIAS[\\s,.\\-]*$", " ");
        var sb = new StringBuilder();
        for (String w : t.split(" ")) sb.append(idDic.containsKey(w) ? w : TextoEndereco.numeroErrado(w)).append(' ');
        p.pal = TextoEndereco.palavras(sb.toString());
        // "Setor Central", "St. Centro" e "Centro" são o mesmo bairro ("Centro Oeste" é outro)
        for (int i = 0; i + 1 < p.pal.size(); i++) {
            String b = p.pal.get(i + 1);
            if ((p.pal.get(i).equals("SETOR") || p.pal.get(i).equals("BAIRRO")) && (b.equals("CENTRAL") || b.equals("CENTRO"))
                    && (i + 2 == p.pal.size() || !p.pal.get(i + 2).matches("OESTE|SUL|NORTE|PARK"))) { p.pal.set(i, "CENTRO"); p.pal.remove(i + 1); }
        }
        if (p.pal.size() > 14) p.pal = p.pal.subList(0, 14);
        // "Centro Goiânia Goiás": no fim, depois da cidade, Goiás é o estado
        int ult = p.pal.size() - 1;
        if (ult > 1 && p.pal.get(ult).equals("GOIAS") && cidadeNoFim(p.pal.subList(0, ult)) >= 0) p.pal.remove(ult);
        int n = p.pal.size();
        p.cidade = cidadeNoFim(p.pal);
        // "Jardim Goiás", "Avenida Trindade": faz parte do nome do bairro ou da rua
        if (p.cidade >= 0 && ANTES_DE_NOME.contains(p.pal.get(n - pMun[p.cidade].length - 1))) p.cidade = -1;
        p.peso = new float[n];
        p.numero = new boolean[n];
        for (int i = 0; i < n; i++) {
            String w = p.pal.get(i);
            p.numero[i] = Character.isDigit(w.charAt(0));
            p.peso[i] = TextoEndereco.TIPOS.contains(w) ? .3f : w.length() == 1 && !p.numero[i] ? .6f : 1;
            Integer id = idDic.get(w);
            if (id != null) casa(p, id, i, 1);
            String igual = w.equals("CENTRAL") ? "CENTRO" : w.equals("CENTRO") ? "CENTRAL" : null;   // "Setor Central" e "Centro" são o mesmo bairro
            if (igual != null && idDic.containsKey(igual)) casa(p, idDic.get(igual), i, .99f);
            boolean fim = i == n - 1 && id == null && w.length() >= 2;   // última palavra ainda pela metade: "setor bue"
            if (p.numero[i] || w.length() < 4 && !fim) continue;
            String som = TextoEndereco.som(w);
            int lim = w.length() >= 8 ? 2 : w.length() >= 5 ? 1 : 0;
            for (int k = 0; k < dic.length; k++) {
                if (id != null && k == id) continue;
                String x = dic[k];
                if (x.length() < 3 || Character.isDigit(x.charAt(0))) continue;
                if (sons[k].equals(som)) casa(p, k, i, .95f);
                else if (x.startsWith(w)) casa(p, k, i, id == null ? .85f : .5f);
                else if (lim > 0 && x.charAt(0) == w.charAt(0)) {   // a primeira letra quase nunca vem errada (regra do Organic Maps)
                    int e = TextoEndereco.distancia(w, x, lim);
                    if (e <= lim) casa(p, k, i, (id == null ? .88f : .6f) - .08f * e);
                }
            }
        }
        return p;
    }

    private static final Set<String> ANTES_DE_NOME = Set.of("JARDIM", "SETOR", "BAIRRO", "VILA", "PARQUE", "RESIDENCIAL", "CONDOMINIO",
            "CONJUNTO", "RUA", "AVENIDA", "ALAMEDA", "TRAVESSA", "PRACA", "RODOVIA", "VIELA", "FAZENDA", "CHACARA");

    /** Cidade escrita no fim, com alguma coisa antes; a de nome mais comprido ganha. -1 = nenhuma. */
    private int cidadeNoFim(List<String> pal) {
        int n = pal.size(), achou = -1;
        for (int i = 0; i < mun.length; i++) {
            int k = pMun[i].length;
            if (k >= n || achou >= 0 && k <= pMun[achou].length) continue;
            boolean fim = true;
            for (int j = 0; j < k && fim; j++) fim = dic[pMun[i][j]].equals(pal.get(n - k + j));
            if (fim) achou = i;
        }
        return achou;
    }

    private static void casa(Pedido p, int id, int i, float v) {
        float[] f = p.casa.computeIfAbsent(id, k -> new float[p.pal.size()]);
        f[i] = Math.max(f[i], v);
    }

    /** fora: é de outra cidade que não a digitada. */
    private record Cand(int rua, int loc, double nota, int num, double extra, boolean fora) {}

    private float[][] combina(Pedido p, int[][] palavras) {
        float[][] out = new float[palavras.length][];
        for (int i = 0; i < palavras.length; i++) for (int w : palavras[i]) {
            float[] f = p.casa.get(w);
            if (f == null) continue;
            if (out[i] == null) out[i] = new float[p.pal.size()];
            for (int q = 0; q < f.length; q++) out[i][q] = Math.max(out[i][q], f[q]);
        }
        return out;
    }

    public List<Achado> buscar(String texto, int max) { return buscar(texto, max, null); }

    /** Quem procura com o mapa aberto em outra cidade quer a rua de lá, não a da cidade preferida. */
    private Pedido ler(String texto, boolean separaQuadra, double[] onde) {
        var p = ler(texto, separaQuadra);
        p.onde = onde;
        p.prefere = preferida;
        if (onde == null) return p;
        long y = Math.round(onde[0] * 1e5), x = Math.round(onde[1] * 1e5), menor = Long.MAX_VALUE;
        int r = -1;
        for (int i = 0; i < rLoc.length; i++) {
            long d = (rLat[i] - y) * (rLat[i] - y) + (rLng[i] - x) * (rLng[i] - x);
            if (d < menor) { menor = d; r = i; }
        }
        if (r >= 0 && menor < 5000L * 5000 && !preferida[locMun[rLoc[r]]]) { p.prefere = new boolean[mun.length]; p.prefere[locMun[rLoc[r]]] = true; }
        return p;
    }

    /** onde: lat, lng do mapa aberto (null quando o mapa mostra a região toda). */
    public List<Achado> buscar(String texto, int max, double[] onde) {
        var r = buscaInteiro(texto, max, onde);
        double c = certo(r);
        if (c >= .85) return r;
        // "Galeria Marfim - R. 18, 282": o nome na frente atrapalha; procura também só da rua em diante
        String t = limpa(TextoEndereco.semAcento(texto).replace('\n', ' ').trim());
        var m = COMECO_VIA.matcher(t);
        for (int n = 0; n < 3 && m.find(); ) {
            if (m.start() < 3) continue;
            n++;
            var r2 = buscaInteiro(t.substring(m.start()), max, onde);
            if (certo(r2) > c + .05) { r = r2; c = certo(r2); }
        }
        return r;
    }

    private static double certo(List<Achado> r) { return r.isEmpty() ? 0 : r.getFirst().certeza; }

    private List<Achado> buscaInteiro(String texto, int max, double[] onde) {
        var r = buscar(ler(texto, true, onde), max);
        // "Quadra 12" também é nome de rua em algumas cidades do Entorno
        if (r.isEmpty() || r.getFirst().certeza < .75) {
            var p = ler(texto, true);
            if (p.qd != null) {
                var r2 = buscar(ler(texto, false, onde), max);
                if (!r2.isEmpty() && (r.isEmpty() || r2.getFirst().certeza > r.getFirst().certeza)) return r2;
            }
        }
        return r;
    }

    private List<Achado> buscar(Pedido p, int max) {
        int nq = p.pal.size();
        if (nq == 0 && p.cep == 0) return List.of();
        float[] zero = new float[nq];
        float[][] fm = combina(p, pMun), fl = combina(p, pLoc);
        var cands = new ArrayList<Cand>();
        float[] s = new float[nq];
        boolean[] usada = new boolean[dic.length];
        for (int id : p.casa.keySet()) usada[id] = true;

        // bairro com palavra a mais que o digitado perde do que tem o nome igual: "Centro" antes de "Setor Centro Oeste"
        double[] sobra = new double[loc.length];
        for (int l = 0; l < loc.length; l++) if (fl[l] != null) {
            int fora = 0, nomes = 0;
            for (int w : pLoc[l]) if (!tipo[w]) { nomes++; if (!usada[w]) fora++; }
            if (fora > 0 && fora < nomes) sobra[l] = .06 * fora / nomes;
        }

        double corte = .5;
        for (int r = 0; r < rLoc.length; r++) {
            boolean cepIgual = p.cep > 0 && rCep[r] == p.cep;
            int ini = rPal[r], fim = rPal[r + 1];
            boolean algum = false;
            for (int k = ini; k < fim && !algum; k++) algum = usada[pal[k]];
            if (!algum && !(cepIgual && nq == 0)) continue;
            Arrays.fill(s, 0);
            float cobre = 0, totalRua = 0;
            boolean nomeBate = false, deduzido = false;
            for (int k = ini; k < fim; k++) {
                float w = tipo[pal[k]] ? .2f : 1;
                totalRua += w;
                float[] f = usada[pal[k]] ? p.casa.get(pal[k]) : null;
                if (f == null) continue;
                float melhor = 0;
                for (int q = 0; q < nq; q++) { if (f[q] > melhor) melhor = f[q]; if (f[q] > s[q]) s[q] = f[q]; }
                cobre += w * melhor;
                if (!tipo[pal[k]]) nomeBate = true;
            }
            if (!nomeBate && nq > 0) continue;
            float[] l = fl[rLoc[r]] == null ? zero : fl[rLoc[r]], m = fm[locMun[rLoc[r]]] == null ? zero : fm[locMun[rLoc[r]]];
            float soma = 0, total = 0;
            int num = p.num, primeira = -1, inicio = -1;
            for (int q = 0; q < nq; q++) {
                float b = Math.max(s[q], .97f * Math.max(l[q], m[q]));
                if (inicio < 0 && p.peso[q] > .3f) inicio = q;
                if (primeira < 0 && s[q] > 0 && p.peso[q] > .3f) primeira = q;
                if (b == 0 && p.numero[q] && num == 0 && primeira >= 0 && p.pal.get(q).length() <= 5) { num = Integer.parseInt(p.pal.get(q)); deduzido = true; continue; }
                soma += p.peso[q] * b;
                total += p.peso[q];
            }
            double nota = (total == 0 ? 1 : soma / total) * (totalRua == 0 || nq == 0 ? 1
                    : lugar[r] ? .8 + .2 * cobre / totalRua : .55 + .45 * cobre / totalRua);   // lugar tem nome comprido: "basílica trindade" basta
            if (p.cep > 0) nota = cepIgual ? nota * .9 + .1 : nota * .97;
            if (deduzido) nota *= .93;   // "T 63": antes a Avenida T 63 que a Rua T, número 63
            if (inicio >= 0 && s[inicio] == 0) nota *= .9;   // o endereço começa pela rua: "Rua Goiás, Anápolis" não é a Rua Anápolis
            boolean fora = false;
            if (p.cidade >= 0 && locMun[rLoc[r]] != p.cidade) {
                nota *= .85;
                // "Jardim Goiás" é bairro de Goiânia, não a cidade de Goiás: aí o nome da cidade faz parte do endereço
                for (int q = nq - pMun[p.cidade].length; q < nq; q++) if (Math.max(s[q], l[q]) < .9f) fora = true;
            }
            else if (p.cidade < 0 && p.prefere[locMun[rLoc[r]]]) nota += PREFERE;   // sem cidade escrita, vale a região preferida
            nota += .003 * Math.log10(1 + rN[r]) - sobra[rLoc[r]];
            double extra = p.perto(rLat[r], rLng[r]) * (lugar[r] ? 2 : 1);   // "farmácia", "posto": interessa a mais próxima
            if (nota >= corte) cands.add(new Cand(r, rLoc[r], nota + extra, num, extra, fora));
        }
        // a cidade digitada manda: outra só aparece se nela não houver nada parecido
        double daCidade = cands.stream().filter(c -> !c.fora).mapToDouble(Cand::nota).max().orElse(0);
        if (cands.stream().allMatch(c -> !c.fora || c.nota - daCidade < .25)) cands.removeIf(c -> c.fora && daCidade > 0);
        cands.sort(Comparator.comparingDouble(Cand::nota).reversed());

        var achados = new ArrayList<Achado>();
        for (Cand c : cands.subList(0, Math.min(cands.size(), 60))) {
            var a = resolve(p, c);
            achados.add(new Achado(a.nome, a.lat, a.lng, a.precisao, a.nota, a.nota - c.extra));
        }
        bairros(p, fl, fm, zero, achados);
        achados.sort(Comparator.comparingDouble(Achado::nota).reversed());

        var vistos = new HashSet<String>();
        var out = new ArrayList<Achado>();
        for (Achado a : achados) {
            if (!out.isEmpty() && a.nota < out.getFirst().nota - (out.getFirst().nota > .95 ? .15 : .3)) break;
            if (vistos.add(a.nome)) out.add(new Achado(a.nome, a.lat, a.lng, a.precisao, a.nota, Math.min(1, a.certeza - (p.cidade < 0 && daPreferida(p, a.nome) ? PREFERE : 0))));
            if (out.size() == max) break;
        }
        return out;
    }

    private static boolean mesmo(String base, String pedido) {
        if (base.equals(pedido)) return true;
        int[] b = lotes(base), p = lotes(pedido);   // lotes juntos: "5/6", "1 a 10"
        return b != null && p != null && (b[0] != b[1] || p[0] != p[1]) && b[0] <= p[1] && p[0] <= b[1];
    }

    private static int[] lotes(String t) {
        if (t.matches("\\d{1,5}")) { int n = Integer.parseInt(t); return new int[]{n, n}; }
        Matcher m = JUNTOS.matcher(t);
        if (!m.find() || m.group(1).length() > 5 || m.group(2).length() > 5) return null;
        int a = Integer.parseInt(m.group(1)), b = Integer.parseInt(m.group(2));
        return a <= b && b - a <= 80 ? new int[]{a, b} : null;
    }

    private Achado resolve(Pedido p, Cand c) {
        int r = c.rua;
        Ponto melhor = null;
        Precisao pr = Precisao.rua;
        double bonus = 0;
        if (c.num > 0 || p.qd != null || p.lt != null) {
            var ps = pontos(r);
            int dist = Integer.MAX_VALUE;
            for (Ponto x : ps) {
                boolean q = p.qd != null && x.qd.equals(p.qd), l = p.lt != null && mesmo(x.lt, p.lt), n = c.num > 0 && x.num == c.num;
                double b = n && (p.qd == null || q) ? .2 : q && l ? .2 : n ? .15 : q ? p.lt == null ? c.num > 0 && mesmo(x.lt, String.valueOf(c.num)) ? .18 : .16 : .08 : 0;   // "Quadra 3, 13": o 13 é o lote
                if (b > bonus) { bonus = b; melhor = x; pr = n || q && l || b == .18 ? Precisao.exato : Precisao.quadra; }
                if (bonus == 0 && c.num > 0 && x.num > 0) {   // número vizinho, de preferência do mesmo lado da rua
                    int d = Math.abs(x.num - c.num) + ((x.num - c.num) % 2 == 0 ? 0 : 15);
                    if (d < dist && d <= 120) { dist = d; melhor = x; pr = Precisao.perto; }
                }
            }
            if (pr == Precisao.perto || pr == Precisao.rua && c.num > 0) {
                // entre dois números conhecidos: na proporção ("300" fica no meio de "200" e "400")
                Ponto a = null, b = null;
                for (Ponto x : ps) if (x.num > 0) {
                    if (x.num <= c.num && (a == null || x.num > a.num)) a = x;
                    if (x.num >= c.num && (b == null || x.num < b.num)) b = x;
                }
                if (a != null && b != null && b.num > a.num && b.num - a.num <= 600 && Math.hypot(a.lat - b.lat, a.lng - b.lng) < 700) {
                    double k = (double) (c.num - a.num) / (b.num - a.num);
                    if (pr == Precisao.rua) { dist = 120; pr = Precisao.perto; }
                    melhor = new Ponto(c.num, "", "", (int) Math.round(a.lat + (b.lat - a.lat) * k), (int) Math.round(a.lng + (b.lng - a.lng) * k));
                } else if (pr == Precisao.rua) melhor = a == null ? b : b == null ? a : c.num - a.num <= b.num - c.num ? a : b;   // passou do último número: a ponta da rua, não o meio
            }
            if (pr == Precisao.perto) bonus = .07 - .0004 * dist;   // o vizinho mais próximo na frente
            if (pr == Precisao.quadra) melhor = meio(ps, p.qd);
            // lote de esquina costuma estar registrado na outra rua: procura a quadra e o lote no bairro
            if (pr != Precisao.exato && p.qd != null && p.lt != null) {
                var e = noBairro(p, c.loc);
                if (e.isPresent() && e.get().precisao == Precisao.exato) return new Achado(e.get().nome, e.get().lat, e.get().lng, Precisao.exato, c.nota + .12);
            }
        }
        // sem o ponto certo, mantém o número que a pessoa digitou (a precisão avisa que é preciso ajustar o pino)
        Ponto texto = pr == Precisao.exato ? melhor : new Ponto(c.num, p.qd == null ? "" : p.qd, p.lt == null ? "" : p.lt, 0, 0);
        String nome = nomeRua(r) + complemento(texto) + " - " + nomeLoc(c.loc);
        if (pr == Precisao.rua && lugar[r]) return new Achado(nomeRua(r) + " - " + nomeLoc(c.loc), rLat[r] / 1e5, rLng[r] / 1e5, Precisao.lugar, c.nota);
        return new Achado(nome, (melhor == null ? rLat[r] : melhor.lat) / 1e5, (melhor == null ? rLng[r] : melhor.lng) / 1e5, pr, c.nota + bonus * Math.min(1, c.nota + .15));   // número certo em rua só parecida vale menos
    }

    /** Nome que não começa por rua, avenida, fazenda…: é um lugar conhecido. */
    private boolean ehLugar(int r) {
        String n = new String(nomes, rNome[r], rNome[r + 1] - rNome[r], StandardCharsets.UTF_8);
        int i = n.indexOf(' ');
        return !VIAS.contains(TextoEndereco.semAcento(i < 0 ? n : n.substring(0, i)));
    }

    private boolean daPreferida(Pedido p, String nome) {
        for (int i = 0; i < mun.length; i++) if (p.prefere[i] && nome.endsWith(mun[i] + "/GO")) return true;
        return false;
    }

    private static Ponto meio(List<Ponto> ps, String qd) {
        var l = ps.stream().filter(x -> x.qd.equals(qd)).toList();
        return l.get(l.size() / 2);
    }

    /** Quadra e lote em qualquer rua do bairro. */
    private Optional<Achado> noBairro(Pedido p, int bairro) {
        Achado quadra = null;
        for (int l : irmaos(bairro)) for (int r = locIni[l]; r < locIni[l + 1]; r++) for (Ponto x : pontos(r)) {
            if (!x.qd.equals(p.qd)) continue;
            if (p.lt != null && mesmo(x.lt, p.lt))
                return Optional.of(new Achado(nomeRua(r) + complemento(x) + " - " + nomeLoc(l), x.lat / 1e5, x.lng / 1e5, Precisao.exato, 0));
            if (quadra == null) quadra = new Achado(nomeRua(r) + ", Qd. " + x.qd + " - " + nomeLoc(l), x.lat / 1e5, x.lng / 1e5, Precisao.quadra, 0);
        }
        return Optional.ofNullable(quadra);
    }

    /** O IBGE registra o mesmo bairro de mais de um jeito: "SETOR BUENO" e "BUENO". */
    private List<Integer> irmaos(int l) {
        var out = new ArrayList<Integer>();
        out.add(l);
        var eu = semSetor(l);
        if (!eu.isEmpty()) for (int i = 0; i < loc.length; i++)
            if (i != l && locMun[i] == locMun[l] && pLoc[i].length > 0 && Math.abs(pLoc[i].length - pLoc[l].length) <= 1 && semSetor(i).equals(eu)) out.add(i);
        return out;
    }

    private List<Integer> semSetor(int l) {
        var out = new ArrayList<Integer>(4);
        for (int w : pLoc[l]) if (!dic[w].equals("SETOR") && !dic[w].equals("BAIRRO")) out.add(w);
        return out;
    }

    /** "Setor Bueno, Goiânia", "Qd. 12 Lt. 5, Residencial X" ou só a cidade. */
    private void bairros(Pedido p, float[][] fl, float[][] fm, float[] zero, List<Achado> achados) {
        int nq = p.pal.size();
        if (nq == 0) return;
        record L(int loc, double nota) {}
        var ls = new ArrayList<L>();
        for (int i = 0; i < loc.length; i++) {
            if (fl[i] == null) continue;
            float[] m = fm[locMun[i]] == null ? zero : fm[locMun[i]];
            float soma = 0, total = 0, cobre = 0, tot = 0;
            for (int q = 0; q < nq; q++) { soma += p.peso[q] * Math.max(fl[i][q], .97f * m[q]); total += p.peso[q]; }
            for (int w : pLoc[i]) {
                float peso = tipo[w] ? .2f : 1, b = 0;
                tot += peso;
                float[] f = p.casa.get(w);
                if (f != null) for (float x : f) b = Math.max(b, x);
                cobre += peso * b;
            }
            double nota = soma / total * (.55 + .45 * cobre / tot) + .003 * Math.log10(locIni[i + 1] - locIni[i]);
            if (p.cidade >= 0 ? locMun[i] != p.cidade : false) nota *= .85;
            else if (p.cidade < 0 && p.prefere[locMun[i]]) nota += PREFERE;
            if (nota >= .6) ls.add(new L(i, nota));
        }
        ls.sort(Comparator.comparingDouble(L::nota).reversed());
        for (L x : ls.subList(0, Math.min(ls.size(), 8))) {
            if (p.qd != null) {
                var e = noBairro(p, x.loc);
                if (e.isPresent()) {
                    var a = e.get();
                    achados.add(new Achado(a.nome, a.lat, a.lng, a.precisao, x.nota + (a.precisao == Precisao.exato ? .2 : .08)));
                    continue;
                }
            }
            int r = centro(locIni[x.loc], locIni[x.loc + 1]);
            // pediu quadra e este bairro não tem: não passa na frente de quem tem
            double nota = x.nota - (p.qd != null ? .15 : .02);
            achados.add(new Achado(nomeLoc(x.loc), rLat[r] / 1e5, rLng[r] / 1e5, Precisao.bairro, nota + 2.3 * p.perto(rLat[r], rLng[r]), nota));   // o próprio bairro antes das lojas com o nome dele
        }
        for (int i = 0; i < mun.length; i++) {
            if (fm[i] == null) continue;
            float soma = 0, total = 0, cobre = 0;
            for (int q = 0; q < nq; q++) { soma += p.peso[q] * fm[i][q]; total += p.peso[q]; }
            for (int w : pMun[i]) { float b = 0; float[] f = p.casa.get(w); if (f != null) for (float x : f) b = Math.max(b, x); cobre += b; }
            double nota = soma / total * (.55 + .45 * cobre / pMun[i].length);
            if (nota < .7) continue;
            int a = -1, b = -1, c = -1;
            for (int l = 0; l < loc.length; l++) if (locMun[l] == i) {
                if (a < 0) a = locIni[l];
                b = locIni[l + 1];
                // o Centro com mais ruas ("CENTRO", "SETOR CENTRAL"), não um "Residencial Central Park"
                if (loc[l].matches("(SETOR |BAIRRO )?(CENTRO|CENTRAL)") && (c < 0 || locIni[l + 1] - locIni[l] > locIni[c + 1] - locIni[c])) c = l;
            }
            if (c >= 0) { a = locIni[c]; b = locIni[c + 1]; }
            int r = centro(a, b);
            achados.add(new Achado(mun[i] + "/GO", rLat[r] / 1e5, rLng[r] / 1e5, Precisao.cidade, nota + (nota > .97 ? .3 : .02) + (p.prefere[i] ? PREFERE : 0)));   // só o nome da cidade: ela primeiro
        }
    }

    /** A rua mais perto do meio de um conjunto de ruas. */
    private int centro(int a, int b) {
        int[] la = Arrays.copyOfRange(rLat, a, b), lo = Arrays.copyOfRange(rLng, a, b);
        Arrays.sort(la);
        Arrays.sort(lo);
        long y = la[la.length / 2], x = lo[lo.length / 2], menor = Long.MAX_VALUE;
        int r = a;
        for (int i = a; i < b; i++) {
            long d = (rLat[i] - y) * (rLat[i] - y) + (rLng[i] - x) * (rLng[i] - x);
            if (d < menor) { menor = d; r = i; }
        }
        return r;
    }

    /* ---------- ponto → endereço ---------- */

    /** Casa da base mais próxima de um ponto. */
    record Vizinho(String cidade, String bairro, double metros) {}

    Optional<Vizinho> perto(double lat, double lng, double metros) {
        var v = maisPerto(lat, lng, metros > 400 ? 400 : metros);
        if (v == null && metros > 400) v = maisPerto(lat, lng, metros);
        return v == null ? Optional.empty() : Optional.of(new Vizinho(mun[locMun[rLoc[v.rua]]], loc[rLoc[v.rua]], v.metros));
    }

    /** Já existe rua com esse nome por perto? */
    boolean temRua(String nome, double lat, double lng, double metros) {
        var ids = new HashSet<Integer>();
        for (String w : TextoEndereco.palavras(nome)) {
            Integer id = idDic.get(w);
            if (id == null) return false;
            if (!tipo[id]) ids.add(id);
        }
        int y = (int) Math.round(lat * 1e5), x = (int) Math.round(lng * 1e5), f = (int) (metros / 1.1132);
        for (int r = 0; r < rLoc.length; r++) {
            if (y < rSul[r] - f || y > rNorte[r] + f || x < rOeste[r] - f || x > rLeste[r] + f) continue;
            var rua = new HashSet<Integer>();
            for (int k = rPal[r]; k < rPal[r + 1]; k++) if (!tipo[pal[k]]) rua.add(pal[k]);
            if (rua.equals(ids)) return true;
        }
        return false;
    }

    /** Endereço escrito por quem está no ponto: a rua da base, e se esse número já existe nela (a quantos metros). */
    record NaRua(String cidade, String bairro, String rua, int num, String qd, String lt, double jaExiste) {}

    /** "Av. C-104, 2223" num ponto do mapa → a rua com esse nome que passa ali. Vazio se não passa, ou se o número não combina com os vizinhos. */
    Optional<NaRua> naRua(String texto, double lat, double lng) {
        var p = ler(texto, true);
        if (p.num == 0 && (p.qd == null || p.lt == null) || p.num > 20_000) return Optional.empty();
        int y = (int) Math.round(lat * 1e5), x = (int) Math.round(lng * 1e5), f = 160;
        double cos = Math.cos(Math.toRadians(lat)), melhor = 0;
        int rua = -1;
        for (int r = 0; r < rLoc.length; r++) {
            if (y < rSul[r] - f || y > rNorte[r] + f || x < rOeste[r] - f || x > rLeste[r] + f) continue;
            int nomes = 0, bate = 0;
            for (int k = rPal[r]; k < rPal[r + 1]; k++) {
                if (tipo[pal[k]]) continue;
                nomes++;
                float[] c = p.casa.get(pal[k]);
                if (c != null) for (float v : c) if (v >= .9f) { bate++; break; }
            }
            if (nomes == 0 || bate < nomes) continue;
            double d = Math.hypot(rLat[r] - y, (rLng[r] - x) * cos);
            for (Ponto q : pontos(r)) d = Math.min(d, Math.hypot(q.lat - y, (q.lng - x) * cos));
            d *= 1.1132;
            double nota = nomes + 1 - d / 200;   // a rua de nome mais completo; entre iguais, a mais perto
            if (d <= 160 && nota > melhor) { melhor = nota; rua = r; }
        }
        if (rua < 0) return Optional.empty();
        double ja = -1;
        int dn = Integer.MAX_VALUE;
        double dm = 0;
        for (Ponto q : pontos(rua)) {
            double m = Math.hypot(q.lat - y, (q.lng - x) * cos) * 1.1132;
            boolean igual = p.num > 0 && q.num == p.num || p.qd != null && p.lt != null && q.qd.equals(p.qd) && mesmo(q.lt, p.lt);
            if (igual && (ja < 0 || m < ja)) ja = m;
            if (p.num > 0 && q.num > 0) { int k = Math.abs(q.num - p.num); if (k < dn || k == dn && m < dm) { dn = k; dm = m; } }
        }
        if (ja < 0 && dn <= 150 && dm > 150 + 4 * dn) return Optional.empty();
        String nome = new String(nomes, rNome[rua], rNome[rua + 1] - rNome[rua], StandardCharsets.UTF_8);
        return Optional.of(new NaRua(mun[locMun[rLoc[rua]]], loc[rLoc[rua]], nome, p.num, p.qd == null ? "" : p.qd, p.lt == null ? "" : p.lt, ja));
    }

    boolean temBairro(String nome, String cidade) {
        var q = new HashSet<Integer>();
        for (String w : TextoEndereco.palavras(nome)) {
            Integer id = idDic.get(w);
            if (id == null) return false;
            q.add(id);
        }
        for (int l = 0; l < loc.length; l++) {
            if (!mun[locMun[l]].equals(cidade)) continue;
            var x = new HashSet<Integer>();
            for (int w : pLoc[l]) x.add(w);
            if (x.equals(q)) return true;
        }
        return false;
    }

    /** Endereço mais próximo: com número até 35 m; até 120 m, só a rua. */
    public Optional<String> endereco(double lat, double lng) {
        var v = maisPerto(lat, lng, 120);
        if (v == null) return Optional.empty();
        return Optional.of(nomeRua(v.rua) + (v.ponto != null && v.metros <= 35 ? complemento(v.ponto) : "") + " - " + nomeLoc(rLoc[v.rua]));
    }

    /** Número, quadra e lote para escrever em cima do mapa. */
    public record Casa(int lat, int lng, int num, String qd, String lt) {}

    /** Casas dentro de um pedaço do mapa (coordenadas em 1e-5 grau; norte e leste ficam de fora). */
    public List<Casa> casas(int sul, int oeste, int norte, int leste, int max) {
        var out = new ArrayList<Casa>();
        for (int r = 0; r < rLoc.length; r++) {
            if (norte <= rSul[r] || sul > rNorte[r] || leste <= rOeste[r] || oeste > rLeste[r]) continue;
            var vistos = new HashSet<String>();   // os apartamentos de um prédio repetem o mesmo número
            for (Ponto p : pontos(r)) {
                if (p.lat < sul || p.lat >= norte || p.lng < oeste || p.lng >= leste || p.num == 0 && p.qd.isEmpty() && p.lt.isEmpty()) continue;
                if (vistos.add(p.num + "|" + p.qd + "|" + p.lt)) out.add(new Casa(p.lat, p.lng, p.num, p.qd, p.lt));
                if (out.size() >= max) return out;
            }
        }
        return out;
    }

    public record Conhecido(int lat, int lng, String nome, String onde) {}

    /** Lugares conhecidos de um tipo dentro do retângulo (graus × 1e5). O tipo é procurado no nome sem acento. */
    public List<Conhecido> conhecidos(Pattern tipo, int sul, int oeste, int norte, int leste, int max) {
        var out = new ArrayList<Conhecido>();
        for (int r = 0; r < rLoc.length && out.size() < max; r++) {
            if (!lugar[r] || rLat[r] < sul || rLat[r] >= norte || rLng[r] < oeste || rLng[r] >= leste) continue;
            String n = nomeRua(r);
            if (tipo.matcher(TextoEndereco.semAcento(n)).find()) out.add(new Conhecido(rLat[r], rLng[r], n, nomeLoc(rLoc[r])));
        }
        return out;
    }

    /** O texto aponta uma casa (rua com número, ou quadra)? Só o nome da rua não tem um ponto certo. */
    public boolean especifico(String texto) {
        var p = ler(texto, true);
        return (p.num > 0 || p.qd != null) && p.pal.stream().anyMatch(w -> w.length() > 1 && !TextoEndereco.TIPOS.contains(w));
    }

    private record MaisPerto(int rua, Ponto ponto, double metros) {}

    private MaisPerto maisPerto(double lat, double lng, double limite) {
        int y = (int) Math.round(lat * 1e5), x = (int) Math.round(lng * 1e5), folga = (int) (limite / 1.1132 * 1.06);
        double cos = Math.cos(Math.toRadians(lat)), menor = Double.MAX_VALUE;
        int rua = -1;
        Ponto perto = null;
        for (int r = 0; r < rLoc.length; r++) {
            if (y < rSul[r] - folga || y > rNorte[r] + folga || x < rOeste[r] - folga || x > rLeste[r] + folga) continue;
            double d = Math.hypot(rLat[r] - y, (rLng[r] - x) * cos) + .5;   // no empate, vale a casa (com número), não a rua
            if (d < menor) { menor = d; rua = r; perto = null; }
            for (Ponto p : pontos(r)) {
                d = Math.hypot(p.lat - y, (p.lng - x) * cos);
                if (d < menor) { menor = d; rua = r; perto = p; }
            }
        }
        double metros = menor * 1.1132;
        return rua < 0 || metros > limite ? null : new MaisPerto(rua, perto, metros);
    }
}
