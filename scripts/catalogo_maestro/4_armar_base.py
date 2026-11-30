import json, sys, re, csv
from openpyxl import Workbook
from openpyxl.styles import Font, PatternFill, Alignment
from openpyxl.worksheet.table import Table, TableStyleInfo

ENTRADA, ASEO, MANUAL, XLSX, CSV = sys.argv[1:6]
datos = json.load(open(ENTRADA, encoding="utf-8"))
aseo = json.load(open(ASEO, encoding="utf-8"))
manual = json.load(open(MANUAL, encoding="utf-8"))

# (palabras clave en las categorías de OFF, categoría de abarrotes) — el orden importa
MAPA = [
    (["alcoholic", "beers", "wines", "spirits", "liqueurs"], "Licores y cervezas"),
    (["coffee", "teas", "herbal-teas", "infusions", "cocoa-and-chocolate-powders", "hot-beverages"], "Café, té y chocolate de mesa"),
    (["waters"], "Aguas"),
    (["sodas", "carbonated", "energy-drinks", "juices", "nectars", "fruit-based-beverages", "plant-milks", "iced-teas", "sports-drinks", "beverages"], "Bebidas y jugos"),
    (["yogurts", "cheeses", "milks", "dairies", "dairy", "butters", "creams", "fermented-milk"], "Lácteos"),
    (["eggs"], "Huevos"),
    (["meats", "sausages", "hams", "processed-meat", "poultry"], "Carnes y embutidos"),
    (["fishes", "seafood", "tunas", "sardines"], "Atún y enlatados de mar"),
    (["chocolate-candies", "chocolates", "candies", "confectioneries", "chewing-gum", "gummies", "lollipops"], "Dulces y chocolatinas"),
    (["chips", "crisps", "salty-snacks", "popcorn", "appetizers", "nuts"], "Pasabocas"),
    (["biscuits", "cookies", "crackers", "wafers", "cakes", "pastries"], "Galletas y ponqués"),
    (["breads", "bakery"], "Panadería y arepas"),
    (["breakfast-cereals", "cereal-bars", "granolas", "mueslis", "oat"], "Cereales y avenas"),
    (["pastas", "noodles"], "Pastas"),
    (["rices"], "Arroz"),
    (["legumes", "beans", "lentils", "chickpeas", "peas"], "Granos"),
    (["flours", "arepas", "corn-meal", "baking"], "Harinas"),
    (["sugars", "sweeteners", "panela", "honeys"], "Azúcar, panela y endulzantes"),
    (["fats", "vegetable-oils", "oils", "margarines"], "Aceites y grasas"),
    (["sauces", "condiments", "mayonnaises", "ketchup", "mustards", "dressings", "vinegars", "seasonings", "spices", "salts", "stocks", "bouillon"], "Salsas, condimentos y caldos"),
    (["soups"], "Sopas y cremas"),
    (["spreads", "jams", "sweet-spreads", "peanut-butters", "dulce-de-leche", "arequipe"], "Untables y mermeladas"),
    (["desserts", "gelatin", "puddings", "ice-creams", "frozen-desserts"], "Postres y helados"),
    (["canned", "preserves"], "Enlatados y conservas"),
    (["baby-foods", "infant"], "Alimentos para bebé"),
    (["dietary-supplements", "protein"], "Suplementos"),
    (["fruits", "vegetables", "plant-based"], "Frutas, verduras y otros vegetales"),
    (["frozen"], "Congelados"),
    (["snacks"], "Pasabocas"),
]

GENERICAS = {"plant-based-foods-and-beverages", "plant-based-foods", "plant-based-beverages", "foods", "groceries", "null"}

