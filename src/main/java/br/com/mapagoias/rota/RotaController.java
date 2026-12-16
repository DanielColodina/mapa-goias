package br.com.mapagoias.rota;

import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;

import static org.springframework.http.HttpStatus.NOT_FOUND;
import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;

/** Caminho pelas ruas, calculado aqui mesmo. A posição não é gravada nem sai do servidor. */
@RestController
public class RotaController {

    private final MalhaRuas ruas;   // null = sem o arquivo de ruas

    public RotaController(@Value("${mapa.ruas:}") String arquivo) {
        MalhaRuas m = null;
        if (!arquivo.isBlank()) try {
            m = new MalhaRuas(Path.of(arquivo));
        } catch (Exception e) {
            LoggerFactory.getLogger(RotaController.class).warn("Sem o arquivo de ruas {}: o caminho só pode ser desenhado à mão", e.toString());
        }
        this.ruas = m;
    }

    @GetMapping("/api/rotas")
    public MalhaRuas.Rota rota(@RequestParam double deLat, @RequestParam double deLng, @RequestParam double lat, @RequestParam double lng) {
        if (ruas == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "O mapa de ruas não está instalado");
        var r = ruas.rota(deLat, deLng, lat, lng);
        if (r == null) throw new ResponseStatusException(NOT_FOUND, "Não achei caminho pelas ruas até esse ponto");
        return r;
    }
}
