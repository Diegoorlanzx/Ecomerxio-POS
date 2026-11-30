# Listas armadas a mano para lo que no está en las bases abiertas.
# NUNCA se inventan códigos de barras: licores quedan "pendiente por escanear";
# fruver, carnes y sueltos llevan código interno (PLU) porque no tienen código de barras.
import json, sys

def pres(nombre, marca, cat, presentaciones, unidad="Unidad"):
    return [{"nombre": f"{nombre} {p}".strip(), "marca": marca, "cantidad": p, "categoria": cat, "unidad": unidad} for p in presentaciones]

LAT, BOT, LIT = "lata 330 ml", "botella 330 ml", "botella 1 L"
LICORES = []
for nombre, marca, ps in [
    ("Cerveza Águila", "Bavaria", [LAT, BOT, LIT, "six pack lata 330 ml", "canasta x30 botella 330 ml"]),
    ("Cerveza Águila Light", "Bavaria", [LAT, BOT, "six pack lata 330 ml"]),
    ("Cerveza Águila Cero (sin alcohol)", "Bavaria", [LAT]),
    ("Cerveza Póker", "Bavaria", [LAT, BOT, LIT, "six pack lata 330 ml", "canasta x30 botella 330 ml"]),
    ("Cerveza Costeña", "Bavaria", [LAT, BOT, LIT, "six pack lata 330 ml"]),
    ("Cerveza Costeñita", "Bavaria", ["botella pequeña"]),
    ("Cerveza Pilsen", "Bavaria", [LAT, BOT]),
    ("Cerveza Club Colombia Dorada", "Bavaria", [LAT, BOT, "six pack lata 330 ml"]),
    ("Cerveza Club Colombia Roja", "Bavaria", [LAT, BOT]),
    ("Cerveza Club Colombia Negra", "Bavaria", [LAT, BOT]),
    ("Cerveza Corona Extra", "Bavaria", ["botella 355 ml", "lata 355 ml", "six pack botella 355 ml"]),
    ("Cerveza Budweiser", "Bavaria", ["lata 269 ml", "botella 330 ml"]),
    ("Cerveza Stella Artois", "Bavaria", ["botella 330 ml"]),
    ("Cerveza Andina", "Central Cervecera", [LAT, BOT, LIT]),
    ("Cerveza Andina Light", "Central Cervecera", [LAT]),
    ("Cerveza Heineken", "Heineken", [LAT, BOT]),
    ("Cerveza Tecate", "Heineken", [LAT]),
    ("Cola & Pola (refajo)", "Bavaria", ["lata 330 ml", "botella 300 ml"]),
    ("Redd's", "Bavaria", ["lata 269 ml"]),
    ("Four Loko", "Four Loko", ["lata 695 ml"]),
    ("Smirnoff Ice", "Diageo", ["lata", "botella"]),
]:
    LICORES += pres(nombre, marca, "Cervezas", ps)

MED, BOTE, LITRO, GAR = "media 375 ml", "botella 750 ml", "litro 1000 ml", "garrafa 2000 ml"
for nombre, marca, ps in [
    ("Aguardiente Antioqueño Tapa Azul (sin azúcar)", "FLA", [MED, BOTE, LITRO, GAR]),
    ("Aguardiente Antioqueño Tapa Roja (tradicional)", "FLA", [MED, BOTE, LITRO, GAR]),
    ("Aguardiente Néctar Club", "Empresa de Licores de Cundinamarca", [MED, BOTE, LITRO]),
    ("Aguardiente Néctar Rojo", "Empresa de Licores de Cundinamarca", [MED, BOTE, LITRO]),
    ("Aguardiente Néctar Verde (sin azúcar)", "Empresa de Licores de Cundinamarca", [MED, BOTE, LITRO]),
    ("Aguardiente Cristal", "Industria Licorera de Caldas", [MED, BOTE, LITRO]),
    ("Aguardiente Amarillo de Manzanares", "Industria Licorera de Caldas", [MED, BOTE]),
    ("Aguardiente Blanco del Valle", "Industria de Licores del Valle", [MED, BOTE, LITRO]),
    ("Aguardiente Líder", "Industria de Licores de Boyacá", [MED, BOTE]),
    ("Aguardiente Llanero", "Licorera del Meta", [MED, BOTE]),
    ("Aguardiente Doble Anís", "Licorera del Tolima", [MED, BOTE]),
]:
    LICORES += pres(nombre, marca, "Aguardientes", ps)

