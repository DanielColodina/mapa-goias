# Lugares e endereços novos de Goiânia, Trindade e vizinhas (Overture Maps, atualizado todo mês).
# Uso: pip install duckdb  |  python baixar-overture.py novos.txt [2026-11-18.0]
# Depois: GeraLugares goias.bin lugares.bin ruas.txt lugares.txt numeros.txt "Goiânia=..." "Trindade=..." Overture=novos.txt
import sys, re, urllib.request, duckdb
saida = sys.argv[1]
versao = sys.argv[2] if len(sys.argv) > 2 else sorted(re.findall(r'release/([0-9.-]+)/', urllib.request.urlopen(
    'https://overturemaps-us-west-2.s3.amazonaws.com/?list-type=2&prefix=release/&delimiter=/').read().decode()))[-1]
# ponto da consulta: um arquivo .db já baixado (teste) ou a internet
origem = sys.argv[3] if len(sys.argv) > 3 else ''
c = duckdb.connect(origem, read_only=True) if origem else duckdb.connect()
if not origem:
    c.execute("INSTALL httpfs; LOAD httpfs; INSTALL spatial; LOAD spatial; SET s3_region='us-west-2'")
    c.execute(f"""CREATE VIEW places AS SELECT * EXCLUDE (geometry), ST_X(geometry) lng, ST_Y(geometry) lat
        FROM read_parquet('s3://overturemaps-us-west-2/release/{versao}/theme=places/type=place/*')
        WHERE bbox.xmin BETWEEN -49.65 AND -49.00 AND bbox.ymin BETWEEN -17.00 AND -16.40""")
# o nome do lugar só entra se ajuda a achar um endereço; escritório, consultório e profissional ficam de fora (levam nome de pessoa)
TIPO = {'restaurant': 'Restaurante', 'casual_eatery': 'Lanchonete', 'fast_food_restaurant': 'Lanchonete', 'bar': 'Bar', 'cafe': 'Cafeteria', 'coffee_shop': 'Cafeteria',
    'christian_place_of_worship': 'Igreja', 'religious_organization': 'Igreja', 'food_and_beverage_store': 'Mercado', 'convenience_store': 'Mercadinho', 'warehouse_club_store': '',
    'pharmacy_and_drug_store': 'Farmácia', 'gas_station': 'Posto de combustível', 'fueling_station': 'Posto de combustível', 'hospital': 'Hospital', 'outpatient_care_facility': 'Clínica',
    'place_of_learning': 'Escola', 'elementary_school': 'Escola', 'high_school': 'Escola', 'preschool': 'Creche', 'education': 'Escola', 'specialty_school': '', 'college_university': 'Faculdade',
    'campus_building': 'Faculdade', 'gym': 'Academia', 'fitness_studio': 'Academia', 'hotel': 'Hotel', 'lodging': 'Hotel', 'bank_or_credit_union': 'Banco', 'shopping_mall': 'Shopping',
    'department_store': '', 'hardware_home_and_garden_store': '', 'building_or_construction_service': '', 'vehicle_parts_store': 'Autopeças', 'automotive_service': 'Oficina',
    'auto_dealer': 'Loja de carros', 'manufacturer': '', 'supplier_or_distributor': '', 'storage_facility': '', 'b2b_industrial_and_machine_service': '', 'park': 'Parque', 'public_plaza': 'Praça',
    'police_station': 'Polícia', 'government_office': '', 'courthouse': '', 'community_and_government': '', 'sport_or_fitness_facility': '', 'stadium_arena': '', 'sport_or_recreation_club': '',
    'farmers_market': 'Feira', 'public_transit_facility_or_service': '', 'library': 'Biblioteca', 'cultural_center': '', 'event_or_party_service': '', 'event_venue': '', 'animal_and_pet_store': 'Pet shop',
    'electronics_store': '', 'fashion_and_apparel_store': 'Loja de roupas', 'civic_organization': '', 'social_or_community_service': '', 'music_venue': '', 'vehicle_dealer': ''}
pessoa = re.compile(r'\b(dra?|advogad|advocacia|psic[oó]log|dentista|odonto|corretor|arquitet|engenheir|personal)\b', re.I)
limpo = lambda t: re.sub(r'\s+', ' ', (t or '').replace('|', ' ').replace(';', ',').replace('"', ' ').replace('\t', ' ')).strip()
n = 0
with open(saida, 'w', encoding='utf-8', newline='\n') as f:
    for id_, nome, cat, conf, fim, end, cid, cep, lat, lng in c.execute("""SELECT id, names.primary, basic_category, confidence, operating_status, addresses[1].freeform, addresses[1].locality,
            addresses[1].postcode, lat, lng FROM places WHERE confidence >= .5 ORDER BY confidence DESC""").fetchall():
        nome, end = limpo(nome), limpo(end)
        if fim and 'closed' in fim: continue
        if nome.isupper() and len(nome) > 5: nome = ' '.join(w if len(w) <= 2 else w.capitalize() for w in nome.split())   # sem gritar
        entra = cat in TIPO and conf >= .6 and 3 < len(nome) <= 60 and not pessoa.search(nome)
        tipo = 'Material de construção' if re.search(r'ferrag|constru|madeir|telha|calha|hidr[aá]ul', nome, re.I) and cat in ('hardware_home_and_garden_store', 'building_or_construction_service', 'department_store', 'supplier_or_distributor', 'warehouse_club_store') else '' if re.search('shopping', nome, re.I) else TIPO.get(cat, '')
        f.write('|'.join([id_, f'{lat:.6f}', f'{lng:.6f}', nome if entra else '', tipo if entra else '', end if re.search(r'\d', end) else '', limpo(cid)]) + '\n'); n += 1
print(versao, n, 'linhas')
