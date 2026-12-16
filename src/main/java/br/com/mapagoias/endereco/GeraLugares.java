package br.com.mapagoias.endereco;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Gera dados/lugares.bin com o que o IBGE não tem: lugares conhecidos (shopping, hospital, igreja, parque), ruas e bairros novos
 * e números marcados por voluntários. Fonte: © colaboradores do OpenStreetMap, licença ODbL, em textos separados por "|" (feitos pelo LeOsm).
 * Fica num arquivo separado da base do IBGE para cada fonte seguir a própria licença e poder ser atualizada sozinha.
 *
 * Uso: ...GeraLugares dados/goias.bin dados/lugares.bin ruas.txt lugares.txt numeros.txt
 *   ruas:    tipo|id|lat|lon|nome|outro nome|highway
 *   lugares: tipo|id|lat|lon|nome|outro nome|place|amenity|shop|leisure|tourism|office|building|landuse
 *   numeros: lat|lon|rua|número|bairro|cidade|cep
 * Opcional: Overture=novos.txt (feito por dados/baixar-overture.py), com lugares e números de casa do mês; Overture Maps, CDLA Permissive 2.0.
 * Opcional, depois: Cidade=arquivo.csv do IBGE (CNEFE do município), para os estabelecimentos que servem de referência.
 */
public final class GeraLugares {

    private static final String CAB = "COD_MUNICIPIO;CEP;DSC_LOCALIDADE;NOM_TIPO_SEGLOGR;NOM_TITULO_SEGLOGR;NOM_SEGLOGR;NUM_ENDERECO;NOM_COMP_ELEM1;VAL_COMP_ELEM1;"
            + "NOM_COMP_ELEM2;VAL_COMP_ELEM2;NOM_COMP_ELEM3;VAL_COMP_ELEM3;NOM_COMP_ELEM4;VAL_COMP_ELEM4;NOM_COMP_ELEM5;VAL_COMP_ELEM5;LATITUDE;LONGITUDE;NV_GEO_COORD\n";

    // só o que ajuda a achar um endereço; escritório e consultório ficam de fora (costumam levar nome de pessoa)
    private static final Pattern REFERENCIA = Pattern.compile("\\b(POSTO|FARMACIA|DROGARIA|SUPERMERCADO|MERCADO|HIPERMERCADO|MERCEARIA|ATACADISTA|ATACADAO|PANIFICADORA|PADARIA|"
            + "FERRAGISTA|FERRAGENS|CONSTRUCAO|CONSTRUCOES|SERRALHERIA|VIDRACARIA|MADEIREIRA|MATERIAIS|IGREJA|ASSEMBLEIA|PAROQUIA|CAPELA|SANTUARIO|TEMPLO|CONGREGACAO|ESCOLA|COLEGIO|CMEI|"
            + "CRECHE|FACULDADE|UNIVERSIDADE|HOSPITAL|MATERNIDADE|UPA|CAIS|CRAS|LABORATORIO|HOTEL|POUSADA|MOTEL|SHOPPING|GALERIA|RESTAURANTE|PIZZARIA|CHURRASCARIA|PAMONHARIA|SORVETERIA|"
            + "BANCO|LOTERICA|CORREIOS|CARTORIO|DETRAN|SESI|SENAI|SENAC|SESC|CEASA|RODOVIARIA|TERMINAL|ACADEMIA|AUTO PECAS|AUTOPECAS|TRANSPORTADORA|CONDOMINIO|RESIDENCIAL|EDIFICIO|CLUBE|GINASIO|"
            + "CEMITERIO|FUNERARIA|DELEGACIA|POLICIA|BOMBEIROS|PREFEITURA|SECRETARIA|UNIDADE BASICA|POSTO DE SAUDE|VILA VICENTINA|PARQUE|PRACA)\\b");
    private static final Pattern SEM_USO = Pattern.compile("\\b(VAG[OA]S?|FECHAD[OA]S?|VAZI[OA]S?|DESATIVAD[OA]|DESOCUPAD[OA]|ABANDONAD[OA]|ALUGA|ALUGAR|VENDE|SEM|NAO|OBRA|LTDA|EIRELI|ME|MEI|EM CONSTRUCAO|REFORMA|DEPOSITO|FUNDOS|ADVOCACIA|CONSULTORIO)\\b|\\d{5}");
    /** Nome só com o tipo ("IGREJA", "BAR") não diz qual é; destes, o tipo já interessa. */
    private static final Pattern BASTA = Pattern.compile("(POSTO DE (GASOLINA|COMBUSTIVEL|COMBUSTIVEIS|SAUDE)|FERRAGISTA|FERRAGENS|MATERIA(L|IS) (DE|PARA) CONSTRUCAO|SERRALHERIA|VIDRACARIA|MADEIREIRA|SUPERMERCADO|FARMACIA|DROGARIA)");

