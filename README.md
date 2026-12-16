# Mapa Goiás

Mapa de Goiás que acha endereço por **quadra e lote**, calcula o caminho pelas ruas e continua funcionando **sem internet**.

Em Goiás muita casa é conhecida pela quadra e pelo lote, não pelo número da rua, e os mapas comuns não mostram isso. Este junta dados abertos do IBGE, do OpenStreetMap e da Overture Maps num servidor só, sem chave de API, sem login e sem banco de dados.

| Quadra e lote | Caminho pelas ruas | Farmácias por perto | Sem internet |
|---|---|---|---|
| ![Ficha com quadra, lote e número e o quarteirão pintado](imagens/quadra.png) | ![Caminho traçado até o destino](imagens/caminho.png) | ![Farmácias no mapa](imagens/lugares.png) | ![Navegação com o mapa guardado](imagens/sem-internet.png) |

## O que ele faz

- **Busca** por rua, número, quadra, lote, bairro ou nome do lugar. Perdoa erro de escrita e avisa quando o ponto não é exato ("Perto do número", "Só a quadra").
- **Aceita o que você colar**: coordenada, mensagem do WhatsApp com endereço, link do Google Maps, do Mapas da Apple ou do Waze.
- **Número, quadra e lote escritos no mapa**, com o quarteirão escolhido pintado.
- **Lugares por tipo**: posto, mercado, farmácia, construção, escola, igreja, saúde e comida.
- **Caminho pelas ruas** calculado no próprio servidor, respeitando a mão das ruas. O botão Iniciar mostra o carrinho andando com o GPS e refaz o caminho se você sair dele.
- **Desenho à mão** de um caminho, com download em GPX, KML ou GeoJSON.
- **Sem internet**: guarda a área que está na tela, com os números das casas.
- **Satélite** com os nomes das ruas por cima.
- **Meus lugares**: o pino pode ser arrastado para o ponto certo e guardado no aparelho.

## Como rodar

Precisa do Java 21 (ou mais novo) e do Maven.

```
mvn spring-boot:run
```

Abra http://localhost:8090. As bases de dados já vêm na pasta `dados/`.

Para gerar um arquivo só: `mvn package` e depois `java -jar target/mapa-goias.jar`, na pasta do projeto.

O servidor atende só o próprio computador. Para abrir na rede, use `ENDERECO=0.0.0.0`. No celular, o GPS e o uso sem internet só funcionam com **https**.

| Variável | Para que serve | Padrão |
|---|---|---|
| `PORT` | Porta | `8090` |
| `ENDERECO` | Quem pode acessar | `127.0.0.1` |
| `CIDADES` | Cidades que vêm primeiro na busca | `Goiânia,Trindade` |
| `CONTATO` | Contato enviado ao OpenStreetMap, que pede isso de quem usa a busca dele | vazio |
| `OFFLINE` | Liga o download do mapa sem internet | `true` |

## Como funciona

```
dados/            bases prontas (.bin) e os programas que baixam os dados
src/main/java/    servidor (Spring Boot)
  endereco/       busca, quadra e lote, lugares, leitura de links
  rota/           malha de ruas na memória e cálculo do caminho
  offline/        recorte do mapa em PMTiles
  exporta/        GPX, KML e GeoJSON
src/main/resources/static/   a página (JavaScript puro, sem etapa de montagem)
testes/           testes da leitura de endereços e das contas de mapa
```

| Pedido | Resposta |
|---|---|
| `GET /api/sugerir?q=` | Sugestões, só com a base local |
| `GET /api/buscar?q=` | Busca completa; usa o OpenStreetMap se a base não tiver |
| `GET /api/endereco?lat=&lng=` | Endereço do ponto |
| `GET /api/link?url=` | Ponto de um link de mapa |
| `GET /api/casas/{y}/{x}` | Número, quadra e lote de um quadrado de 0,004 grau |
| `GET /api/lugares/{tipo}/{y}/{x}` | Lugares de um quadrado de 0,04 grau |
| `GET /api/rotas?deLat=&deLng=&lat=&lng=` | Caminho, metros e segundos |
| `GET /api/offline/mapa.pmtiles?oeste=&sul=&leste=&norte=` | Mapa da área |
| `POST /api/exportar/{gpx,kml,geojson}` | Arquivo do caminho |

### Testes

```
mvn test
npm test
```

## Privacidade

Lugares guardados, buscas recentes e áreas baixadas ficam no navegador. O servidor recebe a posição apenas para calcular o caminho ou achar o endereço, e não grava. Quando a base local não encontra um endereço, a busca vai para o OpenStreetMap.

## Limites

- A base cobre só Goiás. A lista de lugares é mais completa em Goiânia e Trindade.
- Os endereços são do Censo 2022: loteamento novo pode faltar.
- O tempo do caminho é uma estimativa e não considera o trânsito.
- Sem internet, a busca usa só os lugares guardados e os recentes.

## Fontes e licenças

Os dados e as bibliotecas têm licenças próprias, listadas em [dados/LICENCAS.txt](dados/LICENCAS.txt). Os principais são IBGE (CNEFE, Censo 2022), © colaboradores do [OpenStreetMap](https://www.openstreetmap.org/copyright) (ODbL), Overture Maps, OpenFreeMap, Protomaps, MapLibre, Terra Draw e os ícones do Organic Maps. As imagens de satélite são da Esri e seguem os termos dela.
