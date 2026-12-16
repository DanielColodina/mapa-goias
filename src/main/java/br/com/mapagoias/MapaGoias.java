package br.com.mapagoias;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Mapa de Goiás: entrega a página e a API no mesmo endereço. Sem login e sem banco de dados. */
@SpringBootApplication
public class MapaGoias {
    public static void main(String[] args) { SpringApplication.run(MapaGoias.class, args); }
}