    private static int estabelecimentos(String arg, StringBuilder csv) throws IOException {
        String cidade = arg.substring(0, arg.indexOf('=')), arq = arg.substring(arg.indexOf('=') + 1);
        var vistos = new HashSet<String>();
        int n = 0;
        try (var in = Files.newBufferedReader(Path.of(arq), StandardCharsets.UTF_8)) {
            var cab = List.of(in.readLine().split(";", -1));
            int cNome = cab.indexOf("DSC_ESTABELECIMENTO"), cLoc = cab.indexOf("DSC_LOCALIDADE"), cLat = cab.indexOf("LATITUDE"), cLng = cab.indexOf("LONGITUDE"), cNv = cab.indexOf("NV_GEO_COORD");
            for (String l; (l = in.readLine()) != null; ) {
                String[] v = l.split(";", -1);
                if (v.length < cab.size() || v[cLat].isEmpty() || v[cNv].compareTo("3") > 0) continue;
                String nome = v[cNome].replaceAll("[^A-Z0-9&' \\-]", " ").replaceAll("\\s+", " ").trim().replaceAll("\\b(\\w{3,}) \\1\\b", "$1");
                if (nome.length() < 4 || nome.length() > 60 || SEM_USO.matcher(nome).find()) continue;
                if (!BASTA.matcher(nome).matches() && (!REFERENCIA.matcher(nome).find() || nome.split(" ").length < 2)) continue;
                double lat = num(v[cLat]), lng = num(v[cLng]);
                // o mesmo nome na mesma quadra (várias portas da mesma loja) entra uma vez
                if (!vistos.add(nome + Math.round(lat * 500) + "|" + Math.round(lng * 500))) continue;
                csv.append(linha(new BaseEnderecos.Vizinho(cidade, v[cLoc].trim(), 0), v[cLoc].trim(), comSinonimo(nome), 0, "", "", lat, lng));
                n++;
            }
        }
        return n;
    }

    /** "DROGARIA X" também se acha por "farmácia", e "PANIFICADORA" por "padaria". */
    private static String comSinonimo(String n) {
        String t = n.matches(".*\\bDROGARIA\\b.*") && !n.contains("FARMACIA") ? "FARMACIA" : n.matches(".*\\bPANIFICADORA\\b.*") && !n.contains("PADARIA") ? "PADARIA"
                : n.matches(".*\\b(FERRAGISTA|FERRAGENS|MADEIREIRA)\\b.*") && !n.contains("CONSTRUC") ? "MATERIAL DE CONSTRUCAO" : null;
        return t == null ? n : n + " (" + t + ")";
    }

    /** Tipo do lugar em português, para "farmácia" também achar a "Drogasil". */
    private static final Map<String, String> TIPO = Map.ofEntries(Map.entry("pharmacy", "Farmácia"), Map.entry("fuel", "Posto de combustível"),
            Map.entry("supermarket", "Supermercado"), Map.entry("doityourself", "Material de construção"), Map.entry("hardware", "Material de construção"),
            Map.entry("building_materials", "Material de construção"), Map.entry("trade", "Material de construção"), Map.entry("bank", "Banco"),
            Map.entry("school", "Escola"), Map.entry("kindergarten", "Creche"), Map.entry("university", "Faculdade"), Map.entry("college", "Faculdade"),
            Map.entry("hospital", "Hospital"), Map.entry("clinic", "Clínica"), Map.entry("doctors", "Clínica"), Map.entry("dentist", "Dentista"),
            Map.entry("restaurant", "Restaurante"), Map.entry("fast_food", "Lanchonete"), Map.entry("bakery", "Padaria"), Map.entry("bar", "Bar"),
            Map.entry("cafe", "Cafeteria"), Map.entry("hotel", "Hotel"), Map.entry("motel", "Motel"), Map.entry("place_of_worship", "Igreja"),
            Map.entry("mall", "Shopping"), Map.entry("park", "Parque"), Map.entry("police", "Polícia"), Map.entry("car_repair", "Oficina"),
            Map.entry("butcher", "Açougue"), Map.entry("fitness_centre", "Academia"), Map.entry("car", "Loja de carros"), Map.entry("clothes", "Loja de roupas"),
            Map.entry("convenience", "Mercadinho"), Map.entry("furniture", "Loja de móveis"), Map.entry("veterinary", "Veterinário"));

    /** "Drogasil" → "Drogasil (Farmácia)"; nome que já diz o tipo fica como está. */
    private static String comTipo(String nome, String[] v) {
        for (int i = 7; i <= 11; i++) {
            String t = TIPO.get(v[i]);
            if (t == null) continue;
            var tem = TextoEndereco.palavras(nome);
            return tem.contains(TextoEndereco.palavras(t).getFirst()) ? nome : nome + " (" + t + ")";
        }
        return nome;
    }

