package br.com.mapagoias;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.greaterThan;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** A API inteira com as bases de verdade da pasta dados/. Nada aqui usa a internet. */
@SpringBootTest
@AutoConfigureMockMvc
class ApiTest {

    @Autowired MockMvc mvc;

    @Test
    void sugereEnderecoDeGoias() throws Exception {
        mvc.perform(get("/api/sugerir").param("q", "avenida t 63 setor bueno")).andExpect(status().isOk()).andExpect(jsonPath("$[0].nome", containsString("T")));
        mvc.perform(get("/api/sugerir").param("q", " ")).andExpect(status().isBadRequest());
    }

    @Test
    void casasELugares() throws Exception {
        mvc.perform(get("/api/casas/-4178/-12319")).andExpect(status().isOk()).andExpect(jsonPath("$.length()", greaterThan(10)));
        mvc.perform(get("/api/casas/999999/0")).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/api/lugares/farmacia/-418/-1232")).andExpect(status().isOk()).andExpect(jsonPath("$.length()", greaterThan(5)));
        mvc.perform(get("/api/lugares/nada/0/0")).andExpect(status().isNotFound());
    }

    @Test
    void rotaPelasRuas() throws Exception {
        mvc.perform(get("/api/rotas?deLat=-16.6799&deLng=-49.255&lat=-16.70905&lng=-49.27215")).andExpect(status().isOk())
                .andExpect(jsonPath("$.metros", greaterThan(3500))).andExpect(jsonPath("$.pontos.length()", greaterThan(10)));
        mvc.perform(get("/api/rotas?deLat=1&deLng=1&lat=0&lng=0")).andExpect(status().isNotFound());
    }

    @Test
    void exportaERecusaOQueEstaErrado() throws Exception {
        String ok = "{\"nome\":\"Até o parque\",\"geometria\":{\"type\":\"LineString\",\"coordinates\":[[-49.2,-16.6],[-49.3,-16.7]]}}";
        mvc.perform(post("/api/exportar/gpx").contentType(MediaType.APPLICATION_JSON).content(ok)).andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString("ate-o-parque.gpx"))).andExpect(content().string(containsString("<trkpt")));
        mvc.perform(post("/api/exportar/gpx").contentType(MediaType.APPLICATION_JSON).content(ok.replace(",[-49.3,-16.7]", ""))).andExpect(status().isBadRequest());
    }

    @Test
    void offlineRecusaAreaErradaOuGrande() throws Exception {
        mvc.perform(get("/api/offline/mapa.pmtiles?oeste=-49&sul=-16&leste=-50&norte=-15")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/offline/mapa.pmtiles?oeste=-50&sul=-17&leste=-49&norte=-16")).andExpect(status().isBadRequest());
    }
}
