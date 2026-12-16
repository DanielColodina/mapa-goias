package br.com.mapagoias.endereco;

import br.com.mapagoias.endereco.LocalService.Lugar;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/** Busca, endereço do ponto, casas e lugares. `perto` = "lat,lng" do mapa aberto: desempata a busca. */
@RestController
@RequestMapping("/api")
public class EnderecoController {

    private final LocalService local;

    public EnderecoController(LocalService local) { this.local = local; }

    private static double[] onde(String perto) { return perto == null ? null : LocalService.coordenadas(perto).orElse(null); }

    /** Enquanto a pessoa digita: só os arquivos deste servidor, rápido e sem internet. */
    @GetMapping("/sugerir")
    public List<Lugar> sugerir(@RequestParam @NotBlank @Size(max = 200) String q, @RequestParam(required = false) @Size(max = 40) String perto) {
        return local.goias(q, onde(perto));
    }

    /** Busca completa: se a base de Goiás não tiver, o OpenStreetMap na internet completa. */
    @GetMapping("/buscar")
    public List<Lugar> buscar(@RequestParam @NotBlank @Size(max = 200) String q, @RequestParam(required = false) @Size(max = 40) String perto) {
        return local.buscar(q, onde(perto));
    }

    @GetMapping("/endereco")
    public Map<String, String> endereco(@RequestParam @DecimalMin("-90") @DecimalMax("90") double lat,
                                        @RequestParam @DecimalMin("-180") @DecimalMax("180") double lng) {
        return Map.of("endereco", local.endereco(lat, lng));
    }

    /** Link do Google Maps ou do Mapas da Apple, inclusive o curto. */
    @GetMapping("/link")
    public LocalService.Link link(@RequestParam @NotBlank @Size(max = 2000) String url) { return local.link(url); }

    /** Número, quadra e lote de um quadradinho de 0,004 grau. */
    @GetMapping("/casas/{y}/{x}")
    public ResponseEntity<List<Object[]>> casas(@PathVariable int y, @PathVariable int x) {
        boolean cabe = Math.abs(y) < 10_000 && Math.abs(x) < 100_000;   // fora disso a conta em graus estoura
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofDays(7)).cachePublic()).body(cabe ? local.casas(y, x) : List.of());
    }

    /** Postos, farmácias, escolas… de um quadrado de 0,04 grau. */
    @GetMapping("/lugares/{tipo}/{y}/{x}")
    public ResponseEntity<List<Object[]>> lugares(@PathVariable String tipo, @PathVariable int y, @PathVariable int x) {
        var t = LocalService.TIPOS.get(tipo);
        if (t == null) return ResponseEntity.notFound().build();
        boolean cabe = Math.abs(y) < 1000 && Math.abs(x) < 10_000;
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofDays(1)).cachePublic()).body(cabe ? local.conhecidos(t, y, x) : List.of());
    }
}