    private record Bairro(String nome, double lat, double lng) {}

    public static void main(String[] a) throws IOException {
        try (var base = new BaseEnderecos(Path.of(a[0]))) {
            List<String[]> ruas = ler(a[2], 7), lugares = ler(a[3], 14), numeros = ler(a[4], 7);
            var bairros = new ArrayList<Bairro>();
            for (String[] v : lugares)
                if (v[6].matches("suburb|neighbourhood|quarter") || v[13].equals("residential")) bairros.add(new Bairro(v[4], num(v[2]), num(v[3])));

            var csv = new StringBuilder(CAB);
            int novas = 0, lug = 0, casas = 0;
            for (String[] v : ruas) {
                double lat = num(v[2]), lng = num(v[3]);
                var onde = base.perto(lat, lng, 3000);
                if (onde.isEmpty() || v[6].matches("footway|path|steps|bus_stop|platform|construction|proposed")) continue;
                if (base.temRua(v[4], lat, lng, 400)) continue;
                csv.append(linha(onde.get(), bairro(bairros, onde.get(), lat, lng), v[4], 0, "", "", lat, lng));
                novas++;
            }
            for (String[] v : lugares) {
                double lat = num(v[2]), lng = num(v[3]);
                var onde = base.perto(lat, lng, 5000);
                if (onde.isEmpty() || v[6].matches("city|town|village|city_block|plot|state|municipality") || v[4].length() < 3
                        || v[4].matches("(?i)(casa|pr[ée]dio|sobrado|lote|garagem|loja|galp[ãa]o|igreja|escola|pra[çc]a|parque|estacionamento|portaria|sal[ãa]o).{0,3}")) continue;
                boolean ehBairro = v[6].matches("suburb|neighbourhood|quarter") || v[13].equals("residential");
                if (ehBairro && base.temBairro(v[4], onde.get().cidade())) continue;   // o IBGE já tem, com o centro certo
                for (String nome : v[5].isBlank() ? new String[]{v[4]} : new String[]{v[4], v[5]}) {
                    csv.append(linha(onde.get(), ehBairro ? "" : bairro(bairros, onde.get(), lat, lng), comTipo(nome, v), 0, "", "", lat, lng));
                    lug++;
                }
            }
            for (String[] v : numeros) {
                double lat = num(v[0]), lng = num(v[1]);
                var onde = base.perto(lat, lng, 3000);
                if (onde.isEmpty() || v[2].isBlank() || v[2].length() > 60) continue;
                String n = v[3].matches("\\d{1,5}") ? v[3] : "0";
                var ql = java.util.regex.Pattern.compile("(?i)q\\D*(\\d+[a-z]?)\\D*l\\D*(\\d+[a-z]?)").matcher(v[3]);
                boolean q = ql.find();
                if (n.equals("0") && !q) continue;
                csv.append(linha(onde.get(), v[4].isBlank() ? bairro(bairros, onde.get(), lat, lng) : v[4], v[2], Integer.parseInt(n), q ? ql.group(1) : "", q ? ql.group(2) : "", lat, lng));
                casas++;
            }
            int comercios = 0;
            String overture = null;
            for (int i = 5; i < a.length; i++) if (a[i].startsWith("Overture=")) overture = a[i].substring(9); else comercios += estabelecimentos(a[i], csv);
            if (overture != null) novos(base, bairros, overture, csv);
            GeraEnderecos.gerar(new BufferedReader(new StringReader(csv.toString())), Map.of(), Path.of(a[1]));
            System.out.println("trechos de ruas novas " + novas + ", lugares " + lug + ", casas " + casas + ", estabelecimentos " + comercios + ", " + Files.size(Path.of(a[1])) / 1024 + " KB");
        }
    }

    private record Casa(BaseEnderecos.NaRua rua, double lat, double lng) {}

    private static String chave(String nome) { return String.join(" ", TextoEndereco.palavras(nome.replaceAll("\\([^)]*\\)", " "))); }