NOMBRE = [
    (["cerveza", "aguardiente", "ron ", "vino", "whisky", "vodka", "tequila"], "Licores y cervezas"),
    (["café", "cafe ", "tinto", " té ", "aromática", "aromatica", "chocolate de mesa", "milo", "chocolisto"], "Café, té y chocolate de mesa"),
    (["agua "], "Aguas"),
    (["gaseosa", "jugo", "néctar", "nectar", "refresco", "bebida", "soda", "energizante", "hit ", "pony", "malta", "kola", "cola "], "Bebidas y jugos"),
    (["yogur", "kumis", "queso", "leche", "kéfir", "kefir", "mantequilla", "crema de leche", "avena líquida"], "Lácteos"),
    (["huevo"], "Huevos"),
    (["salchicha", "jamón", "jamon", "chorizo", "mortadela", "salchichón", "pollo", "carne"], "Carnes y embutidos"),
    (["atún", "atun", "sardina", "salmón", "pescado", "tuna", "tuna ", "mariscos", "camarón"], "Atún y enlatados de mar"),
    (["chocolatina", "chocolate", "bombón", "bombon", "chicle", "gomita", "caramelo", "dulce", "masmelo", "barrilete", "trululu"], "Dulces y chocolatinas"),
    (["papas", "papa ", "chito", "doritos", "detodito", "maní", "mani ", "rosquita", "pasabocas", "tostacos", "platanito", "crispeta", "maíz pira"], "Pasabocas"),
    (["galleta", "ponqué", "ponque", "wafer", "brownie", "tostada", "saltín", "saltin", "festival", "ducales"], "Galletas y ponqués"),
    (["pan ", "pan.", "tajado", "mogolla", "arepa"], "Panadería y arepas"),
    (["cereal", "granola", "avena", "corn flakes", "zucaritas", "chocapic"], "Cereales y avenas"),
    (["pasta", "spaghetti", "espagueti", "fideo", "macarr", "tallarín"], "Pastas"),
    (["arroz"], "Arroz"),
    (["frijol", "fríjol", "lenteja", "garbanzo", "arveja"], "Granos"),
    (["harina", "maizena", "fécula"], "Harinas"),
    (["azúcar", "azucar", "panela", "endulzante", "stevia", "miel"], "Azúcar, panela y endulzantes"),
    (["aceite", "margarina", "manteca"], "Aceites y grasas"),
    (["salsa", "mayonesa", "ketchup", "mostaza", "vinagre", "sal ", "condimento", "sazón", "sazonador", "caldo", "cubo", "adobo", "comino", "pimienta"], "Salsas, condimentos y caldos"),
    (["sopa", "crema de "], "Sopas y cremas"),
    (["mermelada", "arequipe", "nutella", "untable", "bocadillo", "mantequilla de maní"], "Untables y mermeladas"),
    (["gelatina", "helado", "postre", "pudín"], "Postres y helados"),
    (["proteína", "proteina", "whey", "suplemento", "glucerna", "ensure"], "Suplementos"),
    (["shampoo", "champú", "jabón", "jabon", "crema dental", "desodorante", "detergente", "suavizante", "tratamiento capilar", "acondicionador", "papel higiénico", "toalla", "pañal"], "Aseo personal: Otros"),
]

def por_nombre(nombre, excluir=()):
    """Categoría por la palabra que aparece PRIMERO en el nombre: en español el producto va adelante
    ("Atún en agua" es atún, no agua; "Salchicha BBQ ron" es salchicha). Devuelve (posición, categoría)."""
    n = nombre.lower()
    mejor = None
    for claves, cat in NOMBRE:
        if cat in excluir:
            continue
        for k in claves:
            m = re.search(r"(?<!\w)" + re.escape(k.strip()) + (r"(?!\w)" if len(k.strip()) <= 4 else ""), n)
            if m and (mejor is None or m.start() < mejor[0]):
                mejor = (m.start(), cat)
    return mejor

def categoria(tags, nombre=""):
    primero = por_nombre(nombre)
    if primero and primero[0] == 0:          # el nombre empieza con el producto: manda sobre las etiquetas
        return primero[1]
    for tag in reversed(tags or []):          # la etiqueta más específica va al final
        tag = tag.split(":", 1)[-1].lower()
        if tag in GENERICAS:
            continue
        for claves, cat in MAPA:
            if any(k in tag for k in claves):
                return cat
    return primero[1] if primero else "Otros"

def tiene(texto, k):
    """Palabra o inicio de palabra: 'ron' no debe coincidir con 'chicharrón'; 'galleta' sí con 'galletas'."""
    k = k.strip()
    fin = r"(?!\w)" if len(k) <= 4 else ""
    return re.search(r"(?<!\w)" + re.escape(k) + fin, texto) is not None

COMIDA_CON_LICOR = ["ponqué", "ponque", "tajada", "salchicha", "salsa", "paleta", "yogur", "vinagre", "pollo", "chicharr",
                    "gomas", "turrón", "turron", "scone", "pasaboca", "maní", "mani", "café", "cafe", "chorizo", "vinag", "malta"]

CERVEZAS = ["club colombia", "aguila", "águila", "poker", "póker", "costeña", "pilsen", "cordilleras", "bbc", "budweiser",
            "heineken", "corona", "stella", "andina", "azteca", "cola & pola", "estrella galicia"]

def sin_licor(nombre):
    """Categoría por nombre ignorando la regla de licores (para 'salchicha BBQ ron', 'tajada de vino'...)."""
    m = por_nombre(nombre, excluir=("Licores y cervezas",))
    return m[1] if m else "Otros"

