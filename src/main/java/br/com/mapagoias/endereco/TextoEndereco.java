package br.com.mapagoias.endereco;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Deixa endereços comparáveis: "Av. T-30", "R. Vinte e Um" e "RUA 021" viram palavras iguais às da base. */
final class TextoEndereco {

    private TextoEndereco() {}

    /** Palavras que dizem o tipo do lugar: contam menos na comparação. */
    static final Set<String> TIPOS = Set.of("RUA", "AVENIDA", "ALAMEDA", "TRAVESSA", "RODOVIA", "ESTRADA", "VIELA", "PRACA", "VIA", "BECO",
            "SETOR", "JARDIM", "RESIDENCIAL", "PARQUE", "VILA", "BAIRRO", "CONJUNTO", "LOTEAMENTO", "CONDOMINIO", "EDIFICIO", "FAZENDA", "QUADRA");

    private static final Set<String> VIAS_LETRA = Set.of("RUA", "AVENIDA", "ALAMEDA", "TRAVESSA", "VIELA", "VIA", "PRACA");
    private static final Set<String> VAZIAS = Set.of("DE", "DA", "DO", "DAS", "DOS", "E", "A", "O", "NO", "NA", "EM", "N", "NR", "NUMERO");
    private static final Set<String> MINUSCULAS = Set.of("DE", "DA", "DO", "DAS", "DOS", "E", "EM", "PARA", "COM");

    private static final Map<String, String> ABREV = new HashMap<>();
    private static final Map<String, Integer> NUMEROS = new HashMap<>();
    private static final Map<String, String> ACENTOS = new HashMap<>();