    /** Lugares e números do mês (id|lat|lon|nome|tipo|endereço|cidade). O número só entra na rua que passa naquele ponto. */
    private static void novos(BaseEnderecos base, List<Bairro> bairros, String arquivo, StringBuilder csv) throws IOException {
        // o que as outras fontes já trouxeram: nome igual a menos de uns 300 m é o mesmo lugar
        var tem = new java.util.HashMap<String, List<double[]>>();
        for (String l : csv.toString().split("\n")) {
            String[] v = l.split(";", -1);
            if (v.length > 18 && !v[17].equals("LATITUDE")) tem.computeIfAbsent(chave(v[5]), k -> new ArrayList<>()).add(new double[]{num(v[17]), num(v[18])});
        }
        var casas = new java.util.HashMap<String, List<Casa>>();
        var erro = new ArrayList<Double>();
        int lug = 0, pontos = 0;
        for (String l : Files.readAllLines(Path.of(arquivo), StandardCharsets.UTF_8)) {
            String[] v = l.split("\\|", -1);
            double lat = num(v[1]), lng = num(v[2]);
            var onde = base.perto(lat, lng, 3000);
            if (onde.isEmpty()) continue;
            if (!v[3].isEmpty() && onde.get().metros() <= 1000) {
                String k = chave(v[3]);
                var iguais = tem.computeIfAbsent(k, x -> new ArrayList<>());
                if (!k.isEmpty() && iguais.stream().noneMatch(p -> Math.hypot((p[0] - lat) * 111_320, (p[1] - lng) * 106_500) < 300)) {
                    iguais.add(new double[]{lat, lng});
                    boolean diz = v[4].isEmpty() || TextoEndereco.palavras(v[3]).contains(TextoEndereco.palavras(v[4]).getFirst());
                    csv.append(linha(onde.get(), bairro(bairros, onde.get(), lat, lng), diz ? v[3] : v[3] + " (" + v[4] + ")", 0, "", "", lat, lng));
                    lug++;
                }
            }
            if (v[5].isEmpty()) continue;
            var r = base.naRua(v[5], lat, lng);
            if (r.isEmpty()) continue;
            if (r.get().jaExiste() >= 0) { erro.add(r.get().jaExiste()); continue; }
            var x = r.get();
            casas.computeIfAbsent(x.cidade() + x.bairro() + x.rua() + "|" + x.num() + "|" + x.qd() + "|" + x.lt(), k -> new ArrayList<>()).add(new Casa(x, lat, lng));
        }
        for (var l : casas.values()) {   // várias lojas no mesmo número: o ponto do meio
            double la = l.stream().mapToDouble(Casa::lat).sorted().toArray()[l.size() / 2], lo = l.stream().mapToDouble(Casa::lng).sorted().toArray()[l.size() / 2];
            var x = l.getFirst().rua;
            csv.append(linha(new BaseEnderecos.Vizinho(x.cidade(), x.bairro(), 0), x.bairro(), x.rua(), x.num(), x.qd(), x.lt(), la, lo));
            pontos++;
        }
        erro.sort(null);
        System.out.println("Overture: lugares novos " + lug + ", números novos " + pontos + "; conferência com o IBGE em " + erro.size() + " números iguais: metade até "
                + Math.round(erro.get(erro.size() / 2)) + " m, 80% até " + Math.round(erro.get(erro.size() * 8 / 10)) + " m, 90% até " + Math.round(erro.get(erro.size() * 9 / 10)) + " m");
    }

    private static List<String[]> ler(String arquivo, int colunas) throws IOException {
        var out = new ArrayList<String[]>();
        var vistos = new HashSet<String>();
        for (String f : arquivo.split(",")) for (String l : Files.readAllLines(Path.of(f), StandardCharsets.UTF_8)) {
            String[] v = l.replace("\"", "").replace(';', ',').split("\\|", -1);
            if (v.length == colunas && vistos.add(colunas == 7 && !v[0].matches("node|way|relation") ? l : v[0] + v[1])) out.add(v);
        }
        return out;
    }

    private static double num(String t) { return Double.parseDouble(t); }

    /** Loteamento novo não existe no IBGE: usa o bairro do OpenStreetMap quando ele está mais perto que a casa mais próxima da base. */
    private static String bairro(List<Bairro> bs, BaseEnderecos.Vizinho v, double lat, double lng) {
        if (v.metros() <= 150) return v.bairro();
        Bairro m = null;
        double menor = Math.min(900, v.metros() * 2);
        for (Bairro b : bs) {
            double d = Math.hypot((b.lat - lat) * 111_320, (b.lng - lng) * 111_320 * Math.cos(Math.toRadians(lat)));
            if (d < menor) { menor = d; m = b; }
        }
        return m == null ? v.bairro() : m.nome;
    }

    private static String linha(BaseEnderecos.Vizinho v, String bairro, String nome, int num, String qd, String lt, double lat, double lng) {
        return v.cidade() + ";;" + bairro + ";;;" + nome.trim() + ";" + num + (qd.isEmpty() ? ";;" : ";QUADRA;" + qd) + (lt.isEmpty() ? ";;" : ";LOTE;" + lt)
                + ";;;;;;;" + lat + ";" + lng + ";1\n";
    }
}