for nombre, marca, ps in [
    ("Ron Medellín Añejo 3 años", "FLA", [MED, BOTE, LITRO]),
    ("Ron Medellín 8 años", "FLA", [BOTE]),
    ("Ron Viejo de Caldas 3 años", "Industria Licorera de Caldas", [MED, BOTE, LITRO]),
    ("Ron Viejo de Caldas 5 años Esencial", "Industria Licorera de Caldas", [BOTE]),
    ("Ron Santa Fe", "Empresa de Licores de Cundinamarca", [MED, BOTE]),
    ("Ron Tres Esquinas", "Licorera de Bolívar", [MED, BOTE]),
    ("Ron Bacardí Blanco", "Bacardí", [BOTE]),
]:
    LICORES += pres(nombre, marca, "Rones", ps)

for nombre, marca, cat, ps in [
    ("Whisky Old Parr 12 años", "Diageo", "Whisky", [BOTE]),
    ("Whisky Buchanan's 12 años", "Diageo", "Whisky", [MED, BOTE]),
    ("Whisky Something Special", "Pernod Ricard", "Whisky", [MED, BOTE]),
    ("Whisky Johnnie Walker Red Label", "Diageo", "Whisky", [MED, BOTE]),
    ("Whisky Johnnie Walker Black Label", "Diageo", "Whisky", [BOTE]),
    ("Whisky Chivas Regal 12 años", "Pernod Ricard", "Whisky", [BOTE]),
    ("Vodka Smirnoff", "Diageo", "Vodka, tequila y otros", [MED, BOTE]),
    ("Vodka Absolut", "Pernod Ricard", "Vodka, tequila y otros", [BOTE]),
    ("Tequila José Cuervo Especial", "José Cuervo", "Vodka, tequila y otros", [MED, BOTE]),
    ("Vino tinto Gato Negro Cabernet Sauvignon", "San Pedro", "Vinos", [BOTE]),
    ("Vino tinto Casillero del Diablo Cabernet Sauvignon", "Concha y Toro", "Vinos", [BOTE]),
    ("Vino tinto Santa Rita 120", "Santa Rita", "Vinos", [BOTE]),
    ("Vino Lambrusco Riunite", "Riunite", "Vinos", [BOTE]),
    ("Vino Clos de Pirque", "Concha y Toro", "Vinos", ["caja 1 L"]),
]:
    LICORES += pres(nombre, marca, cat, ps)

