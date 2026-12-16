package br.com.mapagoias.exporta;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import static org.springframework.http.HttpStatus.BAD_REQUEST;

/** Transforma um caminho em GPX, KML ou GeoJSON. Nada é guardado. */
@RestController
public class ExportaController {

    public record Dados(@NotBlank @Size(max = 120) String nome, @Size(max = 1000) String descricao, @NotNull JsonNode geometria) {}

    private final ObjectMapper json;

    public ExportaController(ObjectMapper json) { this.json = json; }

    @PostMapping("/api/exportar/{formato:gpx|kml|geojson}")
    public ResponseEntity<byte[]> exportar(@PathVariable String formato, @Valid @RequestBody Dados d) throws Exception {
        Trajeto t;
        try { t = Trajeto.de(d.geometria()); } catch (IllegalArgumentException e) { throw new ResponseStatusException(BAD_REQUEST, e.getMessage()); }
        String tx = switch (formato) {
            case "gpx" -> ExportaCaminho.gpx(d.nome(), d.descricao(), t);
            case "kml" -> ExportaCaminho.kml(d.nome(), d.descricao(), t);
            default -> ExportaCaminho.geojson(json, d.nome(), d.descricao(), t);
        };
        String mime = switch (formato) { case "gpx" -> "application/gpx+xml"; case "kml" -> "application/vnd.google-earth.kml+xml"; default -> "application/geo+json"; };
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(mime))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(ExportaCaminho.arquivo(d.nome(), 1) + "." + formato).build().toString())
                .body(ExportaCaminho.bytes(tx));
    }
}
