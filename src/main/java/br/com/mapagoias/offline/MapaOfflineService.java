package br.com.mapagoias.offline;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Comparator;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;

/** Mapa da área de um caminho, para abrir sem internet. Um recorte por vez, guardado para o próximo que pedir. */
@Service
public class MapaOfflineService {

    private static final Logger log = LoggerFactory.getLogger(MapaOfflineService.class);
    private static final int ZOOM = 15, MAX_BLOCOS = 4000, GUARDA = 40;
    private static final long MAX_BYTES = 20_000_000;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build();
    private final Semaphore vez = new Semaphore(1, true);
    private final ObjectMapper json;
    private final boolean ativo;
    private final String lista, origem;
    private final Path pasta;

    public MapaOfflineService(ObjectMapper json, @Value("${mapa.offline.ativo:true}") boolean ativo,
                              @Value("${mapa.offline.lista}") String lista, @Value("${mapa.offline.origem}") String origem,
                              @Value("${mapa.offline.pasta}") String pasta) {
        this.json = json;
        this.ativo = ativo;
        this.lista = lista;
        this.origem = origem;
        this.pasta = Path.of(pasta);
    }

    /** chave muda quando a área muda; bbox já com a margem. */
    public byte[] area(String chave, double[] bbox) {
        if (!ativo) throw erro("O mapa sem internet está desligado neste servidor");
        boolean minha = false;
        try {
            minha = vez.tryAcquire(90, TimeUnit.SECONDS);
            if (!minha) throw erro("O servidor está preparando outros mapas. Tente de novo em um minuto.");
            Path f = pasta.resolve(chave + ".pmtiles");
            if (Files.exists(f)) return Files.readAllBytes(f);
            String mapa = maisNovo();
            byte[] r = RecortePMTiles.recortar((ini, tam) -> pedaco(mapa, ini, tam), bbox, ZOOM, MAX_BLOCOS, MAX_BYTES);
            guarda(f, r);
            log.info("Mapa offline {}: {} KB", chave, r.length / 1024);
            return r;
        } catch (IOException e) {
            log.warn("Mapa offline falhou: {}", e.toString());
            throw erro("Não consegui preparar o mapa agora. Confira a internet do servidor e tente de novo.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw erro("Tente de novo");
        } finally {
            if (minha) vez.release();
        }
    }

    private static ResponseStatusException erro(String m) { return new ResponseStatusException(SERVICE_UNAVAILABLE, m); }

    /** O Protomaps publica um mapa por dia e apaga os antigos. */
    private String maisNovo() throws IOException, InterruptedException {
        var r = http.send(HttpRequest.newBuilder(URI.create(lista)).timeout(Duration.ofSeconds(20)).build(), HttpResponse.BodyHandlers.ofByteArray());
        if (r.statusCode() != 200) throw new IOException("lista de mapas: HTTP " + r.statusCode());
        String k = "";
        for (var n : json.readTree(r.body())) {
            String x = n.path("key").asText();
            if (x.matches("\\d{8}\\.pmtiles") && x.compareTo(k) > 0) k = x;
        }
        if (k.isEmpty()) throw new IOException("lista de mapas vazia");
        return origem + k;
    }

    private byte[] pedaco(String url, long ini, int tam) throws IOException {
        var q = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(40)).header("Range", "bytes=" + ini + "-" + (ini + tam - 1)).build();
        try {
            // resposta 200 seria o planeta inteiro (140 GB): só aceita o pedaço pedido
            var r = http.send(q, i -> {
                if (i.statusCode() != 206 || i.headers().firstValueAsLong("Content-Length").orElse(-1) != tam)
                    throw new IllegalStateException("pedaço do mapa: HTTP " + i.statusCode());
                return HttpResponse.BodySubscribers.ofByteArray();
            });
            return r.body();
        } catch (IllegalStateException e) {
            throw new IOException(e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        }
    }

    private void guarda(Path f, byte[] r) {
        try {
            Files.createDirectories(pasta);
            Path t = Files.createTempFile(pasta, "novo", ".tmp");
            Files.write(t, r);
            Files.move(t, f, StandardCopyOption.REPLACE_EXISTING);
            try (var l = Files.list(pasta)) {   // só os últimos, para não encher o disco
                var velhos = l.filter(p -> p.toString().endsWith(".pmtiles"))
                        .sorted(Comparator.comparingLong((Path p) -> p.toFile().lastModified()).reversed()).skip(GUARDA).toList();
                for (Path v : velhos) Files.deleteIfExists(v);
            }
        } catch (IOException e) {
            log.warn("Não guardei o mapa offline: {}", e.toString());   // a entrega continua
        }
    }
}
