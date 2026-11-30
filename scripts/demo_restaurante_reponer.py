"""
Repone el inventario del "Restaurante El Fogón" (demo) y oculta los ingredientes en la tienda en línea.

El historial de ventas de demo_restaurante_fogon.py gasta los ingredientes de las recetas; sin ingredientes los platos
salen "Agotado" en la tienda en línea y la caja no deja venderlos. Se puede correr cada vez que la demo se quede corta.

Uso:
    python -I scripts/demo_restaurante_reponer.py URL_API CORREO_DUEÑO [--ventana]
"""
import json
import os
import sys
import time
import urllib.error
import urllib.request

sys.stdout.reconfigure(encoding="utf-8", errors="replace")
BASE = sys.argv[1].rstrip("/") if len(sys.argv) > 1 else "http://localhost:8090/api"
EMAIL = sys.argv[2] if len(sys.argv) > 2 else "dueno@elfogon-demo.test"

# Existencia a la que se deja cada producto controlado (la del arranque de la demo, con holgura).
TARGET = {
    "Carne de res": 80, "Chicharrón de cerdo": 50, "Pechuga de pollo": 50, "Mojarra fresca": 80, "Gallina criolla (presa)": 150,
    "Papa pastusa": 150, "Arroz": 100, "Fríjol cargamanto": 50, "Plátano verde": 400, "Pan de hamburguesa": 250,
    "Gaseosa 400 ml": 240, "Cerveza nacional": 360, "Agua 600 ml": 180,
}
INGREDIENTS = ["Carne de res", "Chicharrón de cerdo", "Pechuga de pollo", "Mojarra fresca", "Gallina criolla (presa)", "Papa pastusa",
               "Arroz", "Fríjol cargamanto", "Plátano verde", "Pan de hamburguesa"]


def ask_password():
    if os.environ.get("DEMO_PASSWORD"):
        return os.environ["DEMO_PASSWORD"]
    if "--ventana" in sys.argv:
        import tkinter
        from tkinter import simpledialog
        root = tkinter.Tk()
        root.withdraw()
        root.attributes("-topmost", True)
        pw = simpledialog.askstring("Ecomerxio POS - reponer demo", f"Contraseña de {EMAIL}:", show="•", parent=root)
        root.destroy()
        if not pw:
            sys.exit("Cancelado.")
        return pw
    import getpass
    return getpass.getpass(f"Contraseña de {EMAIL}: ")


def call(method, path, body=None, token=None):
    headers = {"Content-Type": "application/json", "User-Agent": "ecomerxio-pos-demo"}
    if token:
        headers["Authorization"] = "Bearer " + token
    data = json.dumps(body).encode() if body is not None else None
    for attempt in range(4):
        try:
            with urllib.request.urlopen(urllib.request.Request(BASE + path, method=method, headers=headers, data=data), timeout=90) as r:
                raw = r.read()
                return json.loads(raw) if raw else None
        except urllib.error.HTTPError as e:
            if e.code == 429 or e.code >= 502:
                time.sleep(3 + attempt * 5)
                continue
            return {"_error": e.code, "msg": e.read().decode(errors="replace")[:300]}
        except urllib.error.URLError:
            time.sleep(3 + attempt * 5)
    return {"_error": "sin respuesta"}


def main():
    login = call("POST", "/auth/login", {"email": EMAIL, "password": ask_password()})
    if "_error" in login:
        sys.exit(f"No se pudo entrar: {login}")
    tok = login["token"]
    products = {p["name"]: p for p in call("GET", "/products?size=500", token=tok)["items"]}

    print("• Inventario (antes → después)")
    for name, target in TARGET.items():
        p = products.get(name)
        if not p:
            print("   no existe:", name)
            continue
        r = call("POST", "/inventory/adjust", {"productId": p["id"], "mode": "CONTEO", "quantity": target,
                                                "reason": "Reposición de la demo (compra de la semana)"}, tok)
        print(f"   {name}: {p.get('stock')} → {target}" + (f"  ERROR {r}" if r and "_error" in r else ""), flush=True)

    print("• Ocultando ingredientes en la tienda en línea")
    r = call("PUT", "/online-store/products", [{"productId": products[n]["id"], "visible": False, "clearOnlinePrice": False}
                                                for n in INGREDIENTS if n in products], tok)
    print("  ", r)
    print("Listo.")


if __name__ == "__main__":
    main()
