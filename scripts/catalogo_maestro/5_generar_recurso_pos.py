"""Convierte la base armada (paso 4) en el archivo que carga el POS al arrancar.

Uso:  python -I 5_generar_recurso_pos.py base_tienda_de_barrio_colombia.csv VERSION
Escribe backend/src/main/resources/master-catalog/catalogo_maestro.csv (separador ';', UTF-8).
La primera línea es "#version=N": el POS solo vuelve a cargar el archivo si N es mayor que la versión ya cargada.
Sube VERSION cada vez que regeneres el archivo (Fase 6: actualización mensual).
"""
import csv, re, sys, unicodedata
from pathlib import Path

ENTRADA, VERSION = sys.argv[1], int(sys.argv[2])
SALIDA = Path(__file__).resolve().parents[2] / "backend/src/main/resources/master-catalog/catalogo_maestro.csv"

TIPO = {"Código de barras real": "REAL", "Pendiente por escanear": "PENDIENTE", "Código interno (PLU)": "INTERNO"}
UNIDAD = {"Unidad": "UNIDAD", "Libra": "LIBRA", "Atado": "UNIDAD", "Kilo": "KILOGRAMO"}
FUENTE = {"Open Food Facts": "OFF", "Open Beauty Facts": "OBF", "Open Products Facts": "OPF", "Lista armada a mano": "MANUAL"}
PEQUEÑAS = {"de", "del", "la", "las", "el", "los", "en", "con", "y", "a", "al", "para", "sin", "x"}


def plano(s):
    return "".join(c for c in unicodedata.normalize("NFD", s.lower()) if unicodedata.category(c) != "Mn")


def bonito(nombre):
    """'cerveza bahía lager' → 'Cerveza Bahía Lager'; 'ATUN LOMO AGUA' → 'Atun Lomo Agua'. Lo que ya viene mezclado se deja."""
    if nombre != nombre.lower() and nombre != nombre.upper():
        return nombre
    palabras = nombre.lower().split()
    return " ".join(p if (i and p in PEQUEÑAS) else p[:1].upper() + p[1:] for i, p in enumerate(palabras))


def nombre_completo(nombre, marca, cantidad):
    """Nombre para la caja: nombre + marca (si no está) + presentación (si no está)."""
    n = bonito(re.sub(r"\s+", " ", nombre).strip())
    if marca and plano(marca) not in plano(n):
        n += " " + marca
    if cantidad:
        num = re.findall(r"\d+", cantidad)
        if not num or not all(x in n for x in num):
            n += " " + cantidad
    return n[:160]


filas = list(csv.DictReader(open(ENTRADA, encoding="utf-8-sig"), delimiter=";"))
with open(SALIDA, "w", encoding="utf-8", newline="") as fh:
    fh.write(f"#version={VERSION}\n")
    w = csv.writer(fh, delimiter=";")
    w.writerow(["codigo", "tipo", "nombre", "nombre_completo", "marca", "presentacion", "unidad", "categoria", "fuente"])
    for f in filas:
        tipo = TIPO[f["Tipo de código"]]
        marca = (f["Marca"] or "").strip()[:100]
        cant = (f["Presentación"] or "").strip()[:60]
        nombre = re.sub(r"\s+", " ", f["Nombre"]).strip()[:200]
        w.writerow([f["Código"].strip(), tipo, nombre, nombre_completo(nombre, marca, cant), marca, cant,
                    UNIDAD.get(f["Unidad de venta"], "UNIDAD"), f["Categoría"].strip()[:80], FUENTE.get(f["Fuente"], "MANUAL")])
print("filas", len(filas), "->", SALIDA)
