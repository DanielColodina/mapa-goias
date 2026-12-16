package br.com.mapagoias.endereco;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import static org.springframework.http.HttpStatus.BAD_GATEWAY;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY;

/** Busca por endereço (OpenStreetMap), endereço do ponto e leitura de link do Google Maps. */
@Service
public class LocalService {

    /** precisao: ver BaseEnderecos.Precisao (vazio quando vem do OpenStreetMap). */
    public record Lugar(String nome, double lat, double lng, String precisao) {}

    private static final Set<String> HOSTS_MAPS = Set.of("google.com", "google.com.br", "goo.gl", "maps.app.goo.gl", "g.co", "maps.apple", "maps.apple.com");
    // da mais exata para a menos exata
    private static final Pattern[] PADROES = {
            Pattern.compile("!3d(-?\\d{1,2}\\.\\d+)!4d(-?\\d{1,3}\\.\\d+)"),
            Pattern.compile("[?&](?:q|query|ll|destination|center|daddr|coordinate)=(-?\\d{1,2}\\.\\d+),\\s*\\+?(-?\\d{1,3}\\.\\d+)"),
            Pattern.compile("/search/(-?\\d{1,2}\\.\\d+),\\s*\\+?(-?\\d{1,3}\\.\\d+)"),
            Pattern.compile("@(-?\\d{1,2}\\.\\d+),(-?\\d{1,3}\\.\\d+)"),
            Pattern.compile("^\\s*(-?\\d{1,2}\\.\\d+)\\s*,\\s*(-?\\d{1,3}\\.\\d+)\\s*$")
    };

    private final ObjectMapper json;
    private final String agente;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private long ultimaChamada;
    private final BaseEnderecos base;      // endereços de Goiás (IBGE); null = só OpenStreetMap
    private final BaseEnderecos lugares;   // lugares conhecidos e ruas novas (OpenStreetMap, guardados no servidor)
    // endereço de outro estado: "..., Uberlândia - MG"
    private static final Pattern OUTRA_UF = Pattern.compile("[\\s,/\\-](AC|AL|AP|AM|BA|CE|DF|ES|MA|MT|MS|MG|PA|PB|PR|PE|PI|RJ|RN|RS|RO|RR|SC|SP|SE|TO)[\\s.]*$");

    public LocalService(ObjectMapper json, @Value("${mapa.contato:}") String contato,
                        @Value("${mapa.enderecos:}") String arquivo, @Value("${mapa.lugares:}") String arqLugares,
                        @Value("${mapa.cidades:}") Set<String> cidades) {
        this.json = json;
        this.agente = "MapaGoias/1.0" + (contato.isBlank() ? "" : " (" + contato + ")");
        this.base = abrir(arquivo, cidades);
        this.lugares = abrir(arqLugares, cidades);
    }

    private static BaseEnderecos abrir(String arquivo, Set<String> cidades) {
        if (arquivo == null || arquivo.isBlank()) return null;
        try {
            return new BaseEnderecos(Path.of(arquivo), cidades);
        } catch (IOException e) {
            LoggerFactory.getLogger(LocalService.class).warn("Sem o arquivo de endereços {}: a busca fica mais fraca", e.toString());
            return null;
        }
    }

    /** Lê coordenadas de um texto: link do Google Maps já aberto ou "lat, lng". */
    public static Optional<double[]> coordenadas(String texto) {
        String t = URLDecoder.decode(texto, StandardCharsets.UTF_8);
        for (Pattern p : PADROES) {
            var m = p.matcher(t);
            if (m.find()) {
                double lat = Double.parseDouble(m.group(1)), lng = Double.parseDouble(m.group(2));
                if (Math.abs(lat) <= 90 && Math.abs(lng) <= 180) return Optional.of(new double[]{lat, lng});
            }
        }
        return Optional.empty();
    }

    static boolean hostMaps(URI u) {
        if (u.getHost() == null || !"https".equalsIgnoreCase(u.getScheme()) && !"http".equalsIgnoreCase(u.getScheme())) return false;
        String h = u.getHost().toLowerCase();
        return HOSTS_MAPS.stream().anyMatch(x -> h.equals(x) || h.endsWith("." + x));
    }

