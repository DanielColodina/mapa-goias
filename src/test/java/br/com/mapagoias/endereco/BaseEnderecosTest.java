package br.com.mapagoias.endereco;

import br.com.mapagoias.endereco.BaseEnderecos.Precisao;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.StringReader;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Busca de endereços numa base pequena, no mesmo formato do arquivo do IBGE. */
class BaseEnderecosTest {

    static final String CAB = "COD_MUNICIPIO;CEP;DSC_LOCALIDADE;NOM_TIPO_SEGLOGR;NOM_TITULO_SEGLOGR;NOM_SEGLOGR;NUM_ENDERECO;NOM_COMP_ELEM1;VAL_COMP_ELEM1;"
                + "NOM_COMP_ELEM2;VAL_COMP_ELEM2;NOM_COMP_ELEM3;VAL_COMP_ELEM3;NOM_COMP_ELEM4;VAL_COMP_ELEM4;NOM_COMP_ELEM5;VAL_COMP_ELEM5;LATITUDE;LONGITUDE;NV_GEO_COORD\n";

    @TempDir static Path pasta;
    static BaseEnderecos base;

    static String linha(String mun, String loc, String tipo, String nome, int num, String qd, String lt, double lat, double lng) {
        return mun + ";74000000;" + loc + ";" + tipo + ";;" + nome + ";" + num + ";" + (qd.isEmpty() ? ";" : "QUADRA;" + qd) + ";"
                + (lt.isEmpty() ? ";" : "LOTE;" + lt) + ";;;;;;;" + lat + ";" + lng + ";1\n";
    }

    @BeforeAll
    static void gera() throws Exception {
        String csv = CAB
                + linha("1", "SETOR BUENO", "AVENIDA", "T 63", 1200, "", "", -16.71000, -49.27000)
                + linha("1", "SETOR BUENO", "AVENIDA", "T 63", 1300, "", "", -16.71000, -49.27100)
                + linha("1", "CENTRO", "RUA", "VINTE E UM", 50, "", "", -16.68000, -49.25000)
                + linha("1", "CENTRO", "RUA", "ANAPOLIS", 10, "", "", -16.68500, -49.25500)
                + linha("1", "JARDIM NOVO MUNDO", "RUA", "AMARANTE", 0, "012", "05", -16.69361, -49.22754)
                + linha("1", "JARDIM NOVO MUNDO", "RUA", "AMARANTE", 0, "12", "06", -16.69371, -49.22754)
                + linha("1", "VILA ISAURA", "AVENIDA", "A", 35, "130 B", "1 A 10", -16.66300, -49.28087)
                + linha("1", "CENTRO", "AVENIDA", "GOIAS", 490, "", "", -16.67553, -49.25779)
                + linha("3", "CENTRO", "AVENIDA", "GOIAS", 500, "", "", -13.53325, -48.22202)
                + linha("1", "BUENO", "AVENIDA", "T 4", 347, "123", "5", -16.70900, -49.26500)
                + linha("1", "SETOR CENTRO OESTE", "RUA", "VINTE E UM", 50, "", "", -16.66000, -49.27700)
                + linha("1", "CENTRO", "RUA", "MINACU", 0, "", "", -16.67000, -49.25000)
                + linha("2", "CENTRO", "RUA", "GOIAS", 100, "", "", -16.32800, -48.95300)
                + linha("2", "CENTRO", "RUA", "LUIZ DE MATOS", 7, "", "", -16.32900, -48.95900);
        Path f = pasta.resolve("b.bin");
        GeraEnderecos.gerar(new BufferedReader(new StringReader(csv)), Map.of("1", "Goiânia", "2", "Anápolis", "3", "Minaçu"), f);
        base = new BaseEnderecos(f, Set.of("Goiânia"));
    }

    @AfterAll
    static void fecha() throws Exception { base.close(); }

    static void acha(String q, Precisao p, double lat, double lng) {
        var a = base.buscar(q, 5);
        assertThat(a).as(q).isNotEmpty();
        assertThat(a.getFirst().precisao()).as(q + " → " + a.getFirst()).isEqualTo(p);
        assertThat(a.getFirst().lat()).as(q).isEqualTo(lat);
        assertThat(a.getFirst().lng()).as(q).isEqualTo(lng);
        assertThat(a.getFirst().nota()).as(q).isGreaterThan(.78);
    }

