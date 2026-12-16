package br.com.mapagoias.rota;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.GZIPOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class MalhaRuasTest {

    static void num(ByteArrayOutputStream o, int v) { while (v > 127) { o.write(v & 127 | 128); v >>>= 7; } o.write(v); }

    static void zig(ByteArrayOutputStream o, int v) { num(o, v << 1 ^ v >> 31); }

    /** Quadra de ~111 m: 0 baixo-esq, 1 baixo-dir, 2 cima-dir, 3 cima-esq. A rua 0→1 é `tipo`. */
    static MalhaRuas quadra(int tipo) throws Exception {
        int[][] nos = {{0, 0}, {0, 100}, {100, 100}, {100, 0}}, ts = {{0, 1, tipo}, {1, 2, 6}, {2, 3, 6}, {3, 0, 6}};
        var o = new ByteArrayOutputStream();
        num(o, 4);
        int y = 0, x = 0, a = 0;
        for (int[] n : nos) { zig(o, n[0] - y); zig(o, n[1] - x); y = n[0]; x = n[1]; }
        num(o, 4);
        for (int[] t : ts) { zig(o, t[0] - a); zig(o, t[1] - t[0]); a = t[0]; o.write(t[2]); num(o, 0); }
        var z = new ByteArrayOutputStream();
        try (var g = new GZIPOutputStream(z)) { g.write(o.toByteArray()); }
        return new MalhaRuas(new ByteArrayInputStream(z.toByteArray()));
    }

    @Test
    void vaiDiretoERespeitaAMao() throws Exception {
        assertThat(quadra(6).rota(0, .0002, 0, .0008).metros()).isBetween(60, 72);
        assertThat(quadra(6).rota(0, .0008, 0, .0002).metros()).isBetween(60, 72);
        var volta = quadra(6 | 16).rota(0, .0008, 0, .0002);   // mão única: dá a volta na quadra
        assertThat(volta.metros()).isBetween(370, 385);
        assertThat(volta.pontos()).hasSize(6);
        assertThat(quadra(6).rota(1, 1, 0, 0)).isNull();       // longe de qualquer rua
    }

    @Test
    void caminhosDeVerdade() throws Exception {
        Path p = Path.of("dados/ruas.bin");
        assumeTrue(Files.exists(p));
        var m = new MalhaRuas(p);
        assertThat(m.cruzamentos()).isGreaterThan(200_000);
        // Centro de Trindade → Praça Cívica, Goiânia: uns 18 km em linha reta, pela GO-060
        long t = System.nanoTime();
        var r = m.rota(-16.6497, -49.4889, -16.6809, -49.2560);
        System.out.println("Trindade-Goiânia " + r.metros() + " m, " + r.segundos() / 60 + " min, " + r.pontos().size() + " pontos, " + (System.nanoTime() - t) / 1_000_000 + " ms");
        assertThat(r.metros()).isBetween(24_000, 33_000);
        var longe = m.rota(-16.6809, -49.2560, -17.7923, -50.9192);   // Rio Verde: ~230 km
        System.out.println("Rio Verde " + longe.metros() + " m, " + longe.segundos() / 60 + " min");
        assertThat(longe.metros()).isBetween(215_000, 260_000);
        assertThat(longe.pontos().size()).isLessThan(4001);
        for (int i = 1; i < r.pontos().size(); i++)   // linha contínua, sem pulos
            assertThat(Math.hypot(r.pontos().get(i)[0] - r.pontos().get(i - 1)[0], r.pontos().get(i)[1] - r.pontos().get(i - 1)[1])).isLessThan(.03);
    }
}