    /** O que um link do Maps diz. exato = ponto do próprio lugar; sem isso, é só o meio da tela de quem copiou. lat e lng nulos: só veio o endereço escrito. */
    public record Link(Double lat, Double lng, boolean exato, String texto) {}

    private static final Pattern TELA = PADROES[3];   // "@lat,lng" é o meio da tela, não o lugar
    private static final Pattern[] TEXTOS = {Pattern.compile("/maps/place/([^/@?]+)"), Pattern.compile("[?&](?:address|q|query|destination|daddr)=([^&#]+)"), Pattern.compile("/maps/search/([^/@?]+)")};

    /** Endereço escrito dentro do link ("?q=Rua+X,+12,+Trindade"); vazio se não houver. */
    static String textoDoLink(String url) {
        for (Pattern p : TEXTOS) {
            var m = p.matcher(url);
            if (!m.find()) continue;
            String t;
            try { t = URLDecoder.decode(m.group(1), StandardCharsets.UTF_8).replaceAll("\\s+", " ").trim(); } catch (IllegalArgumentException e) { continue; }
            if (t.length() >= 3 && coordenadas(t).isEmpty() && !t.matches("[\\d\\s.,°'\"NSEWO+\\-]+")) return t.length() > 200 ? t.substring(0, 200) : t;
        }
        return "";
    }

    static Optional<double[]> pontoDoLugar(String texto) {
        var c = coordenadas(texto);
        if (c.isEmpty()) return c;
        String t = URLDecoder.decode(texto, StandardCharsets.UTF_8);
        for (Pattern p : PADROES) if (p != TELA && p.matcher(t).find()) return c;
        return Optional.empty();
    }

    /** Link do Google Maps (inclusive curto, maps.app.goo.gl) → o ponto e o endereço que vierem nele. Só segue endereços do Google e da Apple (maps.apple/p/…: o ponto vem no meio dos redirecionamentos). */
    private static final Pattern FICHA = Pattern.compile("href=\"(/maps/preview/place\\?[^\"]+)\""), CODIGO = Pattern.compile("0x[0-9a-f]{4,16}:0x[0-9a-f]{4,16}");

    /** Link de "Compartilhar" do celular: só traz nome, endereço e o código do lugar. A página dele carrega uma ficha com o ponto exato. */
    private Optional<double[]> pelaFicha(URI pagina, String html) {
        var codigo = CODIGO.matcher(URLDecoder.decode(pagina.toString(), StandardCharsets.UTF_8));
        var ficha = FICHA.matcher(html);
        if (!codigo.find() || !ficha.find()) return Optional.empty();
        try {
            var res = http.send(HttpRequest.newBuilder(URI.create("https://www.google.com" + ficha.group(1).replace("&amp;", "&"))).timeout(Duration.ofSeconds(10))
                    .header("User-Agent", "Mozilla/5.0").GET().build(), HttpResponse.BodyHandlers.ofString());
            return res.statusCode() == 200 ? pontoDaFicha(res.body(), codigo.group()) : Optional.empty();
        } catch (Exception e) { return Optional.empty(); }   // sem a ficha, vale o endereço escrito no link
    }

    /** Só o ponto escrito junto do código do próprio lugar: a ficha também traz o centro da cidade e de onde saíram as fotos. */
    static Optional<double[]> pontoDaFicha(String ficha, String codigo) {
        var m = Pattern.compile("\\[null,null,(-?\\d{1,2}\\.\\d+),(-?\\d{1,3}\\.\\d+)\\],\"" + Pattern.quote(codigo) + "\"").matcher(ficha);
        return m.find() ? Optional.of(new double[]{Double.parseDouble(m.group(1)), Double.parseDouble(m.group(2))}) : Optional.empty();
    }

