import json, sys, time, urllib.request, urllib.parse

OUT = sys.argv[1]
BASE = "https://search.openfoodfacts.org/search"
FIELDS = "code,product_name,product_name_es,brands,quantity,categories,obsolete"
QUERIES = ['countries:"en:colombia" AND code:770*', 'countries:"en:colombia" AND NOT code:770*']

def get(q, page):
    url = BASE + "?" + urllib.parse.urlencode({"q": q, "page": page, "page_size": 100, "fields": FIELDS, "sort_by": "code"})
    req = urllib.request.Request(url, headers={"User-Agent": "ProductCatalogScript/1.0"})
    for intento in range(4):
        try:
            with urllib.request.urlopen(req, timeout=60) as r:
                return json.load(r)
        except Exception as e:
            print("reintento", q, page, e); time.sleep(3 * (intento + 1))
    raise SystemExit("fallo")

todos = {}
for q in QUERIES:
    page = 1
    while True:
        d = get(q, page)
        for h in d["hits"]:
            todos[h["code"]] = h
        print(q[-12:], page, "/", d["page_count"], "total", len(todos), flush=True)
        if page >= d["page_count"] or not d["hits"]:
            break
        page += 1
        time.sleep(0.3)

json.dump(list(todos.values()), open(OUT, "w", encoding="utf-8"), ensure_ascii=False)
print("listo", len(todos))