    static {
        String[] a = {"R", "RUA", "AV", "AVENIDA", "AVE", "AVENIDA", "AL", "ALAMEDA", "TV", "TRAVESSA", "TRAV", "TRAVESSA", "PC", "PRACA", "PCA", "PRACA",
                "ROD", "RODOVIA", "EST", "ESTRADA", "ESTR", "ESTRADA", "ST", "SETOR", "SET", "SETOR", "JD", "JARDIM", "JARD", "JARDIM", "JDM", "JARDIM",
                "RES", "RESIDENCIAL", "RESID", "RESIDENCIAL", "VL", "VILA", "PQ", "PARQUE", "PRQ", "PARQUE", "CJ", "CONJUNTO", "CONJ", "CONJUNTO",
                "LOT", "LOTEAMENTO", "COND", "CONDOMINIO", "ED", "EDIFICIO", "EDIF", "EDIFICIO", "FAZ", "FAZENDA", "CH", "CHACARA", "CHAC", "CHACARA",
                "DR", "DOUTOR", "DRA", "DOUTORA", "PROF", "PROFESSOR", "PROFA", "PROFESSORA", "PRES", "PRESIDENTE", "GOV", "GOVERNADOR", "SEN", "SENADOR",
                "DEP", "DEPUTADO", "CEL", "CORONEL", "GEN", "GENERAL", "CAP", "CAPITAO", "MAL", "MARECHAL", "PE", "PADRE", "ENG", "ENGENHEIRO",
                "STA", "SANTA", "STO", "SANTO", "SRA", "SENHORA", "NSA", "NOSSA", "BRG", "BRIGADEIRO", "DES", "DESEMBARGADOR", "VER", "VEREADOR",
                "GYN", "GOIANIA", "APDA", "APARECIDA", "AP", "APARECIDA", "IND", "INDUSTRIAL"};
        for (int i = 0; i < a.length; i += 2) ABREV.put(a[i], a[i + 1]);
        String[] u = {"UM", "DOIS", "TRES", "QUATRO", "CINCO", "SEIS", "SETE", "OITO", "NOVE", "DEZ", "ONZE", "DOZE", "TREZE", "QUATORZE", "QUINZE",
                "DEZESSEIS", "DEZESSETE", "DEZOITO", "DEZENOVE"};
        for (int i = 0; i < u.length; i++) NUMEROS.put(u[i], i + 1);
        NUMEROS.put("CATORZE", 14);
        NUMEROS.put("PRIMEIRO", 1);
        String[] d = {"VINTE", "TRINTA", "QUARENTA", "CINQUENTA", "SESSENTA", "SETENTA", "OITENTA", "NOVENTA"};
        for (int i = 0; i < d.length; i++) NUMEROS.put(d[i], 20 + 10 * i);
        String[] c = {"CENTO", "DUZENTOS", "TREZENTOS", "QUATROCENTOS", "QUINHENTOS", "SEISCENTOS", "SETECENTOS", "OITOCENTOS", "NOVECENTOS"};
        for (int i = 0; i < c.length; i++) NUMEROS.put(c[i], 100 * (i + 1));
        NUMEROS.put("CEM", 100);
        // a base do IBGE vem sem acento: devolve os mais comuns só para mostrar na tela
        for (String p : ("Goiás Goiânia São João José Antônio Conceição Praça Brasília Araújo Magalhães Sebastião Luís Américo Anápolis Anhanguera "
                + "Aparecida Assunção Bárbara Belém Câmara Capitão Chácara Condomínio Edifício Estância Eugênio Expansão Fátima Félix Flávio Getúlio "
                + "Glória Guimarães Inácio Independência Inês Itália Jerônimo Júlio Júnior Jussara Lúcia Luzia Mansões Márcia Marília Mário Nações Paraíso "
                + "Paraná Patrícia Pará Piauí Ceará Maranhão Amapá Rondônia Petrópolis República Ribeirão Córrego Região Sítio Sônia Tancredo Três Vitória "
                + "Universitário Aeroviário Rodoviário Ferroviário Comercial Histórico Café Cláudio Célia Cecília Amélia Emílio Garças Ipê Ipês Jataí "
                + "Macaúbas Olímpico Perimetral Trindade União Vinícius Geórgia Áurea Água Águas Álvares Álvaro Ângela Ágata Índio Êxodo Espírito Estação "
                + "Getúlia Hortênsias Violetas Acácias Lírios Begônias Azaléias Simão Damião Adão Abraão Leão Sertão Tocantins Íris "
                + "Farmácia Construção Construções Combustível Combustíveis Amazônia América Suíça Saúde Hipólito Negrão Crimeia Sudário Canaã Petrópolis Colégio "
                + "Município Básica Polícia Cartório Clínica Laboratório Panificação Paróquia Evangélica Católica Cristã Batista Espírita Congregação Lotérica Ginásio "
                + "Santuário Cemitério Peças Autopeças Vidraçaria Mecânica Elétrica Móveis Delegacia Rodoviária Secretaria Educação Técnico Açaí Redenção Caiçara Cerâmica").split(" "))
            ACENTOS.put(semAcento(p), p);
    }