    public Link link(String url) {
        double[] tela = null;
        String texto = "";
        URI u;
        try { u = URI.create(url.trim()); } catch (IllegalArgumentException e) {
            var c = coordenadas(url);
            if (c.isPresent()) return new Link(c.get()[0], c.get()[1], pontoDoLugar(url).isPresent(), "");
            throw new ResponseStatusException(BAD_REQUEST, "Link inválido");
        }
        String onde = url;
        for (int i = 0; i < 6; i++) {
            if (texto.isEmpty()) texto = textoDoLink(onde);
            var certo = pontoDoLugar(onde);
            if (certo.isPresent()) return new Link(certo.get()[0], certo.get()[1], true, texto);
            if (tela == null) tela = coordenadas(onde).orElse(null);
            if (!hostMaps(u)) {
                if (tela != null || !texto.isEmpty()) break;
                throw new ResponseStatusException(BAD_REQUEST, "Use um link do Google Maps ou do Mapas do iPhone");
            }
            try {
                var res = http.send(HttpRequest.newBuilder(u).timeout(Duration.ofSeconds(10)).header("User-Agent", "Mozilla/5.0").GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                var loc = res.headers().firstValue("location");
                if (loc.isPresent()) {
                    onde = loc.get();
                    u = u.resolve(onde);
                    continue;
                }
                var ficha = pelaFicha(u, res.body());
                if (ficha.isPresent()) return new Link(ficha.get()[0], ficha.get()[1], true, texto);
                // a página tem várias coordenadas: servem só como aproximação
                if (tela == null && texto.isEmpty()) tela = coordenadas(res.body().length() > 200_000 ? res.body().substring(0, 200_000) : res.body()).orElse(null);
                break;
            } catch (Exception e) {
                if (tela != null || !texto.isEmpty()) break;
                throw new ResponseStatusException(BAD_GATEWAY, "Não consegui abrir o link agora");
            }
        }
        if (tela != null) return new Link(tela[0], tela[1], false, texto);
        if (!texto.isEmpty()) return new Link(null, null, false, texto);
        throw new ResponseStatusException(UNPROCESSABLE_ENTITY, "Não achei a localização nesse link. No Maps, toque no local e em Compartilhar.");
    }

    /** Só com os arquivos do servidor: endereços do IBGE e lugares conhecidos de Goiás. Rápido e sem internet. */
    public List<Lugar> goias(String q, double[] onde) { return achados(q, onde).stream().map(LocalService::lugar).toList(); }

    /** Lado do quadradinho de casas pedido pelo mapa, em 1e-5 grau (uns 430 m). */
    static final int LADO = 400;

    /** Casas de um quadradinho: [lat, lng, número, quadra, lote], com lat e lng em 1e-5 grau. */
    public List<Object[]> casas(int y, int x) {
        if (base == null) return List.of();
        var l = new ArrayList<>(base.casas(y * LADO, x * LADO, (y + 1) * LADO, (x + 1) * LADO, 3000));
        if (lugares != null) l.addAll(lugares.casas(y * LADO, x * LADO, (y + 1) * LADO, (x + 1) * LADO, 500));   // números mais novos que o IBGE
        return l.stream()
                .map(c -> new Object[]{c.lat(), c.lng(), c.num(), c.qd(), c.lt()}).toList();
    }

    /** Lado do quadrado de lugares pedido pelo mapa, em 1e-5 grau (uns 4 km). */
    static final int LADO_LUGAR = 4000;

    /** Os botões do mapa. A primeira palavra do nome, ou o tipo entre parênteses, diz o que o lugar é. */
    static final Map<String, Pattern> TIPOS = Map.of(
            "posto", tipo("(AUTO )?POSTO(?! (DE SAUDE|MEDICO|POLICIAL|FISCAL|DA POLICIA))", "POSTO DE COMBUSTIVEL"),
            "mercado", tipo("(SUPER|HIPER|MINI ?)?MERCADO|MERCADINHO|MERCEARIA|ATACAD(AO|ISTA)", "SUPERMERCADO|MERCADINHO"),
            "farmacia", tipo("(DROGA|FARMA)[A-Z]*", "FARMACIA"),
            "obra", tipo("FERRAGISTA|FERRAGENS|MADEIREIRA|MATERIA(L|IS) (DE|PARA|P) CONSTRUCAO|VIDRACARIA|SERRALHERIA|DEPOSITO DE MATERIA", "MATERIAL DE CONSTRUCAO"),
            "escola", tipo("ESCOLA|COLEGIO|CMEI|CRECHE|CEPI|FACULDADE|UNIVERSIDADE", "ESCOLA|CRECHE|FACULDADE"),
            "igreja", tipo("IGREJA|PAROQUIA|CAPELA|BASILICA|SANTUARIO|CATEDRAL|MATRIZ|ASSEMBLEIA DE DEUS|CONGREGACAO|TEMPLO", "IGREJA"),
            "saude", tipo("HOSPITAL|MATERNIDADE|UPA|UBS|USF|CSF|CAIS|CIAMS|CLINICA|POSTO DE SAUDE|LABORATORIO", "HOSPITAL|CLINICA"),
            "comida", tipo("RESTAURANTE|PIZZARIA|PAMONHARIA|CHURRASCARIA|LANCHONETE|PADARIA|PANIFICADORA|PIT DOG|SANDUICHERIA|MARMITARIA", "RESTAURANTE|LANCHONETE|PADARIA|CAFETERIA"));

    private static Pattern tipo(String comeco, String entreParenteses) {
        return Pattern.compile("^(" + comeco + ")(?![A-Z])|\\((" + entreParenteses + ")\\)$");
    }

    /** Lugares de um tipo num quadrado: [lat, lng, nome, bairro e cidade], com lat e lng em 1e-5 grau. */
    public List<Object[]> conhecidos(Pattern tipo, int y, int x) {
        if (lugares == null) return List.of();
        return lugares.conhecidos(tipo, y * LADO_LUGAR, x * LADO_LUGAR, (y + 1) * LADO_LUGAR, (x + 1) * LADO_LUGAR, 600).stream()
                .map(c -> new Object[]{c.lat(), c.lng(), c.nome(), c.onde()}).toList();
    }

    boolean especifico(String texto) { return base != null && base.especifico(texto); }

    private List<BaseEnderecos.Achado> achados(String q, double[] onde) {
        var todos = new ArrayList<BaseEnderecos.Achado>();
        if (base != null) todos.addAll(base.buscar(q, 6, onde));
        if (lugares != null) todos.addAll(lugares.buscar(q, 6, onde));
        // a mesma rua sem o número numa fonte e com o número na outra: vale a que sabe o número
        todos.removeIf(a -> a.precisao() == BaseEnderecos.Precisao.rua && todos.stream().anyMatch(b -> b.precisao().ordinal() < BaseEnderecos.Precisao.rua.ordinal()
                && b.certeza() >= a.certeza() - .2 && mesmaRua(a, b)));
        todos.sort(Comparator.comparingDouble(BaseEnderecos.Achado::nota).reversed());   // no empate, o endereço do IBGE fica na frente
        var out = new ArrayList<BaseEnderecos.Achado>();
        for (var a : todos) {
            if (a.certeza() < (out.isEmpty() ? .5 : .6) || !out.isEmpty() && a.nota() < out.getFirst().nota() - (out.getFirst().nota() > .95 ? .15 : .3)) break;
            if (out.stream().noneMatch(x -> repetido(x, a))) out.add(a);
            if (out.size() == 6) break;
        }
        return out;
    }

    private static boolean mesmaRua(BaseEnderecos.Achado a, BaseEnderecos.Achado b) {
        String x = a.nome(), y = b.nome();
        return x.substring(x.lastIndexOf(',') + 1).equals(y.substring(y.lastIndexOf(',') + 1))
                && TextoEndereco.palavras(x.split(",| - ")[0]).equals(TextoEndereco.palavras(y.split(",| - ")[0]));
    }

    /** A mesma rua nas duas fontes ("Avenida T 63 - Setor Bueno" e "Avenida T-63 - Bueno"). */
    private static boolean repetido(BaseEnderecos.Achado x, BaseEnderecos.Achado y) {
        if (x.nome().equalsIgnoreCase(y.nome())) return true;
        double m = Math.hypot((x.lat() - y.lat()) * 111_320, (x.lng() - y.lng()) * 106_500);
        return m < 700 && TextoEndereco.palavras(x.nome().split(" - ")[0]).equals(TextoEndereco.palavras(y.nome().split(" - ")[0]))
                && (x.precisao() == y.precisao() || x.precisao() == BaseEnderecos.Precisao.exato);
    }

    /** Goiás primeiro, pela base do servidor. O OpenStreetMap na internet só completa, e também só com Goiás (a não ser que o estado venha escrito). */
    public List<Lugar> buscar(String q, double[] onde) {
        boolean fora = OUTRA_UF.matcher(q.toUpperCase()).find();
        var daqui = achados(q, onde);
        if (!fora && !daqui.isEmpty() && daqui.getFirst().certeza() >= .85) return daqui.stream().map(LocalService::lugar).toList();
        var out = new ArrayList<Lugar>();
        try {
            out.addAll(openStreetMap(q, !fora));
        } catch (ResponseStatusException e) {
            if (daqui.isEmpty()) throw e;
        }
        if (!fora) daqui.stream().limit(Math.max(0, 6 - out.size())).map(LocalService::lugar).forEach(out::add);
        return out;
    }

    private static Lugar lugar(BaseEnderecos.Achado a) {
        // número certo numa rua de nome diferente não é "encontrado"
        boolean parecido = a.precisao() == BaseEnderecos.Precisao.exato && a.certeza() < .95;
        return new Lugar(a.nome(), a.lat(), a.lng(), parecido ? "parecido" : a.precisao().name());
    }

    private List<Lugar> openStreetMap(String q, boolean soGoias) {
        var r = nominatim("search?format=jsonv2&limit=8&addressdetails=1&countrycodes=br&viewbox=-53.3,-12.3,-45.9,-19.6" + (soGoias ? "&bounded=1" : "")
                + "&accept-language=pt-BR&q=" + URLEncoder.encode(q, StandardCharsets.UTF_8));
        var out = new ArrayList<Lugar>();
        for (JsonNode n : r) {
            // o retângulo do mapa pega um pedaço do DF, MG, BA, MT e TO
            if (soGoias && !"BR-GO".equals(n.path("address").path("ISO3166-2-lvl4").asText())) continue;
            out.add(new Lugar(n.path("display_name").asText().replaceAll(", (Região [^,]+|Brasil)(?=,|$)", ""), n.path("lat").asDouble(), n.path("lon").asDouble(), null));
            if (out.size() == 5) break;
        }
        return out;
    }

    /** Endereço do ponto só com a base do servidor; vazio se não houver casa por perto. */
    public String enderecoGoias(double lat, double lng) { return base == null ? "" : base.endereco(lat, lng).orElse(""); }

    public String endereco(double lat, double lng) {
        if (base != null) {
            var e = base.endereco(lat, lng);
            if (e.isPresent()) return e.get();
        }
        var r = nominatim("reverse?format=jsonv2&zoom=18&accept-language=pt-BR&lat=" + lat + "&lon=" + lng);
        var a = r.path("address");
        String rua = a.path("road").asText(""), num = a.path("house_number").asText(""), bairro = a.path("suburb").asText(a.path("neighbourhood").asText(""));
        String cidade = a.path("city").asText(a.path("town").asText(a.path("village").asText(""))), uf = a.path("state").asText("");
        var sb = new StringBuilder(rua);
        if (!num.isEmpty()) sb.append(", ").append(num);
        if (!bairro.isEmpty()) sb.append(" - ").append(bairro);
        if (!cidade.isEmpty()) sb.append(", ").append(cidade);
        if (!uf.isEmpty()) sb.append("/").append(uf);
        return sb.isEmpty() ? r.path("display_name").asText("") : sb.toString();
    }

    /** OpenStreetMap pede no máximo 1 consulta por segundo e identificação do app. */
    private synchronized JsonNode nominatim(String caminho) {
        try {
            long espera = 1100 - (System.currentTimeMillis() - ultimaChamada);
            if (espera > 0) Thread.sleep(espera);
            ultimaChamada = System.currentTimeMillis();
            var res = http.send(HttpRequest.newBuilder(URI.create("https://nominatim.openstreetmap.org/" + caminho))
                    .timeout(Duration.ofSeconds(10)).header("User-Agent", agente).GET().build(), HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) throw new ResponseStatusException(BAD_GATEWAY, "Busca de endereço indisponível");
            return json.readTree(res.body());
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw new ResponseStatusException(BAD_GATEWAY, "Sem conexão com o serviço de mapas");
        }
    }
}
