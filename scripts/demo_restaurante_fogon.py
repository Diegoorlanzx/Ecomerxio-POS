"""
Restaurante de muestra para enseñarle Ecomerxio POS a un prospecto: "Restaurante El Fogón".

Crea la tienda (perfil RESTAURANTE), una carta colombiana con recetas que descuentan ingredientes, modificadores,
cocina/bar, 12 mesas en Salón y Terraza, propina sugerida, mesero/cocina/cajera, ~30 días de ventas (para que el
tablero, la analítica y la rentabilidad tengan datos) y, al final, mesas ocupadas con pedidos en cocina.

Uso:
    python -I scripts/demo_restaurante_fogon.py URL_API CORREO_DUEÑO
La contraseña se pide por teclado (o en la variable DEMO_PASSWORD) y sirve para el dueño y los empleados.
Si la tienda ya existe (mismo correo) no la vuelve a crear ni repite el historial.
"""
import getpass
import json
import os
import random
import sys
import time
import urllib.error
import urllib.request
import uuid
from datetime import date, datetime, timedelta, timezone

BASE = sys.argv[1].rstrip("/") if len(sys.argv) > 1 else "http://localhost:8090/api"
EMAIL = sys.argv[2] if len(sys.argv) > 2 else "dueno@elfogon-demo.test"
def ask_password():
    if os.environ.get("DEMO_PASSWORD"):
        return os.environ["DEMO_PASSWORD"]
    if "--ventana" in sys.argv:  # ventanita de Windows (cuando la terminal no deja escribir)
        import tkinter
        from tkinter import simpledialog
        root = tkinter.Tk()
        root.withdraw()
        root.attributes("-topmost", True)
        pw = simpledialog.askstring("Ecomerxio POS - demo", f"Contraseña para {EMAIL}\n(mínimo 8 caracteres):", show="•", parent=root)
        root.destroy()
        if not pw:
            sys.exit("Cancelado: no se escribió contraseña.")
        return pw
    return getpass.getpass(f"Contraseña para {EMAIL} (mín. 8): ")


PASSWORD = ask_password()
DAYS = int(os.environ.get("DEMO_DIAS", "30"))
COL = timezone(timedelta(hours=-5))
rnd = random.Random(2026)


def call(method, path, body=None, token=None, ok=False):
    headers = {"Content-Type": "application/json", "User-Agent": "ecomerxio-pos-demo"}
    if token:
        headers["Authorization"] = "Bearer " + token
    data = json.dumps(body).encode() if body is not None else None
    for attempt in range(4):
        req = urllib.request.Request(BASE + path, method=method, headers=headers, data=data)
        try:
            with urllib.request.urlopen(req, timeout=60) as r:
                raw = r.read()
                return json.loads(raw) if raw else None
        except urllib.error.HTTPError as e:
            msg = e.read().decode(errors="replace")[:400]
            if e.code == 429 or e.code >= 502:
                time.sleep(3 + attempt * 5)
                continue
            if ok:
                return {"_error": e.code, "msg": msg}
            sys.exit(f"Error {e.code} en {method} {path}: {msg}")
        except urllib.error.URLError:
            time.sleep(3 + attempt * 5)
    sys.exit(f"Sin respuesta en {method} {path}")


def step(t):
    print("•", t, flush=True)