    static String semAcento(String t) {
        return Normalizer.normalize(t, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toUpperCase(Locale.ROOT);
    }

    /** "QUARO" → "QUATRO", "CINQUETA" → "CINQUENTA": número por extenso com uma letra errada. */
    static String numeroErrado(String w) {
        if (w.length() < 5 || NUMEROS.containsKey(w)) return w;
        String achou = null;
        for (String n : NUMEROS.keySet()) if (n.length() >= 5 && n.charAt(0) == w.charAt(0) && distancia(w, n, 1) == 1) {
            if (achou != null) return w;
            achou = n;
        }
        return achou == null ? w : achou;
    }

    /** Palavras comparáveis, na ordem em que aparecem. */
    static List<String> palavras(String texto) {
        String t = semAcento(texto).replaceAll("(\\d)[ºª°]", "$1").replaceAll("[^A-Z0-9]+", " ")
                .replaceAll("(?<=[A-Z])(?=\\d)|(?<=\\d)(?=[A-Z])", " ").trim();
        var out = new ArrayList<String>();
        if (t.isEmpty()) return out;
        String[] p = t.split(" ");
        for (int i = 0; i < p.length; i++) {
            Integer n = NUMEROS.get(p[i]);
            if (n != null) {   // "CENTO E VINTE E UM" = 121
                int ordem = n >= 100 ? 100 : n >= 20 ? 10 : 1;
                while (i + 2 < p.length && ordem > 1 && p[i + 1].equals("E")) {
                    Integer m = NUMEROS.get(p[i + 2]);
                    if (m == null || m >= ordem) break;
                    n += m;
                    ordem = m >= 20 ? 10 : 1;
                    i += 2;
                }
                out.add(String.valueOf(n));
                continue;
            }
            String w = ABREV.getOrDefault(p[i], p[i]);
            if (Character.isDigit(w.charAt(0))) w = semZeros(w);
            // letra solta só vale depois de número ou antes dele ("T 30", "101 A")
            if (VAZIAS.contains(w)) {
                // "Rua A", "Avenida E": a letra é o nome
                boolean rotulo = w.length() == 1 && (w.equals("A") || w.equals("E") || w.equals("O") || w.equals("N"))
                        && (i > 0 && VIAS_LETRA.contains(ABREV.getOrDefault(p[i - 1], p[i - 1])) || i > 0 && Character.isDigit(p[i - 1].charAt(0)) && i == p.length - 1 || i + 1 < p.length && Character.isDigit(p[i + 1].charAt(0)) && i == 1);
                if (!rotulo) continue;
            }
            out.add(w);
        }
        return out;
    }

    private static String semZeros(String n) {
        String s = n.replaceFirst("^0+(?=\\d)", "");
        return s;
    }

    /** Quadra ou lote: "038-a" = "38A". */
    static String codigo(String v) {
        return semAcento(v).replaceAll("[^A-Z0-9/]+", "").replaceAll("(?<![0-9])0+(?=\\d)", "");
    }

    /** Som parecido: Luiz/Luis, Thais/Tais, Ruy/Rui. */
    static String som(String w) {
        return w.replace("PH", "F").replace('Y', 'I').replace('Z', 'S').replace('W', 'V').replace('K', 'C').replace("H", "").replaceAll("(.)\\1+", "$1");
    }

    /** "RUA VINTE E UM" → "Rua 21"; "AVENIDA JOAO DA SILVA" → "Avenida João da Silva". */
    static String bonito(String bruto) {
        String t = bruto.trim();
        if (!t.equals(t.toUpperCase(Locale.ROOT))) return t;   // já vem bem escrito (OpenStreetMap)
        int sp = t.indexOf(' ');
        if (sp > 0) {
            String resto = t.substring(sp + 1);
            var n = palavras(resto);
            if (n.size() == 1 && n.getFirst().chars().allMatch(Character::isDigit)) t = t.substring(0, sp + 1) + n.getFirst();
        }
        var sb = new StringBuilder();
        for (String w : t.split("\\s+")) {
            if (!sb.isEmpty()) sb.append(' ');
            if (w.startsWith("(") && w.length() > 1) { sb.append('('); w = w.substring(1); }
            String fim = w.endsWith(")") ? ")" : "";
            w = w.substring(0, w.length() - fim.length());
            if (!sb.isEmpty() && MINUSCULAS.contains(w)) sb.append(w.toLowerCase(Locale.ROOT));
            else if (ACENTOS.containsKey(w)) sb.append(ACENTOS.get(w));
            else if (w.length() <= 2 && !w.equals("SO") || w.matches("[IVX]+") || w.matches(".*\\d.*")) sb.append(w);
            else if (!w.isEmpty()) sb.append(w.charAt(0)).append(w.substring(1).toLowerCase(Locale.ROOT));
            sb.append(fim);
        }
        return sb.toString();
    }

    /** Distância de edição até o limite (devolve limite+1 se passar). */
    static int distancia(String a, String b, int limite) {
        if (Math.abs(a.length() - b.length()) > limite) return limite + 1;
        int[] ant = new int[b.length() + 1], at = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) ant[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            at[0] = i;
            int min = i;
            for (int j = 1; j <= b.length(); j++) {
                at[j] = Math.min(Math.min(at[j - 1], ant[j]) + 1, ant[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
                min = Math.min(min, at[j]);
            }
            if (min > limite) return limite + 1;
            int[] x = ant; ant = at; at = x;
        }
        return ant[b.length()];
    }
}