    @Test
    void mapaAbertoDesempata() {
        // sem cidade escrita vale a região preferida; com o mapa aberto em Anápolis, vale Anápolis
        assertThat(base.buscar("Centro rua", 5)).isNotNull();
        assertThat(base.buscar("Avenida Goiás", 5).getFirst().nome()).contains("Goiânia/GO");
        assertThat(base.buscar("Avenida Goiás", 5, new double[]{-13.533, -48.222}).getFirst().nome()).contains("Minaçu/GO");
        assertThat(base.buscar("Avenida Goiás, 490, Goiânia", 5, new double[]{-13.533, -48.222}).getFirst().nome()).contains("Goiânia/GO");
        // a vantagem de estar perto não aumenta a certeza
        assertThat(base.buscar("Avenida Goiás", 5, new double[]{-16.675, -49.257}).getFirst().certeza()).isLessThanOrEqualTo(1);
    }

    @Test
    void casasDeUmPedacoDoMapa() {
        var c = base.casas(-1669400, -4922800, -1669300, -4922700, 100);
        assertThat(c).hasSize(2).anySatisfy(x -> { assertThat(x.qd()).isEqualTo("12"); assertThat(x.lt()).isEqualTo("5"); });
        assertThat(base.casas(-1000000, -4900000, -900000, -4800000, 100)).isEmpty();
    }

    @Test
    void soCasaTemPontoCerto() {
        assertThat(base.especifico("Av. T 63, 1200, Bueno")).isTrue();
        assertThat(base.especifico("Rua Amarante Qd. 12 Lt. 5")).isTrue();
        assertThat(base.especifico("Rua 10, Setor Central")).isFalse();
        assertThat(base.especifico("obra do João")).isFalse();
    }

    @Test
    void cidadeDigitadaManda() {
        // Goiânia tem a via com esse número exato, mas não foi a cidade pedida
        assertThat(base.buscar("Rua Goiás, 490, Anápolis", 5)).isNotEmpty().allMatch(a -> a.nome().endsWith("Anápolis/GO"));
        assertThat(base.buscar("Avenida Goiás, 490, Centro, Minaçu", 5)).isNotEmpty().allMatch(a -> a.nome().endsWith("Minaçu/GO"));
        // o estado no fim, sem vírgula, não atrapalha a cidade
        assertThat(base.buscar("Rua Goiás 100 Centro Anápolis Goiás", 5)).isNotEmpty().allMatch(a -> a.nome().endsWith("Anápolis/GO"));
        assertThat(base.buscar("Avenida T63 1200 Goiânia Goiás", 5).getFirst().nome()).endsWith("Goiânia/GO");
    }

    @Test
    void jeitosDeEscrever() {
        for (String q : new String[]{"Avenida T-63, 1200 - Setor Bueno, Goiânia - GO", "av t63 1200 st bueno goiania", "Av. T 63 nº 1200, Goiânia, Goiás"})
            acha(q, Precisao.exato, -16.71, -49.27);
        acha("Av T-63, 1210, Goiânia", Precisao.perto, -16.71, -49.2701);   // 10% do caminho entre o 1200 e o 1300
        assertThat(base.buscar("Av T-63, 1210, Goiânia", 1).getFirst().nome()).isEqualTo("Avenida T 63, 1210 - Setor Bueno, Goiânia/GO");
        for (String b : new String[]{"Centro", "Setor Central", "St. Central", "Setor Centro"}) acha("Rua 21, 50, " + b + ", Goiânia", Precisao.exato, -16.68, -49.25);
        acha("Rua 21, 50, Setor Centro Oeste, Goiânia", Precisao.exato, -16.66, -49.277);
        acha("rua luis de mattos 7 anapolis", Precisao.exato, -16.329, -48.959);
    }

    @Test
    void quadraELote() {
        for (String q : new String[]{"Rua Amarante Qd. 12 Lt. 5, Jardim Novo Mundo, Goiânia", "qd12lt05 jd novo mundo goiania", "Jardim Novo Mundo quadra 12 lote 5"})
            acha(q, Precisao.exato, -16.69361, -49.22754);
    }

    @Test
    void ruaComNomeDeCidade() {
        acha("Rua Goiás, 100, Anápolis", Precisao.exato, -16.328, -48.953);
        acha("Rua Anápolis, 10, Goiânia", Precisao.exato, -16.685, -49.255);
    }