def licor(nombre, tags, cat):
    """Los licores van en subcategorías; la comida 'al vino' o 'con ron' no es licor."""
    n = nombre.lower()
    t = " ".join(tags or []).lower()
    if cat != "Licores y cervezas" and not (tiene(n, "cerveza") or tiene(n, "aguardiente") or tiene(n, "whisky")
                                           or tiene(n, "tequila") or tiene(n, "vodka") or tiene(n, "vino")):
        return cat
    if any(tiene(n, k) for k in COMIDA_CON_LICOR):
        return cat if cat != "Licores y cervezas" else sin_licor(nombre)
    if n.startswith("ron "):
        return "Licores: Rones"
    if "beer" in t or any(k in n for k in CERVEZAS) or tiene(n, "cerveza") or tiene(n, "pola") or tiene(n, "beer"):
        return "Licores: Cervezas"
    if "wine" in t or tiene(n, "vino") or "cabernet" in n or "merlot" in n or "sangr" in n:
        return "Licores: Vinos"
    if tiene(n, "aguardiente"):
        return "Licores: Aguardientes"
    if tiene(n, "ron") or "rum" in t:
        return "Licores: Rones"
    if "whisk" in n or "whisk" in t:
        return "Licores: Whisky"
    return "Licores: Vodka, tequila y otros"

ASEO_MAPA = [
    (["desodorante", "antitranspirante", "deodorant"], "Aseo personal: Desodorantes"),
    (["crema dental", "pasta dental", "toothpaste", "enjuague bucal", "cepillo dental", "colgate", "hilo dental"], "Aseo personal: Cuidado oral"),
    (["shampoo", "champú", "champu", "acondicionador", "conditioner", "tratamiento capilar", "mascarilla capilar", "gel para el cabello", "keratin", "alisado", "tinte"], "Aseo personal: Cabello"),
    (["jabón", "jabon", "soap", "gel de ducha", "body wash"], "Aseo personal: Jabones"),
    (["toalla higiénica", "toallas higiénicas", "protector diario", "tampón", "pañal", "pañitos", "toallitas", "wipes"], "Aseo personal: Higiene íntima y bebé"),
    (["afeitar", "máquina de afeitar", "cuchilla", "espuma de afeitar"], "Aseo personal: Afeitado"),
    (["papel higiénico", "servilleta"], "Aseo del hogar: Papeles"),
    (["detergente", "jabón en polvo", "suavizante", "blanqueador", "cloro", "lavaloza", "lava loza", "limpiador", "desengrasante",
      "ambientador", "insecticida", "limpia", "multiusos", "lavaplatos"], "Aseo del hogar: Limpieza"),
    (["protector solar", "bloqueador", "sunscreen", "fps", "spf"], "Cuidado de piel y belleza"),
]

def categoria_aseo(nombre, tags, fuente):
    n = (nombre + " " + " ".join(tags or [])).lower()
    for claves, cat in ASEO_MAPA:
        if any(k in n for k in claves):
            return cat
    return "Aseo del hogar: Otros" if fuente == "products" else "Cuidado de piel y belleza"

def marca(lista):
    if not lista:
        return ""
    m = lista[0] if isinstance(lista, list) else str(lista).split(",")[0]
    return m.replace("xx:", "").replace("-", " ").strip().title()

UNIDAD_GRANEL = re.compile(r"\b(libra|lb|kilo|kg)\b", re.I)

def limpio(t):
    return re.sub(r"\s+", " ", (t or "")).strip()

filas = []
vistos = set()
# 1) Comida y bebidas empacadas (Open Food Facts)
for p in datos:
    code = str(p.get("code", "")).strip()
    nombre = limpio(p.get("product_name_es") or p.get("product_name"))
    if not nombre or not re.fullmatch(r"\d{8}|\d{12,14}", code) or p.get("obsolete") or code in vistos:
        continue
    vistos.add(code)
    cat = licor(nombre, p.get("categories"), categoria(p.get("categories"), nombre))
    filas.append([code, "Código de barras real", nombre, marca(p.get("brands")), limpio(p.get("quantity")), "Unidad", cat,
                  "Open Food Facts", f"https://world.openfoodfacts.org/product/{code}"])
# 2) Aseo, cuidado personal y hogar (Open Beauty Facts / Open Products Facts)
for p in aseo:
    code = str(p.get("code") or "").strip()
    nombre = limpio(p.get("product_name_es") or p.get("product_name"))
    if not nombre or not re.fullmatch(r"\d{8}|\d{12,14}", code) or code in vistos:
        continue
    vistos.add(code)
    marca_txt = limpio(str(p.get("brands") or "").split(",")[0]).title()
    host = "openbeautyfacts" if p["_fuente"] == "beauty" else "openproductsfacts"
    filas.append([code, "Código de barras real", nombre, marca_txt, limpio(p.get("quantity")), "Unidad",
                  categoria_aseo(nombre, p.get("categories_tags"), p["_fuente"]),
                  "Open Beauty Facts" if host == "openbeautyfacts" else "Open Products Facts",
                  f"https://world.{host}.org/product/{code}"])
