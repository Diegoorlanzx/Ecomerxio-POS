import json, sys, time, urllib.request, urllib.parse

OUT = sys.argv[1]
FUENTES = {"beauty": "https://world.openbeautyfacts.org", "products": "https://world.openproductsfacts.org"}
todos = {}
for nombre, host in FUENTES.items():
    page = 1
    while True:
        url = host + "/api/v2/search?" + urllib.parse.urlencode({
            "countries_tags_en": "colombia", "page": page, "page_size": 100, "sort_by": "code",
            "fields": "code,product_name,product_name_es,brands,quantity,categories_tags,obsolete"})
        req = urllib.request.Request(url, headers={"User-Agent": "ProductCatalogScript/1.0"})
        for intento in range(4):
            try:
                with urllib.request.urlopen(req, timeout=60) as r:
                    d = json.load(r)
                break
            except Exception as e:
                print("reintento", nombre, page, e); time.sleep(5 * (intento + 1))
        else:
            raise SystemExit("fallo")
        for p in d.get("products", []):
            p["_fuente"] = nombre
            todos.setdefault(p.get("code"), p)
        print(nombre, page, d.get("page_count"), len(todos), flush=True)
        if page >= (d.get("page_count") or 0) or not d.get("products"):
            break
        page += 1
        time.sleep(1)
json.dump(list(todos.values()), open(OUT, "w", encoding="utf-8"), ensure_ascii=False)
print("listo", len(todos))
