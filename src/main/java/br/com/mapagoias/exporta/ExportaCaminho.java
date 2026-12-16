package br.com.mapagoias.exporta;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Gera GPX 1.1, KML 2.2 e GeoJSON sem biblioteca de XML (Organic Maps, OsmAnd, Google Earth). */
final class ExportaCaminho {

    private ExportaCaminho() {}

    static String gpx(String nome, String descricao, Trajeto t) {
        var sb = new StringBuilder(256 + t.pontos().size() * 48);
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
                .append("<gpx version=\"1.1\" creator=\"Mapa Goiás\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
                .append("  <metadata><name>").append(xml(nome)).append("</name></metadata>\n")
                .append("  <trk>\n    <name>").append(xml(nome)).append("</name>\n");
        if (tem(descricao)) sb.append("    <desc>").append(xml(descricao)).append("</desc>\n");
        sb.append("    <trkseg>\n");
        for (double[] p : t.pontos())
            sb.append("      <trkpt lat=\"").append(num(p[1])).append("\" lon=\"").append(num(p[0])).append("\"/>\n");
        return sb.append("    </trkseg>\n  </trk>\n</gpx>\n").toString();
    }

    static String kml(String nome, String descricao, Trajeto t) {
        var sb = new StringBuilder(512 + t.pontos().size() * 28);
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<kml xmlns=\"http://www.opengis.net/kml/2.2\">\n  <Document>\n")
                .append("    <name>").append(xml(nome)).append("</name>\n")
                .append("    <Style id=\"c\"><LineStyle><color>ffff6b1f</color><width>5</width></LineStyle></Style>\n")
                .append("    <Placemark>\n      <name>").append(xml(nome)).append("</name>\n");
        if (tem(descricao)) sb.append("      <description>").append(xml(descricao)).append("</description>\n");
        sb.append("      <styleUrl>#c</styleUrl>\n      <LineString><tessellate>1</tessellate><coordinates>");
        for (double[] p : t.pontos()) sb.append(num(p[0])).append(',').append(num(p[1])).append(' ');
        sb.setLength(sb.length() - 1);
        return sb.append("</coordinates></LineString>\n    </Placemark>\n  </Document>\n</kml>\n").toString();
    }

    static String geojson(ObjectMapper json, String nome, String descricao, Trajeto t) {
        var props = tem(descricao) ? Map.of("name", nome, "description", descricao) : Map.of("name", nome);
        var feature = Map.of("type", "Feature", "properties", props,
                "geometry", Map.of("type", "LineString", "coordinates", t.pontos()));
        try {
            return json.writeValueAsString(Map.of("type", "FeatureCollection", "features", List.of(feature)));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** "Trajeto São João / nº 2" → "trajeto-sao-joao-n-2" */
    static String arquivo(String nome, long id) {
        String s = Normalizer.normalize(nome.replace("º", "").replace("ª", ""), Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-");
        if (s.length() > 60) s = s.substring(0, 60);
        s = s.replaceAll("^-+|-+$", "");
        return s.isEmpty() ? "caminho-" + id : s;
    }

    private static boolean tem(String s) { return s != null && !s.isBlank(); }

    private static String num(double d) {
        return BigDecimal.valueOf(d).setScale(6, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    /** Escapa o texto e tira o que o XML 1.0 não aceita (caracteres de controle, por exemplo). */
    static String xml(String s) {
        var sb = new StringBuilder(s.length() + 16);
        s.codePoints().forEach(c -> {
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&apos;");
                default -> {
                    if (c == 9 || c == 10 || c == 13 || c >= 0x20 && c <= 0xD7FF || c >= 0xE000 && c <= 0xFFFD || c >= 0x10000)
                        sb.appendCodePoint(c);
                }
            }
        });
        return sb.toString();
    }

    static byte[] bytes(String s) { return s.getBytes(StandardCharsets.UTF_8); }
}