LB, UN, AT = "Libra", "Unidad", "Atado"
FRUVER = [
    # verduras
    ("Tomate chonto", LB, "Fruver: Verduras"), ("Cebolla cabezona blanca", LB, "Fruver: Verduras"), ("Cebolla cabezona roja", LB, "Fruver: Verduras"),
    ("Cebolla larga", AT, "Fruver: Verduras"), ("Papa pastusa", LB, "Fruver: Verduras"), ("Papa criolla", LB, "Fruver: Verduras"),
    ("Papa sabanera", LB, "Fruver: Verduras"), ("Yuca", LB, "Fruver: Verduras"), ("Plátano verde", UN, "Fruver: Verduras"),
    ("Plátano maduro", UN, "Fruver: Verduras"), ("Arracacha", LB, "Fruver: Verduras"), ("Zanahoria", LB, "Fruver: Verduras"),
    ("Ahuyama", LB, "Fruver: Verduras"), ("Pepino cohombro", UN, "Fruver: Verduras"), ("Pimentón", UN, "Fruver: Verduras"),
    ("Ajo (cabeza)", UN, "Fruver: Verduras"), ("Cilantro", AT, "Fruver: Verduras"), ("Perejil", AT, "Fruver: Verduras"),
    ("Apio", AT, "Fruver: Verduras"), ("Lechuga batavia", UN, "Fruver: Verduras"), ("Repollo", UN, "Fruver: Verduras"),
    ("Brócoli", UN, "Fruver: Verduras"), ("Habichuela", LB, "Fruver: Verduras"), ("Arveja verde desgranada", LB, "Fruver: Verduras"),
    ("Mazorca", UN, "Fruver: Verduras"), ("Remolacha", LB, "Fruver: Verduras"), ("Berenjena", UN, "Fruver: Verduras"),
    ("Jengibre", LB, "Fruver: Verduras"), ("Champiñones (bandeja)", UN, "Fruver: Verduras"), ("Ají", LB, "Fruver: Verduras"),
    # frutas
    ("Limón tahití", LB, "Fruver: Frutas"), ("Limón mandarino", LB, "Fruver: Frutas"), ("Naranja valencia", LB, "Fruver: Frutas"),
    ("Mandarina", LB, "Fruver: Frutas"), ("Banano", LB, "Fruver: Frutas"), ("Guineo", LB, "Fruver: Frutas"),
    ("Manzana roja", UN, "Fruver: Frutas"), ("Manzana verde", UN, "Fruver: Frutas"), ("Pera", UN, "Fruver: Frutas"),
    ("Uva isabela", LB, "Fruver: Frutas"), ("Uva red globe", LB, "Fruver: Frutas"), ("Mango tommy", UN, "Fruver: Frutas"),
    ("Mango de azúcar", UN, "Fruver: Frutas"), ("Papaya", LB, "Fruver: Frutas"), ("Piña", UN, "Fruver: Frutas"),
    ("Patilla", LB, "Fruver: Frutas"), ("Melón", UN, "Fruver: Frutas"), ("Guayaba", LB, "Fruver: Frutas"),
    ("Maracuyá", LB, "Fruver: Frutas"), ("Lulo", LB, "Fruver: Frutas"), ("Mora", LB, "Fruver: Frutas"),
    ("Fresa", LB, "Fruver: Frutas"), ("Granadilla", UN, "Fruver: Frutas"), ("Curuba", LB, "Fruver: Frutas"),
    ("Tomate de árbol", LB, "Fruver: Frutas"), ("Aguacate hass", UN, "Fruver: Frutas"), ("Aguacate común", UN, "Fruver: Frutas"),
    ("Coco", UN, "Fruver: Frutas"), ("Feijoa", LB, "Fruver: Frutas"), ("Uchuva", LB, "Fruver: Frutas"),
]
CARNES = [
    ("Carne de res molida", "Res"), ("Carne de res para asar", "Res"), ("Carne de res en bistec", "Res"),
    ("Lomo de res", "Res"), ("Punta de anca", "Res"), ("Costilla de res", "Res"), ("Sobrebarriga", "Res"),
    ("Pecho de res", "Res"), ("Morrillo", "Res"), ("Hueso de res para sopa", "Res"), ("Hígado de res", "Res"),
    ("Chuleta de cerdo", "Cerdo"), ("Pierna de cerdo", "Cerdo"), ("Costilla de cerdo", "Cerdo"),
    ("Lomo de cerdo", "Cerdo"), ("Tocino", "Cerdo"), ("Tocineta", "Cerdo"), ("Chicharrón (piel de cerdo)", "Cerdo"),
    ("Pollo entero", "Pollo"), ("Pechuga de pollo", "Pollo"), ("Pernil de pollo", "Pollo"), ("Muslo de pollo", "Pollo"),
    ("Alas de pollo", "Pollo"), ("Menudencias de pollo", "Pollo"), ("Rabadilla de pollo", "Pollo"), ("Patas de pollo", "Pollo"),
    ("Mojarra", "Pescado"), ("Bagre", "Pescado"), ("Filete de tilapia", "Pescado"), ("Trucha", "Pescado"),
    ("Chorizo artesanal", "Embutidos por peso"), ("Morcilla (rellena)", "Embutidos por peso"), ("Longaniza", "Embutidos por peso"),
]
SUELTOS = [
    ("Huevo AA", UN, "Huevos"), ("Huevo A", UN, "Huevos"), ("Huevo AAA", UN, "Huevos"), ("Cubeta de huevos AA x30", UN, "Huevos"),
    ("Pan francés", UN, "Panadería y arepas"), ("Pan de bono", UN, "Panadería y arepas"), ("Pan aliñado", UN, "Panadería y arepas"),
    ("Mogolla", UN, "Panadería y arepas"), ("Pan rollo", UN, "Panadería y arepas"), ("Arepa de maíz blanca", UN, "Panadería y arepas"),
    ("Arroz a granel", LB, "Granos y abarrotes a granel"), ("Azúcar a granel", LB, "Granos y abarrotes a granel"),
    ("Frijol a granel", LB, "Granos y abarrotes a granel"), ("Lenteja a granel", LB, "Granos y abarrotes a granel"),
    ("Garbanzo a granel", LB, "Granos y abarrotes a granel"), ("Arveja seca a granel", LB, "Granos y abarrotes a granel"),
    ("Maíz pira a granel", LB, "Granos y abarrotes a granel"), ("Maíz peto a granel", LB, "Granos y abarrotes a granel"),
    ("Panela (unidad)", UN, "Granos y abarrotes a granel"), ("Sal a granel", LB, "Granos y abarrotes a granel"),
    ("Queso campesino", LB, "Lácteos a granel"), ("Queso costeño", LB, "Lácteos a granel"), ("Cuajada", LB, "Lácteos a granel"),
    ("Suero costeño", LB, "Lácteos a granel"), ("Mantequilla a granel", LB, "Lácteos a granel"),
    ("Cigarrillo suelto Marlboro", UN, "Cigarrillos sueltos"), ("Cigarrillo suelto Lucky Strike", UN, "Cigarrillos sueltos"),
    ("Cigarrillo suelto Boston", UN, "Cigarrillos sueltos"), ("Cigarrillo suelto Mustang", UN, "Cigarrillos sueltos"),
    ("Cigarrillo suelto Pielroja", UN, "Cigarrillos sueltos"),
    ("Dulce suelto", UN, "Mecato suelto"), ("Chicle suelto", UN, "Mecato suelto"), ("Bombón suelto", UN, "Mecato suelto"),
    ("Galleta suelta", UN, "Mecato suelto"), ("Bocadillo veleño (unidad)", UN, "Mecato suelto"), ("Maní a granel", LB, "Mecato suelto"),
    ("Bolsa de hielo", UN, "Otros sueltos"), ("Hielo en cubos (bolsa)", UN, "Otros sueltos"), ("Bolsa plástica (impuesto)", UN, "Otros sueltos"),
    ("Desechable vaso", UN, "Otros sueltos"), ("Desechable plato", UN, "Otros sueltos"), ("Vela (unidad)", UN, "Otros sueltos"),
    ("Fósforos (caja)", UN, "Otros sueltos"), ("Pila AA (unidad)", UN, "Otros sueltos"),
]

