package br.com.mapagoias.exporta;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.SchemaFactory;
import java.io.ByteArrayInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExportaCaminhoTest {

    static final ObjectMapper JSON = new ObjectMapper();
    static final String NOME = "Obra do João & Cia <fundos> \"2\" 😀", DESC = "Virar à direita\ndepois da ponte \u0007& seguir";
    static final String GPX = "http://www.topografix.com/GPX/1/1";

    static Trajeto linha(String coords) throws Exception {
        return Trajeto.de(JSON.readTree("{\"type\":\"LineString\",\"coordinates\":" + coords + "}"));
    }

    static Document ler(String xml) throws Exception {
        var f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        return f.newDocumentBuilder().parse(new ByteArrayInputStream(ExportaCaminho.bytes(xml)));
    }

    /** Esquema oficial do GPX 1.1 (Topografix): lança exceção se algo estiver fora do lugar. */
    static void validar(String gpx) throws Exception {
        SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI).newSchema(ExportaCaminhoTest.class.getResource("/gpx-1.1.xsd"))
                .newValidator().validate(new StreamSource(new ByteArrayInputStream(ExportaCaminho.bytes(gpx))));
    }

    @Test
    void gpxSegueOEsquemaOficial() throws Exception {
        var t = linha("[[-49.2648,-16.6869],[-49.26,-16.68],[-49.0000001,-16]]");
        String gpx = ExportaCaminho.gpx(NOME, DESC, t);
        validar(gpx);
        validar(ExportaCaminho.gpx("a", null, t));

        var d = ler(gpx);
        var pts = d.getElementsByTagNameNS(GPX, "trkpt");
        assertThat(pts.getLength()).isEqualTo(3);
        var p = (Element) pts.item(0);
        assertThat(p.getAttribute("lat")).isEqualTo("-16.6869");   // lat e lon não podem sair trocados
        assertThat(p.getAttribute("lon")).isEqualTo("-49.2648");
        assertThat(((Element) pts.item(2)).getAttribute("lon")).isEqualTo("-49");
        // trk > trkseg > trkpt: é essa hierarquia que o Organic Maps e o OsmAnd leem
        assertThat(p.getParentNode().getLocalName()).isEqualTo("trkseg");
        assertThat(p.getParentNode().getParentNode().getLocalName()).isEqualTo("trk");
        assertThat(d.getElementsByTagNameNS(GPX, "name").item(1).getTextContent()).isEqualTo(NOME);
        assertThat(d.getElementsByTagNameNS(GPX, "desc").item(0).getTextContent()).isEqualTo("Virar à direita\ndepois da ponte & seguir");
    }

    @Test
    void kmlEGeojson() throws Exception {
        var t = linha("[[-49.2648,-16.6869],[-49.26,-16.68]]");
        var d = ler(ExportaCaminho.kml(NOME, DESC, t));
        assertThat(d.getElementsByTagNameNS("http://www.opengis.net/kml/2.2", "coordinates").item(0).getTextContent())
                .isEqualTo("-49.2648,-16.6869 -49.26,-16.68");
        var g = JSON.readTree(ExportaCaminho.geojson(JSON, NOME, null, t)).get("features").get(0);
        assertThat(g.at("/properties/name").asText()).isEqualTo(NOME);
        assertThat(g.at("/geometry/coordinates/0/0").asDouble()).isEqualTo(-49.2648);
    }

    @Test
    void nomeDoArquivoSemAcentoNemSimbolo() {
        assertThat(ExportaCaminho.arquivo("Trajeto São João / nº 2", 7)).isEqualTo("trajeto-sao-joao-n-2");
        assertThat(ExportaCaminho.arquivo("../../\r\n\"x\"", 7)).isEqualTo("x");
        assertThat(ExportaCaminho.arquivo("😀 !!", 7)).isEqualTo("caminho-7");
        assertThat(ExportaCaminho.arquivo("a".repeat(120), 7)).hasSize(60);
    }

    @Test
    void confereALinha() throws Exception {
        var t = linha("[[-49,-16,700],[-49,-16],[-49,-17]]");   // altitude e ponto repetido saem
        assertThat(t.pontos()).hasSize(2);
        assertThat(t.metros()).isBetween(111_000, 111_400);      // 1 grau de latitude
        assertThat(t.bbox()).containsExactly(-49, -17, -49, -16);
        for (String ruim : new String[]{"[]", "[[-49,-16]]", "[[-49,-16],[-49,-16]]", "[[-49,-16],[-49,-96]]", "[[-49,-16],[\"a\",1]]", "[[-49,-16],[1]]"})
            assertThatThrownBy(() -> linha(ruim)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Trajeto.de(JSON.readTree("{\"type\":\"Point\",\"coordinates\":[1,2]}"))).isInstanceOf(IllegalArgumentException.class);
    }
}