# clave: (nombre, categoría, precio, costo, unidad, stock inicial, controla stock)
INGREDIENTS = {
    "res": ("Carne de res", "Ingredientes", 0, 26000, "KILOGRAMO", 60),
    "cerdo": ("Chicharrón de cerdo", "Ingredientes", 0, 18000, "KILOGRAMO", 40),
    "pollo": ("Pechuga de pollo", "Ingredientes", 0, 16000, "KILOGRAMO", 40),
    "mojarra": ("Mojarra fresca", "Ingredientes", 0, 9500, "UNIDAD", 90),
    "gallina": ("Gallina criolla (presa)", "Ingredientes", 0, 5200, "UNIDAD", 160),
    "papa": ("Papa pastusa", "Ingredientes", 0, 2400, "KILOGRAMO", 120),
    "arroz": ("Arroz", "Ingredientes", 0, 4200, "KILOGRAMO", 80),
    "frijol": ("Fríjol cargamanto", "Ingredientes", 0, 9800, "KILOGRAMO", 40),
    "platano": ("Plátano verde", "Ingredientes", 0, 900, "UNIDAD", 400),
    "pan": ("Pan de hamburguesa", "Ingredientes", 0, 700, "UNIDAD", 250),
}
# Bebidas embotelladas: se compran y se cuentan.
BOTTLED = {
    "gaseosa": ("Gaseosa 400 ml", "Bebidas", 4500, 2100, 260),
    "cerveza": ("Cerveza nacional", "Bebidas", 6500, 3100, 420),
    "agua": ("Agua 600 ml", "Bebidas", 3500, 1300, 200),
}
# Preparados sin receta cargada (no controlan stock): precio, costo estimado.
PREPARED = {
    "empanadas": ("Empanadas de pipián (3)", "Entradas", 9000, 2800),
    "patacon": ("Patacón con hogao", "Entradas", 12000, 3600),
    "chicharron": ("Chicharrón con arepa", "Entradas", 14000, 0),
    "limonada": ("Limonada de coco", "Bebidas", 9500, 2600),
    "jugo_agua": ("Jugo natural en agua", "Bebidas", 6000, 1800),
    "jugo_leche": ("Jugo natural en leche", "Bebidas", 7500, 2300),
    "tinto": ("Tinto", "Bebidas", 2500, 500),
    "tres_leches": ("Torta tres leches", "Postres", 8500, 2700),
    "brownie": ("Brownie con helado", "Postres", 11000, 3500),
    "menu_dia": ("Almuerzo ejecutivo del día", "Menú del día", 18000, 7200),
}
# Platos con receta (descuentan ingredientes): precio, [(ingrediente, cantidad, % merma)]
DISHES = {
    "bandeja": ("Bandeja paisa", "Platos fuertes", 34000,
                [("res", 0.15, 8), ("cerdo", 0.12, 10), ("frijol", 0.12, 0), ("arroz", 0.12, 0), ("platano", 1, 0)]),
    "churrasco": ("Churrasco 300 g", "Platos fuertes", 42000, [("res", 0.30, 10), ("papa", 0.25, 15)]),
    "hamburguesa": ("Hamburguesa El Fogón", "Platos fuertes", 26000, [("res", 0.16, 10), ("pan", 1, 0), ("papa", 0.2, 15)]),
    "pechuga": ("Pechuga a la plancha", "Platos fuertes", 28000, [("pollo", 0.25, 8), ("arroz", 0.12, 0), ("papa", 0.15, 15)]),
    "mojarra": ("Mojarra frita", "Platos fuertes", 36000, [("mojarra", 1, 0), ("platano", 1, 0), ("arroz", 0.12, 0)]),
    "ajiaco": ("Ajiaco santafereño", "Sopas", 27000, [("pollo", 0.12, 8), ("papa", 0.35, 15), ("arroz", 0.1, 0)]),
    "sancocho": ("Sancocho de gallina", "Sopas", 26000, [("gallina", 1, 0), ("papa", 0.25, 15), ("platano", 1, 0)]),
}
# Popularidad relativa para el historial.
POP = {"menu_dia": 30, "bandeja": 16, "hamburguesa": 14, "churrasco": 8, "pechuga": 9, "mojarra": 7, "ajiaco": 8,
       "sancocho": 6, "empanadas": 10, "patacon": 6, "chicharron": 4, "tres_leches": 5, "brownie": 4}
DRINKS_POP = {"gaseosa": 14, "cerveza": 12, "agua": 5, "limonada": 12, "jugo_agua": 8, "jugo_leche": 6, "tinto": 5}
MAINS = ["menu_dia", "bandeja", "hamburguesa", "churrasco", "pechuga", "mojarra", "ajiaco", "sancocho"]
STARTERS = ["empanadas", "patacon", "chicharron"]
DESSERTS = ["tres_leches", "brownie"]


