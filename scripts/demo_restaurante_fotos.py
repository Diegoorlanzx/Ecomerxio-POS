"""
Pone foto a los productos del "Restaurante El Fogón" (demo_restaurante_fogon.py).

Las fotos salen de Wikimedia Commons (licencias libres CC/dominio público); se recortan cuadradas a 400 px.
Uso:
    python -I scripts/demo_restaurante_fotos.py URL_API CORREO_DUEÑO [--ventana]
La contraseña se pide por teclado, en una ventanita (--ventana) o en DEMO_PASSWORD.
Solo cambia la foto: el resto del producto se reenvía tal cual está.
"""
import base64
import io
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

from PIL import Image

sys.stdout.reconfigure(encoding="utf-8", errors="replace")

BASE = sys.argv[1].rstrip("/") if len(sys.argv) > 1 else "http://localhost:8090/api"
EMAIL = sys.argv[2] if len(sys.argv) > 2 else "dueno@elfogon-demo.test"

# Producto → miniatura de 400 px en Wikimedia Commons
PHOTOS = {
    "Empanadas de pipián (3)": "https://thumb.wikimedia.org/wikipedia/commons/thumb/5/5d/Empanada_colombiana.jpg/500px-Empanada_colombiana.jpg?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail",
    "Patacón con hogao": "https://thumb.wikimedia.org/wikipedia/commons/thumb/5/5c/Patacones_com_hogao_%283279045361%29.jpg/500px-Patacones_com_hogao_%283279045361%29.jpg?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail",
    "Chicharrón con arepa": "https://upload.wikimedia.org/wikipedia/commons/a/a2/Chicharron_paisa.jpg?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail_unscaled",
    "Limonada de coco": "https://thumb.wikimedia.org/wikipedia/commons/thumb/6/69/Limonada_de_coco.jpg/500px-Limonada_de_coco.jpg?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail",
    "Jugo natural en agua": "https://thumb.wikimedia.org/wikipedia/commons/thumb/0/0e/Jarra_de_jugo_de_maracuy%C3%A1_servido_en_La_Feirinha_de_Puerto_Iguaz%C3%BA.jpg/500px-Jarra_de_jugo_de_maracuy%C3%A1_servido_en_La_Feirinha_de_Puerto_Iguaz%C3%BA.jpg?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail",
    "Jugo natural en leche": "https://thumb.wikimedia.org/wikipedia/commons/thumb/1/18/Berry_milkshake.jpg/500px-Berry_milkshake.jpg?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail",
    "Tinto": "https://thumb.wikimedia.org/wikipedia/commons/thumb/4/45/A_small_cup_of_coffee.JPG/500px-A_small_cup_of_coffee.JPG?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail",
    "Torta tres leches": "https://thumb.wikimedia.org/wikipedia/commons/thumb/6/6a/Tres_leches_cake%2C_Germany.jpg/500px-Tres_leches_cake%2C_Germany.jpg?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail",
    "Brownie con helado": "https://thumb.wikimedia.org/wikipedia/commons/thumb/4/40/Brownie_and_Ice_Cream.jpg/500px-Brownie_and_Ice_Cream.jpg?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail",
    "Almuerzo ejecutivo del día": "https://thumb.wikimedia.org/wikipedia/commons/thumb/5/5f/Nov2023._men%C3%BA_del_d%C3%ADa_in_El_Espinal%2C_Colombia.jpg/500px-Nov2023._men%C3%BA_del_d%C3%ADa_in_El_Espinal%2C_Colombia.jpg?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail",
    "Bandeja paisa": "https://thumb.wikimedia.org/wikipedia/commons/thumb/9/96/Bandeja_Paisa_%2832158390698%29.jpg/500px-Bandeja_Paisa_%2832158390698%29.jpg?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail",
    "Churrasco 300 g": "https://thumb.wikimedia.org/wikipedia/commons/thumb/3/3c/Tira_de_Asado_con_Papas_%285383968797%29.jpg/500px-Tira_de_Asado_con_Papas_%285383968797%29.jpg?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail",
    "Hamburguesa El Fogón": "https://thumb.wikimedia.org/wikipedia/commons/thumb/d/d5/Homemade_hamburger_with_french_fries_in_Argentina.jpg/500px-Homemade_hamburger_with_french_fries_in_Argentina.jpg?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail",
    "Pechuga a la plancha": "https://thumb.wikimedia.org/wikipedia/commons/thumb/b/bc/Rivershack_Tavern_Shrewsbury_Louisiana_May_2016_Chicken_Red_Beans.jpg/500px-Rivershack_Tavern_Shrewsbury_Louisiana_May_2016_Chicken_Red_Beans.jpg?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail",
    "Mojarra frita": "https://thumb.wikimedia.org/wikipedia/commons/thumb/e/ea/Mojarra_frita_guerrerense.jpg/500px-Mojarra_frita_guerrerense.jpg?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail",
    "Ajiaco santafereño": "https://thumb.wikimedia.org/wikipedia/commons/thumb/d/d7/Ajiaco.jpg/500px-Ajiaco.jpg?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail",
    "Sancocho de gallina": "https://thumb.wikimedia.org/wikipedia/commons/thumb/a/a3/Sancocho_de_gallina.jpg/500px-Sancocho_de_gallina.jpg?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail",
    "Gaseosa 400 ml": "https://thumb.wikimedia.org/wikipedia/commons/thumb/9/9b/The_Pop_Shoppe%2C_Cream_Soda%2C_Canada_%28reverse%29%2C_2026-03-05.jpg/500px-The_Pop_Shoppe%2C_Cream_Soda%2C_Canada_%28reverse%29%2C_2026-03-05.jpg?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail",
    "Cerveza nacional": "https://thumb.wikimedia.org/wikipedia/commons/thumb/e/e7/White_Cap_beer_bottle_with_beer_glass%2C_Carnivore%2C_2025_%2801%29.jpg/500px-White_Cap_beer_bottle_with_beer_glass%2C_Carnivore%2C_2025_%2801%29.jpg?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail",
    "Agua 600 ml": "https://thumb.wikimedia.org/wikipedia/commons/thumb/a/ad/Bottle_of_Water.jpg/500px-Bottle_of_Water.jpg?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail",
    "Carne de res": "https://thumb.wikimedia.org/wikipedia/commons/thumb/a/a5/Assorted_Raw_Beef%2C_Pork_%26_Chicken_Slices_for_Yakiniku.jpg/500px-Assorted_Raw_Beef%2C_Pork_%26_Chicken_Slices_for_Yakiniku.jpg?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail",
    "Chicharrón de cerdo": "https://thumb.wikimedia.org/wikipedia/commons/thumb/8/8c/Freshly_prepared_raw_pork_belly_with_red_onions_and_chili_peppers.jpg/500px-Freshly_prepared_raw_pork_belly_with_red_onions_and_chili_peppers.jpg?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail",
    "Pechuga de pollo": "https://thumb.wikimedia.org/wikipedia/commons/thumb/b/b8/Raw_chicken_slices.jpg/500px-Raw_chicken_slices.jpg?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail",
    "Mojarra fresca": "https://thumb.wikimedia.org/wikipedia/commons/thumb/2/29/Liat_Portal_for_Foodie_Disorder_-_Whole_raw_tilapia_fish.jpg/500px-Liat_Portal_for_Foodie_Disorder_-_Whole_raw_tilapia_fish.jpg?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail",
    "Gallina criolla (presa)": "https://thumb.wikimedia.org/wikipedia/commons/thumb/1/18/Liat_Portal_for_Foodie_Disorder_-_Chicken_with_potatoes%2C_onion%2C_garlic%2C_and_rosemary_before_roasting.jpg/500px-Liat_Portal_for_Foodie_Disorder_-_Chicken_with_potatoes%2C_onion%2C_garlic%2C_and_rosemary_before_roasting.jpg?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail",
    "Papa pastusa": "https://thumb.wikimedia.org/wikipedia/commons/thumb/6/6a/Solanum_tuberosum_Red_Scarlett20170523_7825.jpg/500px-Solanum_tuberosum_Red_Scarlett20170523_7825.jpg?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail",
    "Arroz": "https://thumb.wikimedia.org/wikipedia/commons/thumb/f/ff/Thai_jasmine_rice_uncooked_periodic.jpg/500px-Thai_jasmine_rice_uncooked_periodic.jpg?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail",
    "Fríjol cargamanto": "https://thumb.wikimedia.org/wikipedia/commons/thumb/6/69/Rosecoco_beans.jpg/500px-Rosecoco_beans.jpg?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail",
    "Plátano verde": "https://thumb.wikimedia.org/wikipedia/commons/thumb/3/3e/Plantains_%285194455568%29.jpg/500px-Plantains_%285194455568%29.jpg?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail",
    "Pan de hamburguesa": "https://thumb.wikimedia.org/wikipedia/commons/thumb/7/74/Aloo_Tikki_in_between_bun.jpg/500px-Aloo_Tikki_in_between_bun.jpg?utm_source=commons.wikimedia.org&utm_campaign=imageinfo&utm_content=thumbnail",
}


