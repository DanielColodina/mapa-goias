package br.com.mapagoias.exporta;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;

/** Linha conferida: só [lng, lat] com 6 casas (~10 cm), pronta para gravar e exportar. */
public record Trajeto(List<double[]> pontos) {

    static final int MAX_PONTOS = 5000;

    /** Lê um GeoJSON LineString. Qualquer coisa fora do esperado vira IllegalArgumentException com a explicação. */
    public static Trajeto de(JsonNode g) {
        if (g == null || !"LineString".equals(g.path("type").asText())) throw new IllegalArgumentException("O caminho precisa ser uma linha (LineString)");
        JsonNode cs = g.path("coordinates");
        if (!cs.isArray() || cs.size() < 2) throw new IllegalArgumentException("Desenhe pelo menos 2 pontos");
        if (cs.size() > MAX_PONTOS) throw new IllegalArgumentException("Caminho grande demais: no máximo " + MAX_PONTOS + " pontos");
        var l = new ArrayList<double[]>(cs.size());
        for (JsonNode c : cs) {
            if (!c.isArray() || c.size() < 2 || !c.get(0).isNumber() || !c.get(1).isNumber()) throw new IllegalArgumentException("Coordenada inválida no caminho");
            double lng = c.get(0).asDouble(), lat = c.get(1).asDouble();
            if (!(Math.abs(lng) <= 180) || !(Math.abs(lat) <= 90)) throw new IllegalArgumentException("Coordenada fora do mapa");
            double[] p = {Math.round(lng * 1e6) / 1e6, Math.round(lat * 1e6) / 1e6};
            if (l.isEmpty() || l.getLast()[0] != p[0] || l.getLast()[1] != p[1]) l.add(p);   // toque repetido no mesmo ponto
        }
        if (l.size() < 2) throw new IllegalArgumentException("Desenhe pelo menos 2 pontos diferentes");
        return new Trajeto(List.copyOf(l));
    }

    /** [oeste, sul, leste, norte] */
    public double[] bbox() {
        double[] b = {180, 90, -180, -90};
        for (double[] p : pontos) {
            b[0] = Math.min(b[0], p[0]);
            b[1] = Math.min(b[1], p[1]);
            b[2] = Math.max(b[2], p[0]);
            b[3] = Math.max(b[3], p[1]);
        }
        return b;
    }

    /** Comprimento em metros (haversine). */
    public int metros() {
        double t = 0;
        for (int i = 1; i < pontos.size(); i++) {
            double[] a = pontos.get(i - 1), b = pontos.get(i);
            double la = Math.toRadians(a[1]), lb = Math.toRadians(b[1]);
            double h = Math.pow(Math.sin((lb - la) / 2), 2)
                    + Math.cos(la) * Math.cos(lb) * Math.pow(Math.sin(Math.toRadians(b[0] - a[0]) / 2), 2);
            t += 2 * 6_371_000 * Math.asin(Math.min(1, Math.sqrt(h)));
        }
        return (int) Math.round(t);
    }
}