# 3) y 4) Licores (pendientes por escanear), fruver, carnes y sueltos (código interno)
for m in manual:
    cat = m["categoria"]
    if m["tipo"] == "Pendiente por escanear":
        cat = "Licores: " + cat
    filas.append([m["codigo"], m["tipo"], m["nombre"], m["marca"], m["cantidad"], m["unidad"], cat, m["fuente"], ""])

ORDEN_TIPO = {"Código de barras real": 0, "Pendiente por escanear": 1, "Código interno (PLU)": 2}
filas.sort(key=lambda f: (f[6], ORDEN_TIPO[f[1]], f[3].lower(), f[2].lower()))
ENC = ["Código", "Tipo de código", "Nombre", "Marca", "Presentación", "Unidad de venta", "Categoría", "Fuente", "Ficha del producto"]

AZUL = PatternFill("solid", fgColor="1F4E78")
wb = Workbook()
ws = wb.active
ws.title = "Productos"
ws.append(ENC)
for f in filas:
    ws.append(f)
amarillo = PatternFill("solid", fgColor="FFF2CC")
for row in ws.iter_rows(min_row=2):
    row[0].number_format = "@"
    if row[1].value == "Pendiente por escanear":
        row[0].fill = amarillo
for i, a in enumerate([16, 22, 50, 22, 16, 14, 34, 20, 50]):
    ws.column_dimensions[chr(65 + i)].width = a
ws.freeze_panes = "A2"
t = Table(displayName="Productos", ref=f"A1:I{len(filas) + 1}")
t.tableStyleInfo = TableStyleInfo(name="TableStyleMedium2", showRowStripes=True)
ws.add_table(t)

from collections import Counter
r = wb.create_sheet("Resumen")
r.append(["Tipo de código", "Productos"])
for k, v in sorted(Counter(f[1] for f in filas).items(), key=lambda x: ORDEN_TIPO[x[0]]):
    r.append([k, v])
r.append(["Total", len(filas)])
r.append([])
fila_cat = r.max_row + 1
r.append(["Categoría", "Productos"])
for c, n in sorted(Counter(f[6] for f in filas).items()):
    r.append([c, n])
for celda in list(r[1]) + list(r[fila_cat]):
    celda.font = Font(bold=True, color="FFFFFF"); celda.fill = AZUL
r.column_dimensions["A"].width = 42
r.column_dimensions["B"].width = 12

s = wb.create_sheet("Cómo usarla")
for linea in [
    "QUÉ SIGNIFICA CADA TIPO DE CÓDIGO",
    "• Código de barras real: el que viene impreso en el empaque. Al escanearlo, el POS reconoce el producto.",
    "• Pendiente por escanear (celda amarilla): licores y cervezas. No hay base abierta con sus códigos y NO se inventaron.",
    "  La primera vez que llegue la botella a la tienda, se escanea y se guarda el código. También sirve la lista del distribuidor.",
    "• Código interno (PLU): frutas, verduras, carnes y productos sueltos no traen código de barras.",
    "  Se buscan por este número corto en la caja o se programan en la báscula. 1001-1060 fruver, 2001-2033 carnes, 3001-3044 sueltos.",
    "",
    "ANTES DE USARLA",
    "• Ninguna fila trae precio: cada tienda pone el suyo.",
    "• La presentación (500 g, 1 L…) falta en muchos productos con código real. Revísala en los que vendas.",
    "• La categoría es aproximada. 'Otros' = productos sin datos suficientes para clasificarlos.",
    "• Las presentaciones de licores son las más comunes; revisa que coincidan con lo que vende tu distribuidor.",
    "• Aseo y belleza viene mucho de droguería (cremas, sérums); lo típico de tienda (desodorante en sobre, jabón) es menos.",
    "",
    "FUENTES Y LICENCIA",
    "• Open Food Facts, Open Beauty Facts y Open Products Facts (productos con país de venta = Colombia), descargados el 30 nov 2026.",
    "  Licencia Open Database License (ODbL): uso libre, también comercial, dando crédito a Open Food Facts; si se redistribuye",
    "  la base modificada, con la misma licencia.",
    "• Licores, fruver, carnes y sueltos: listas armadas a mano para tiendas de barrio en Colombia.",
]:
    s.append([linea])
s["A1"].font = s["A8"].font = s["A15"].font = Font(bold=True)
s.column_dimensions["A"].width = 130
wb.save(XLSX)

with open(CSV, "w", newline="", encoding="utf-8-sig") as fh:
    w = csv.writer(fh, delimiter=";")
    w.writerow(ENC)
    w.writerows(filas)
print("filas", len(filas))
