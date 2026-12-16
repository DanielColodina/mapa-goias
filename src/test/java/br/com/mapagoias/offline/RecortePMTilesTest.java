package br.com.mapagoias.offline;

import br.com.mapagoias.offline.RecortePMTiles.Entrada;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RecortePMTilesTest {

    static final double[] GOIANIA = {-49.30, -16.72, -49.22, -16.64}, TUDO = {-179.9, -85, 179.9, 85};

    static RecortePMTiles.Fonte de(byte[] b) { return (i, t) -> Arrays.copyOfRange(b, (int) i, (int) i + t); }

    static String conteudo(long id) { return "bloco" + id; }

    /** Mundo inteiro até o zoom dado, com índice em duas camadas. O conteúdo de cada bloco diz qual ele é. */
    static byte[] mundo(int zMax) throws IOException {
        var l = new ArrayList<Entrada>();
        var dados = new ByteArrayOutputStream();
        for (long id = 0; id < RecortePMTiles.primeiro(zMax + 1); id++) {
            byte[] c = conteudo(id).getBytes();
            l.add(new Entrada(id, dados.size(), c.length, 1));
            dados.writeBytes(c);
        }
        var folhas = new ByteArrayOutputStream();
        var topo = new ArrayList<Entrada>();
        for (int i = 0; i < l.size(); i += 1000) {
            byte[] g = RecortePMTiles.grava(l.subList(i, Math.min(l.size(), i + 1000)));
            topo.add(new Entrada(l.get(i).id(), folhas.size(), g.length, 0));
            folhas.writeBytes(g);
        }
        byte[] raiz = RecortePMTiles.grava(topo), meta = {1, 2, 3};
        long pMeta = 127 + raiz.length, pFolhas = pMeta + 3, pDados = pFolhas + folhas.size();
        var h = ByteBuffer.allocate(127).order(ByteOrder.LITTLE_ENDIAN);
        h.put("PMTiles".getBytes()).put((byte) 3);
        h.putLong(8, 127).putLong(16, raiz.length).putLong(24, pMeta).putLong(32, 3).putLong(40, pFolhas).putLong(48, folhas.size())
                .putLong(56, pDados).putLong(64, dados.size()).put(97, (byte) 2).put(98, (byte) 1).put(99, (byte) 1).put(101, (byte) zMax);
        var o = new ByteArrayOutputStream();
        for (byte[] x : new byte[][]{h.array(), raiz, meta, folhas.toByteArray(), dados.toByteArray()}) o.writeBytes(x);
        return o.toByteArray();
    }

    static String ler(byte[] pm, long id) throws IOException {
        var h = ByteBuffer.wrap(pm).order(ByteOrder.LITTLE_ENDIAN);
        var f = de(pm);
        var e = RecortePMTiles.procura(f, RecortePMTiles.indice(f.ler(h.getLong(8), (int) h.getLong(16))), h.getLong(40), id, new HashMap<>());
        return e == null ? null : new String(f.ler(h.getLong(56) + e.inicio(), e.tamanho()));
    }

    @Test
    void numeracaoIgualADoPMTiles() {
        assertThat(RecortePMTiles.id(0, 0, 0)).isZero();
        assertThat(RecortePMTiles.id(1, 0, 0)).isEqualTo(1);
        assertThat(RecortePMTiles.id(1, 0, 1)).isEqualTo(2);
        assertThat(RecortePMTiles.id(1, 1, 1)).isEqualTo(3);
        assertThat(RecortePMTiles.id(1, 1, 0)).isEqualTo(4);
        assertThat(RecortePMTiles.id(2, 0, 0)).isEqualTo(5);
        assertThat(RecortePMTiles.id(12, 3423, 1763)).isEqualTo(19078479);   // valor dos testes oficiais
    }

    @Test
    void recorteTrazAAreaESoEla() throws IOException {
        byte[] m = mundo(8), r = RecortePMTiles.recortar(de(m), GOIANIA, 15, 4000, 1_000_000);
        long dentro = RecortePMTiles.id(8, 92, 140), fora = RecortePMTiles.id(8, 10, 10);   // Goiânia no zoom 8
        assertThat(ler(r, dentro)).isEqualTo(conteudo(dentro));
        assertThat(ler(r, 0)).isEqualTo(conteudo(0));
        assertThat(ler(m, fora)).isNotNull();
        assertThat(ler(r, fora)).isNull();
        assertThat(r.length).isLessThan(2000);
        assertThat(r[101]).isEqualTo((byte) 8);
    }

    @Test
    void areaGrandeUsaDuasCamadasERespeitaOLimite() throws IOException {
        byte[] m = mundo(8), r = RecortePMTiles.recortar(de(m), TUDO, 15, 100_000, 10_000_000);
        for (long id : new long[]{0, 5000, 40_000, 87_380}) assertThat(ler(r, id)).isEqualTo(conteudo(id));
        assertThat(ByteBuffer.wrap(r).order(ByteOrder.LITTLE_ENDIAN).getLong(16)).isLessThan(16384 - 127);   // a raiz precisa caber no começo
        assertThat(RecortePMTiles.recortar(de(m), TUDO, 15, 1024, 10_000_000)[101]).isEqualTo((byte) 5);      // menos blocos → menos zoom
        assertThat(RecortePMTiles.recortar(de(m), TUDO, 15, 100_000, 60_000)[101]).isEqualTo((byte) 6);       // menos bytes → menos zoom
    }

    @Test
    void origemErradaDaErro() {
        assertThatThrownBy(() -> RecortePMTiles.recortar(de(new byte[500]), GOIANIA, 15, 10, 10)).isInstanceOf(IOException.class);
    }
}
