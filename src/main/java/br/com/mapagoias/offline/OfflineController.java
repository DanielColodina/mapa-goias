package br.com.mapagoias.offline;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;

import static org.springframework.http.HttpStatus.BAD_REQUEST;

/** Mapa de uma área em PMTiles, para o aparelho guardar e abrir sem internet. */
@RestController
public class OfflineController {

    private static final double PASSO = 100, MAIOR = .4;   // a área é arredondada para 0,01 grau: pedidos parecidos aproveitam o mesmo recorte

    private final MapaOfflineService svc;

    public OfflineController(MapaOfflineService svc) { this.svc = svc; }

    @GetMapping("/api/offline/mapa.pmtiles")
    public ResponseEntity<byte[]> mapa(@RequestParam double oeste, @RequestParam double sul, @RequestParam double leste, @RequestParam double norte) {
        if (!(oeste < leste && sul < norte && Math.abs(oeste) <= 180 && Math.abs(leste) <= 180 && Math.abs(sul) <= 80 && Math.abs(norte) <= 80)) throw new ResponseStatusException(BAD_REQUEST, "Área inválida");
        if (leste - oeste > MAIOR || norte - sul > MAIOR) throw new ResponseStatusException(BAD_REQUEST, "Área grande demais. Aproxime o mapa e tente de novo.");
        double[] b = {Math.floor(oeste * PASSO) / PASSO, Math.floor(sul * PASSO) / PASSO, Math.ceil(leste * PASSO) / PASSO, Math.ceil(norte * PASSO) / PASSO};
        String chave = String.format(Locale.ROOT, "a_%.2f_%.2f_%.2f_%.2f", b[0], b[1], b[2], b[3]);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM).cacheControl(CacheControl.noStore()).body(svc.area(chave, b));
    }
}