def ask_password():
    if os.environ.get("DEMO_PASSWORD"):
        return os.environ["DEMO_PASSWORD"]
    if "--ventana" in sys.argv:
        import tkinter
        from tkinter import simpledialog
        root = tkinter.Tk()
        root.withdraw()
        root.attributes("-topmost", True)
        pw = simpledialog.askstring("Ecomerxio POS - fotos de la demo", f"Contraseña de {EMAIL}:", show="•", parent=root)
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
            with urllib.request.urlopen(urllib.request.Request(BASE + path, method=method, headers=headers, data=data), timeout=60) as r:
                raw = r.read()
                return json.loads(raw) if raw else None
        except urllib.error.HTTPError as e:
            if e.code == 429 or e.code >= 502:
                time.sleep(3 + attempt * 5)
                continue
            return {"_error": e.code, "msg": e.read().decode(errors="replace")[:300]}
    return {"_error": "sin respuesta"}


def to_data_url(raw):
    im = Image.open(io.BytesIO(raw)).convert("RGB")
    w, h = im.size
    s = min(w, h)
    im = im.crop(((w - s) // 2, (h - s) // 2, (w - s) // 2 + s, (h - s) // 2 + s)).resize((400, 400), Image.LANCZOS)
    buf = io.BytesIO()
    im.save(buf, "JPEG", quality=82, optimize=True)
    return "data:image/jpeg;base64," + base64.b64encode(buf.getvalue()).decode()


def main():
    urls = PHOTOS

    token = call("POST", "/auth/login", {"email": EMAIL, "password": ask_password()})
    if "_error" in token:
        sys.exit(f"No se pudo entrar: {token}")
    token = token["token"]
    products = call("GET", "/products?size=500", token=token)["items"]
    done = 0
    for p in products:
        if p["name"] not in urls:
            continue
        if p.get("photo") and "--reemplazar" not in sys.argv:
            continue
        raw = None
        for attempt in range(4):
            try:
                raw = urllib.request.urlopen(urllib.request.Request(urls[p["name"]], headers={"User-Agent": "pos-demo-photos/1.0"}), timeout=30).read()
                break
            except Exception:
                time.sleep(6 * (attempt + 1))
        if not raw:
            print("  sin foto:", p["name"])
            continue
        full = call("GET", f"/products/{p['id']}", token=token)
        body = {k: full.get(k) for k in ["sku", "name", "description", "brand", "categoryId", "unit", "trackStock", "cost", "stockMin",
                                         "stockMax", "safetyStock", "taxName", "taxRate", "fixedTax", "favorite", "trackLots",
                                         "trackSerials", "warrantyMonths", "plu"]}
        body["photo"] = to_data_url(raw)
        body["presentations"] = [{k: x.get(k) for k in ["id", "name", "factor", "barcode", "price", "minPrice", "isBase"]}
                                 for x in full["presentations"] if x.get("active", True)]
        r = call("PUT", f"/products/{p['id']}", body, token)
        if "_error" in r:
            print("  error en", p["name"], r)
        else:
            done += 1
            print("  ✓", p["name"], flush=True)
        time.sleep(0.8)
    print(f"Listo: {done} fotos puestas.")


if __name__ == "__main__":
    main()