    @Test
    void ruaDeUmaLetraELotesJuntos() {
        for (String q : new String[]{"Avenida A, 35, Vila Isaura, Goiânia", "av a qd 130 B lt 1 a 10 goiania", "vila isaura qd 130b lt 7"})
            acha(q, Precisao.exato, -16.663, -49.28087);
    }

    @Test
    void semCidadeValeAPreferida() {
        acha("av goias 500", Precisao.perto, -16.67553, -49.25779);
        acha("av goias 500 minaçu", Precisao.exato, -13.53325, -48.22202);
        acha("t 63", Precisao.rua, -16.71, -49.27);
    }

    @Test
    void errosEPalavraPelaMetade() {
        acha("rua vinte e um 50 cento goiania", Precisao.exato, -16.68, -49.25);
        assertThat(base.buscar("setor bue", 3).getFirst().nome()).isEqualTo("Setor Bueno, Goiânia/GO");
    }

    @Test
    void bairroEscritoDeDoisJeitosECidadeSozinha() {
        acha("setor bueno qd 123 lt 5", Precisao.exato, -16.709, -49.265);
        assertThat(base.buscar("minaçu", 3).getFirst().precisao()).isEqualTo(Precisao.cidade);
    }

    @Test
    void lugarConhecido() throws Exception {
        String csv = CAB + linha("Trindade", "Santo Onofre", "", "Santuário Basílica do Divino Pai Eterno", 0, "", "", -16.66071, -49.48540);
        Path f = pasta.resolve("l.bin");
        GeraEnderecos.gerar(new BufferedReader(new StringReader(csv)), Map.of(), f);
        try (var l = new BaseEnderecos(f)) {
            for (String q : new String[]{"basílica trindade", "basilica trind", "divino pai eterno"}) {
                var a = l.buscar(q, 3);
                assertThat(a).as(q).isNotEmpty();
                assertThat(a.getFirst().precisao()).isEqualTo(Precisao.lugar);
                assertThat(a.getFirst().certeza()).as(q).isGreaterThan(.6);
            }
        }
    }

    @Test
    void comoOClienteManda() {
        for (String q : new String[]{"Galeria Marfim - Rua Amarante, Qd. 12 Lt. 5, Sala 3, Goiânia", "Rua Amarante, esquina com rua X, Qd 12 Lt 5 - Jardim Novo Mundo, Goiânia",
                "Rua Amarante Qd 12 Lt 5 próximo ao mercado, Jardim Novo Mundo", "Rua Amarante Quadra 12, 5, Jardim Novo Mundo (casa de muro azul), Goiânia"})
            acha(q, Precisao.exato, -16.69361, -49.22754);
        acha("50 Rua 21, Centro, Goiânia", Precisao.exato, -16.68, -49.25);
        acha("Rua 21, N⁰50-54, 2º andar, Centro, Goiânia", Precisao.exato, -16.68, -49.25);
    }

    @Test
    void numeroNovoSoEntraNaRuaCerta() {
        assertThat(base.naRua("Rua 21, 52", -16.6801, -49.2501)).isPresent();
        assertThat(base.naRua("Rua 21, 50", -16.6801, -49.2501).orElseThrow().jaExiste()).isBetween(0., 30.);
        assertThat(base.naRua("Rua 21, 52", -16.70, -49.25)).isEmpty();      // longe da rua
        assertThat(base.naRua("Rua Amarante, 52", -16.6801, -49.2501)).isEmpty();
    }

    @Test
    void naoInventa() {
        assertThat(base.buscar("Shopping Flamboyant", 5)).isEmpty();
        assertThat(base.buscar("", 5)).isEmpty();
        assertThat(base.buscar("Qd", 5)).isEmpty();
        assertThat(base.endereco(-23.5, -46.6)).isEmpty();
    }

    @Test
    void pontoParaEndereco() {
        assertThat(base.endereco(-16.69362, -49.22755)).contains("Rua Amarante, Qd. 12 Lt. 5 - Jardim Novo Mundo, Goiânia/GO");
        assertThat(base.endereco(-16.68002, -49.25001)).contains("Rua 21, 50 - Centro, Goiânia/GO");
    }
}