out = []
for p in LICORES:
    out.append({**p, "codigo": "", "tipo": "Pendiente por escanear", "fuente": "Lista armada a mano"})
n = 1001
for nombre, unidad, cat in FRUVER:
    out.append({"codigo": str(n), "tipo": "Código interno (PLU)", "nombre": nombre, "marca": "", "cantidad": "",
                "categoria": cat, "unidad": unidad, "fuente": "Lista armada a mano"}); n += 1
n = 2001
for nombre, cat in CARNES:
    out.append({"codigo": str(n), "tipo": "Código interno (PLU)", "nombre": nombre, "marca": "", "cantidad": "",
                "categoria": f"Carnes: {cat}", "unidad": LB, "fuente": "Lista armada a mano"}); n += 1
n = 3001
for nombre, unidad, cat in SUELTOS:
    out.append({"codigo": str(n), "tipo": "Código interno (PLU)", "nombre": nombre, "marca": "", "cantidad": "",
                "categoria": cat, "unidad": unidad, "fuente": "Lista armada a mano"}); n += 1
json.dump(out, open(sys.argv[1], "w", encoding="utf-8"), ensure_ascii=False, indent=0)
print("licores", len(LICORES), "fruver", len(FRUVER), "carnes", len(CARNES), "sueltos", len(SUELTOS))