def main():
    tok = None
    r = call("POST", "/auth/login", {"email": EMAIL, "password": PASSWORD}, ok=True)
    new = "_error" in r
    if new:
        r = call("POST", "/auth/register", {"storeName": "Restaurante El Fogón", "ownerName": "Carlos Mendoza",
                                            "email": EMAIL, "password": PASSWORD, "businessType": "RESTAURANTE", "plan": "PRO",
                                            "acceptTerms": True, "acceptPrivacy": True})
        step("Restaurante registrado")
    tok = r["token"]
    if not new and "--forzar" not in sys.argv:
        sys.exit("Esa tienda ya existe: no se repite nada (usa --forzar para completar lo que falte).")

    call("PUT", "/settings/pos/modules", {"businessType": "RESTAURANTE",
                                          "modules": ["RESTAURANTE", "CUENTAS_ABIERTAS", "COMBOS", "COMPRAS"]}, tok)
    pm = call("GET", "/settings/pos", token=tok, ok=True)
    if pm and "_error" not in pm and "paymentMethods" in pm:
        pm["paymentMethods"] = ["EFECTIVO", "NEQUI", "DAVIPLATA", "BREB", "TARJETA"]
        call("PUT", "/settings/pos", pm, tok, ok=True)
    call("PUT", "/restaurant/settings", {"tipsEnabled": True, "tipSuggestedPct": 10}, tok)

    step("Carta, recetas y estaciones de cocina/bar")
    cats = {c["name"]: c["id"] for c in call("GET", "/categories", token=tok)}
    for name in ["Menú del día", "Entradas", "Platos fuertes", "Sopas", "Bebidas", "Postres", "Ingredientes"]:
        if name not in cats:
            cats[name] = call("POST", "/categories", {"name": name}, tok)["id"]
    call("PUT", "/restaurant/stations", {"categories": {str(cats[c]): ("BAR" if c == "Bebidas" else "COCINA")
                                                        for c in ["Menú del día", "Entradas", "Platos fuertes", "Sopas", "Postres", "Bebidas"]}}, tok)

    existing = {p["name"]: p for p in call("GET", "/products?size=500", token=tok)["items"]}

    def product(name, cat, price, cost, unit="UNIDAD", stock=0, track=True, fav=False):
        if name in existing:
            return existing[name]
        p = call("POST", "/products", {"name": name, "unit": unit, "categoryId": cats[cat], "cost": cost, "initialStock": stock,
                                       "trackStock": track, "favorite": fav, "taxRate": 0, "stockMin": round(stock * 0.2) if track else None,
                                       "presentations": [{"name": "Kilo" if unit == "KILOGRAMO" else "Unidad", "factor": 1,
                                                          "price": price, "isBase": True}]}, tok)
        existing[name] = p
        return p

    prod = {}
    for k, (n, c, pr, cost, unit, st) in INGREDIENTS.items():
        prod["i_" + k] = product(n, c, pr or cost, cost, unit, st)
    for k, (n, c, pr, cost, st) in BOTTLED.items():
        prod[k] = product(n, c, pr, cost, "UNIDAD", st, fav=k in ("gaseosa", "cerveza"))
    for k, (n, c, pr, cost) in PREPARED.items():
        prod[k] = product(n, c, pr, cost, track=False, fav=k in ("menu_dia", "limonada", "empanadas"))
    for k, (n, c, pr, recipe) in DISHES.items():
        p = product(n, c, pr, 0, track=False, fav=k in ("bandeja", "hamburguesa"))
        if p.get("productType") != "COMBO":
            call("PUT", f"/products/{p['id']}/components", {"components": [
                {"productId": prod["i_" + i]["id"], "quantity": q, **({"wastePct": w} if w else {})} for i, q, w in recipe]}, tok)
        prod[k] = p
    base = {k: next(x["id"] for x in p["presentations"] if x["isBase"]) for k, p in prod.items()}
    price = {**{k: v[2] for k, v in BOTTLED.items()}, **{k: v[2] for k, v in PREPARED.items()}, **{k: v[2] for k, v in DISHES.items()}}

    step("Modificadores (término, adiciones, bebida del almuerzo)")
    groups = {g["name"] for g in call("GET", "/restaurant/modifiers", token=tok)}
    mods = [
        ("Término de la carne", 1, 1, ["churrasco", "hamburguesa", "bandeja"],
         [{"name": "Término medio"}, {"name": "Tres cuartos"}, {"name": "Bien asada"}]),
        ("Adiciones", 0, 3, ["hamburguesa", "churrasco"],
         [{"name": "Extra queso", "price": 3000}, {"name": "Tocineta", "price": 4000}, {"name": "Huevo frito", "price": 2500},
          {"name": "Sin cebolla"}]),
        ("Acompañante", 1, 1, ["churrasco", "pechuga", "mojarra"],
         [{"name": "Papa a la francesa"}, {"name": "Patacón"}, {"name": "Arroz con ensalada"}]),
        ("Bebida del almuerzo", 1, 1, ["menu_dia"],
         [{"name": "Jugo del día"}, {"name": "Gaseosa 400 ml", "productId": prod["gaseosa"]["id"], "productQty": 1},
          {"name": "Limonada de coco", "price": 3000}]),
        ("Preparación del jugo", 0, 1, ["jugo_agua", "jugo_leche"],
         [{"name": "Sin azúcar"}, {"name": "Poco hielo"}]),
    ]
    for name, mn, mx, keys, opts in mods:
        if name not in groups:
            call("POST", "/restaurant/modifiers", {"name": name, "minSelect": mn, "maxSelect": mx,
                                                   "productIds": [prod[k]["id"] for k in keys], "options": opts}, tok)

    step("Mesas en Salón y Terraza")
    floor = call("GET", "/restaurant/floor", token=tok)
    if not floor["areas"]:
        salon = call("POST", "/restaurant/areas", {"name": "Salón"}, tok)["id"]
        terraza = call("POST", "/restaurant/areas", {"name": "Terraza"}, tok)["id"]
        for i in range(1, 13):
            call("POST", "/restaurant/tables", {"name": f"Mesa {i}", "seats": 2 if i in (1, 2) else (6 if i in (8, 12) else 4),
                                                "areaId": salon if i <= 8 else terraza, "sortOrder": i}, tok)

    step("Equipo: mesero, cocina y cajera")
    roles = {x.get("systemCode"): x["id"] for x in call("GET", "/roles", token=tok)}
    users = {u["email"] for u in call("GET", "/users", token=tok)}
    domain = EMAIL.split("@", 1)[1]
    team = [("Juan Pérez (mesero)", "mesero@" + domain, "MESERO"), ("Rosa Gómez (cocina)", "cocina@" + domain, "COCINA"),
            ("Laura Díaz (caja)", "caja@" + domain, "CAJERO")]
    for name, email, code in team:
        if email not in users and code in roles:
            call("POST", "/users", {"fullName": name, "email": email, "password": PASSWORD, "roleIds": [roles[code]]}, tok, ok=True)
    print("   roles disponibles:", ", ".join(sorted(c for c in roles if c)))

    if new or "--historial" in sys.argv:
        history(tok, base, price)

    step("Turno de hoy y mesas ocupadas")
    if not call("GET", "/shifts/current", token=tok):
        reg = call("GET", "/registers", token=tok)[0]["id"]
        call("POST", "/shifts/open", {"registerId": reg, "openingCash": 150000}, tok)
    tables = {t["name"]: t for t in call("GET", "/restaurant/floor", token=tok)["tables"]}
    mg = {g["name"]: g for g in call("GET", "/restaurant/modifiers", token=tok)}

    def opt(group, name):
        return next(o["id"] for o in mg[group]["options"] if o["name"] == name)

    live = [
        ("Mesa 3", 4, [("bandeja", 2, [opt("Término de la carne", "Tres cuartos")]), ("ajiaco", 1, []),
                       ("hamburguesa", 1, [opt("Término de la carne", "Término medio"), opt("Adiciones", "Tocineta")]),
                       ("limonada", 2, []), ("cerveza", 2, [])], "send"),
        ("Mesa 5", 2, [("menu_dia", 2, [opt("Bebida del almuerzo", "Jugo del día")]), ("empanadas", 1, [])], "send"),
        ("Mesa 9", 6, [("churrasco", 2, [opt("Término de la carne", "Término medio"), opt("Acompañante", "Papa a la francesa")]),
                       ("mojarra", 1, [opt("Acompañante", "Patacón")]), ("patacon", 2, []), ("cerveza", 4, []), ("gaseosa", 2, [])], "prebill"),
    ]
    for tname, guests, dishes, action in live:
        t = tables.get(tname)
        if not t or t.get("accounts"):
            continue
        acc = call("POST", f"/restaurant/tables/{t['id']}/open", {"guests": guests}, tok, ok=True)
        if "_error" in acc:
            print("   no se pudo abrir", tname, acc)
            continue
        for k, q, m in dishes:
            call("POST", f"/restaurant/accounts/{acc['id']}/dishes", {"presentationId": base[k], "quantity": q, "modifierIds": m}, tok, ok=True)
        call("POST", f"/restaurant/accounts/{acc['id']}/send", {}, tok, ok=True)
        if action == "prebill":
            call("POST", f"/restaurant/accounts/{acc['id']}/prebill", {}, tok, ok=True)
    print(f"\nListo. Entra en https://pos.ecomerxio.com con {EMAIL} (mesero@, cocina@ y caja@{domain} usan la misma contraseña).")


