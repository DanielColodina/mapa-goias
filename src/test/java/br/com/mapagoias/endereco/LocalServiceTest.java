package br.com.mapagoias.endereco;

import org.junit.jupiter.api.Test;

import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;

/** Leitura de coordenadas dos vários formatos de link do Google Maps. */
class LocalServiceTest {

    static double[] c(String t) { return LocalService.coordenadas(t).orElse(null); }

    @Test
    void lerLinks() {
        // local exato (!3d!4d) vale mais que o centro da tela (@)
        assertThat(c("https://www.google.com/maps/place/Av.+Brasil,+500/@-22.9000,-47.0500,17z/data=!3m1!4b1!4m6!3m5!1s0x0:0x0!8m2!3d-22.9056!4d-47.0608"))
                .containsExactly(-22.9056, -47.0608);
        assertThat(c("https://www.google.com/maps/@-23.5505,-46.6333,15z")).containsExactly(-23.5505, -46.6333);
        assertThat(c("https://maps.google.com/?q=-23.5612,-46.6559")).containsExactly(-23.5612, -46.6559);
        assertThat(c("https://www.google.com/maps/search/-23.5612,+-46.6559?entry=tts")).containsExactly(-23.5612, -46.6559);
        assertThat(c("https://www.google.com/maps/dir/?api=1&destination=-22.1%2C-47.2")).containsExactly(-22.1, -47.2);
        assertThat(c("-23.5505, -46.6333")).containsExactly(-23.5505, -46.6333);
        assertThat(c("Rua das Flores, 10")).isNull();
        assertThat(c("@95.0,10.0")).isNull();
    }

    @Test
    void separaPontoDoLugarDoMeioDaTela() {
        assertThat(LocalService.pontoDoLugar("https://www.google.com/maps/place/X/@-22.9,-47.05,17z")).isEmpty();
        assertThat(LocalService.pontoDoLugar("https://maps.google.com/?q=-16.6803,-49.2533")).isPresent();   // localização do WhatsApp
        assertThat(LocalService.textoDoLink("https://maps.google.com/?q=Rua+10,+250,+Trindade+-+GO&ftid=0x1:0x2")).isEqualTo("Rua 10, 250, Trindade - GO");
        assertThat(LocalService.textoDoLink("https://www.google.com/maps/place/Av.+Goi%C3%A1s,+500/@-16.6,-49.2,17z")).isEqualTo("Av. Goiás, 500");
        assertThat(LocalService.textoDoLink("https://maps.google.com/?q=-16.6803,-49.2533")).isEmpty();
        assertThat(LocalService.textoDoLink("https://www.google.com/maps/place/16%C2%B040'49.1%22S+49%C2%B015'11.9%22W/@-16.6,-49.2,17z")).isEmpty();
    }

    @Test
    void soSegueLinksDoGoogle() {
        assertThat(LocalService.hostMaps(URI.create("https://maps.app.goo.gl/abc123"))).isTrue();
        assertThat(LocalService.hostMaps(URI.create("https://www.google.com.br/maps/place/x"))).isTrue();
        assertThat(LocalService.hostMaps(URI.create("https://maps.apple/p/AbC123"))).isTrue();
        assertThat(LocalService.hostMaps(URI.create("https://maps.apple.evil.io/p/x"))).isFalse();
        assertThat(c("https://maps.apple.com/place?address=Rua%2010&coordinate=-16.6803,-49.2533&name=Obra")).containsExactly(-16.6803, -49.2533);
        assertThat(LocalService.textoDoLink("https://maps.apple.com/place?address=Rua%2010,%20Trindade&coordinate=-16.6803,-49.2533")).isEqualTo("Rua 10, Trindade");
        assertThat(LocalService.hostMaps(URI.create("https://google.com.evil.io/x"))).isFalse();
        assertThat(LocalService.hostMaps(URI.create("http://192.168.0.1/admin"))).isFalse();
        assertThat(LocalService.hostMaps(URI.create("file:///etc/passwd"))).isFalse();
    }

    /** A ficha traz vários pontos (centro da cidade, fotos): só vale o que está junto do código do lugar. */
    @Test
    void pontoDaFichaSoDoProprioLugar() {
        String cod = "0x935ef0000000000a:0xabc1230000000def";
        String ficha = "[[null,null,-16.6500,-49.4900],\"Trindade\"],[[null,null,-16.6540231,-49.4860656],\"" + cod + "\",\"Loja Modelo\"]";
        assertThat(LocalService.pontoDaFicha(ficha, cod)).hasValueSatisfying(p -> assertThat(p).containsExactly(-16.6540231, -49.4860656));
        assertThat(LocalService.pontoDaFicha(ficha, "0x1111:0x2222")).isEmpty();
    }
}