def history(tok, base, price):
    today = datetime.now(COL).date()
    plan = []
    for back in range(DAYS, 0, -1):
        d = today - timedelta(days=back)
        wd = d.weekday()  # 0 = lunes
        factor = {0: 0.7, 1: 0.8, 2: 0.85, 3: 0.95, 4: 1.25, 5: 1.45, 6: 1.3}[wd]
        for service, (h0, h1, n) in {"almuerzo": (12, 15, 15), "cena": (18, 21, 9)}.items():
            for _ in range(max(3, round(n * factor * rnd.uniform(0.8, 1.2)))):
                people = rnd.choices([1, 2, 3, 4, 5, 6], [20, 35, 15, 18, 6, 6])[0]
                lines = {}
                for _p in range(people):
                    mains = MAINS if service == "cena" else MAINS
                    w = [POP[m] * (0.3 if (m == "menu_dia" and (service == "cena" or wd >= 5)) else 1) for m in mains]
                    m = rnd.choices(mains, w)[0]
                    lines[m] = lines.get(m, 0) + 1
                    if m != "menu_dia":
                        dk = rnd.choices(list(DRINKS_POP), list(DRINKS_POP.values()))[0]
                        lines[dk] = lines.get(dk, 0) + (2 if dk == "cerveza" and service == "cena" and rnd.random() < 0.4 else 1)
                if rnd.random() < 0.35:
                    s = rnd.choices(STARTERS, [POP[x] for x in STARTERS])[0]
                    lines[s] = lines.get(s, 0) + 1
                if rnd.random() < 0.22:
                    s = rnd.choice(DESSERTS)
                    lines[s] = lines.get(s, 0) + 1
                method = rnd.choices(["EFECTIVO", "NEQUI", "TARJETA", "DAVIPLATA", "BREB"], [42, 25, 22, 6, 5])[0]
                plan.append((d, rnd.randint(h0, h1 - 1) if h1 > h0 else h0, rnd.randint(0, 59), list(lines.items()), method))
    step(f"Historial de {DAYS} días ({len(plan)} ventas, toma unos minutos)")
    reg = call("GET", "/registers", token=tok)[0]["id"]
    shift = call("GET", "/shifts/current", token=tok) or call("POST", "/shifts/open", {"registerId": reg, "openingCash": 150000}, tok)
    for n, (d, h, mi, lines, method) in enumerate(sorted(plan, key=lambda x: (x[0], x[1], x[2]))):
        total = sum(price[k] * q for k, q in lines)
        at = datetime(d.year, d.month, d.day, h, mi, tzinfo=COL).astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        body = {"clientRef": str(uuid.uuid4()), "offline": True, "offlineShiftId": shift["id"], "offlineCreatedAt": at,
                "lines": [{"presentationId": base[k], "quantity": q} for k, q in lines]}
        if method == "EFECTIVO":
            body["payments"] = [{"method": "EFECTIVO", "amount": total if rnd.random() < 0.4 else ((total // 10000) + 1) * 10000}]
        else:
            body["payments"] = [{"method": method, "amount": total, "reference": "R" + str(rnd.randint(10000000, 99999999))}]
        r = call("POST", "/pos/sales", body, tok, ok=True)
        if "_error" in r and n < 3:
            sys.exit(f"Falla la venta del historial: {r}")
        if n % 100 == 0:
            print(f"   {n}/{len(plan)}", flush=True)
    # Pagos digitales viejos ya verificados y turno del historial cerrado con lo esperado.
    for p in call("GET", "/payments?status=PENDIENTE", token=tok, ok=True) or []:
        if isinstance(p, dict) and p.get("createdAt", "")[:10] < str(today - timedelta(days=1)):
            call("POST", f"/payments/{p['id']}/confirm", {"note": "Visto en el extracto"}, tok, ok=True)
    s = call("GET", "/shifts/current", token=tok)
    call("POST", f"/shifts/{s['id']}/close", {"countedCash": round(s["expectedCash"])}, tok, ok=True)
    # El historial gasta los ingredientes de las recetas: se reponen para que los platos no queden "Agotado".
    names = {**{v[0]: v[5] for v in INGREDIENTS.values()}, **{v[0]: v[4] for v in BOTTLED.values()}}
    for p in call("GET", "/products?size=500", token=tok)["items"]:
        if p["name"] in names:
            call("POST", "/inventory/adjust", {"productId": p["id"], "mode": "CONTEO", "quantity": names[p["name"]],
                                               "reason": "Reposición de la demo"}, tok, ok=True)
    ing = [p["id"] for p in call("GET", "/products?size=500", token=tok)["items"] if p["name"] in {v[0] for v in INGREDIENTS.values()}]
    call("PUT", "/online-store/products", [{"productId": i, "visible": False, "clearOnlinePrice": False} for i in ing], tok, ok=True)


if __name__ == "__main__":
    main()
