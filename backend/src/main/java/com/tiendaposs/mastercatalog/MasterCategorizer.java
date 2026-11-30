package com.tiendaposs.mastercatalog;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Clasifica un producto que llega de Open Food Facts en las categorías del catálogo maestro. Son las MISMAS reglas que
 * scripts/catalogo_maestro/4_armar_base.py (si cambias una, cambia la otra): primero la palabra con la que empieza el
 * nombre ("Atún en agua" es atún, no agua), luego la etiqueta más específica de Open Food Facts, luego el nombre.
 */
final class MasterCategorizer {

    private MasterCategorizer() {
    }

    private record Rule(List<String> keys, String category) {
    }

    private static Rule r(String category, String... keys) {
        return new Rule(List.of(keys), category);
    }

    static final String LICORES = "Licores y cervezas";

    /** Etiquetas de Open Food Facts (en inglés). El orden importa. */
    private static final List<Rule> TAGS = List.of(
            r(LICORES, "alcoholic", "beers", "wines", "spirits", "liqueurs"),
            r("Café, té y chocolate de mesa", "coffee", "teas", "herbal-teas", "infusions", "cocoa-and-chocolate-powders", "hot-beverages"),
            r("Aguas", "waters"),
            r("Bebidas y jugos", "sodas", "carbonated", "energy-drinks", "juices", "nectars", "fruit-based-beverages", "plant-milks", "iced-teas",
                    "sports-drinks", "beverages"),
            r("Lácteos", "yogurts", "cheeses", "milks", "dairies", "dairy", "butters", "creams", "fermented-milk"),
            r("Huevos", "eggs"),
            r("Carnes y embutidos", "meats", "sausages", "hams", "processed-meat", "poultry"),
            r("Atún y enlatados de mar", "fishes", "seafood", "tunas", "sardines"),
            r("Dulces y chocolatinas", "chocolate-candies", "chocolates", "candies", "confectioneries", "chewing-gum", "gummies", "lollipops"),
            r("Pasabocas", "chips", "crisps", "salty-snacks", "popcorn", "appetizers", "nuts"),
            r("Galletas y ponqués", "biscuits", "cookies", "crackers", "wafers", "cakes", "pastries"),
            r("Panadería y arepas", "breads", "bakery"),
            r("Cereales y avenas", "breakfast-cereals", "cereal-bars", "granolas", "mueslis", "oat"),
            r("Pastas", "pastas", "noodles"),
            r("Arroz", "rices"),
            r("Granos", "legumes", "beans", "lentils", "chickpeas", "peas"),
            r("Harinas", "flours", "arepas", "corn-meal", "baking"),
            r("Azúcar, panela y endulzantes", "sugars", "sweeteners", "panela", "honeys"),
            r("Aceites y grasas", "fats", "vegetable-oils", "oils", "margarines"),
            r("Salsas, condimentos y caldos", "sauces", "condiments", "mayonnaises", "ketchup", "mustards", "dressings", "vinegars", "seasonings",
                    "spices", "salts", "stocks", "bouillon"),
            r("Sopas y cremas", "soups"),
            r("Untables y mermeladas", "spreads", "jams", "sweet-spreads", "peanut-butters", "dulce-de-leche", "arequipe"),
            r("Postres y helados", "desserts", "gelatin", "puddings", "ice-creams", "frozen-desserts"),
            r("Enlatados y conservas", "canned", "preserves"),
            r("Alimentos para bebé", "baby-foods", "infant"),
            r("Suplementos", "dietary-supplements", "protein"),
            r("Frutas, verduras y otros vegetales", "fruits", "vegetables", "plant-based"),
            r("Congelados", "frozen"),
            r("Pasabocas", "snacks"));

    private static final Set<String> GENERIC = Set.of("plant-based-foods-and-beverages", "plant-based-foods", "plant-based-beverages", "foods",
            "groceries", "null");

    /** Palabras del nombre (en español). */
    private static final List<Rule> NAME = List.of(
            r(LICORES, "cerveza", "aguardiente", "ron", "vino", "whisky", "vodka", "tequila"),
            r("Café, té y chocolate de mesa", "café", "cafe", "tinto", "té", "aromática", "aromatica", "chocolate de mesa", "milo", "chocolisto"),
            r("Aguas", "agua"),
            r("Bebidas y jugos", "gaseosa", "jugo", "néctar", "nectar", "refresco", "bebida", "soda", "energizante", "hit", "pony", "malta", "kola", "cola"),
            r("Lácteos", "yogur", "kumis", "queso", "leche", "kéfir", "kefir", "mantequilla", "crema de leche", "avena líquida"),
            r("Huevos", "huevo"),
            r("Carnes y embutidos", "salchicha", "jamón", "jamon", "chorizo", "mortadela", "salchichón", "pollo", "carne"),
            r("Atún y enlatados de mar", "atún", "atun", "sardina", "salmón", "pescado", "tuna", "mariscos", "camarón"),
            r("Dulces y chocolatinas", "chocolatina", "chocolate", "bombón", "bombon", "chicle", "gomita", "caramelo", "dulce", "masmelo", "barrilete",
                    "trululu"),
            r("Pasabocas", "papas", "papa", "chito", "doritos", "detodito", "maní", "mani", "rosquita", "pasabocas", "tostacos", "platanito",
                    "crispeta", "maíz pira"),
            r("Galletas y ponqués", "galleta", "ponqué", "ponque", "wafer", "brownie", "tostada", "saltín", "saltin", "festival", "ducales"),
            r("Panadería y arepas", "pan", "tajado", "mogolla", "arepa"),
            r("Cereales y avenas", "cereal", "granola", "avena", "corn flakes", "zucaritas", "chocapic"),
            r("Pastas", "pasta", "spaghetti", "espagueti", "fideo", "macarr", "tallarín"),
            r("Arroz", "arroz"),
            r("Granos", "frijol", "fríjol", "lenteja", "garbanzo", "arveja"),
            r("Harinas", "harina", "maizena", "fécula"),
            r("Azúcar, panela y endulzantes", "azúcar", "azucar", "panela", "endulzante", "stevia", "miel"),
            r("Aceites y grasas", "aceite", "margarina", "manteca"),
            r("Salsas, condimentos y caldos", "salsa", "mayonesa", "ketchup", "mostaza", "vinagre", "sal", "condimento", "sazón", "sazonador", "caldo",
                    "cubo", "adobo", "comino", "pimienta"),
            r("Sopas y cremas", "sopa", "crema de"),
            r("Untables y mermeladas", "mermelada", "arequipe", "nutella", "untable", "bocadillo", "mantequilla de maní"),
            r("Postres y helados", "gelatina", "helado", "postre", "pudín"),
            r("Suplementos", "proteína", "proteina", "whey", "suplemento", "glucerna", "ensure"),
            r("Aseo personal: Otros", "shampoo", "champú", "jabón", "jabon", "crema dental", "desodorante", "detergente", "suavizante",
                    "tratamiento capilar", "acondicionador", "papel higiénico", "toalla", "pañal"));

    /** Aseo y hogar (Open Beauty Facts / Open Products Facts). */
    private static final List<Rule> CLEANING = List.of(
            r("Aseo personal: Desodorantes", "desodorante", "antitranspirante", "deodorant"),
            r("Aseo personal: Cuidado oral", "crema dental", "pasta dental", "toothpaste", "enjuague bucal", "cepillo dental", "colgate", "hilo dental"),
            r("Aseo personal: Cabello", "shampoo", "champú", "champu", "acondicionador", "conditioner", "tratamiento capilar", "mascarilla capilar",
                    "gel para el cabello", "keratin", "alisado", "tinte"),
            r("Aseo personal: Jabones", "jabón", "jabon", "soap", "gel de ducha", "body wash"),
            r("Aseo personal: Higiene íntima y bebé", "toalla higiénica", "toallas higiénicas", "protector diario", "tampón", "pañal", "pañitos",
                    "toallitas", "wipes"),
            r("Aseo personal: Afeitado", "afeitar", "máquina de afeitar", "cuchilla", "espuma de afeitar"),
            r("Aseo del hogar: Papeles", "papel higiénico", "servilleta"),
            r("Aseo del hogar: Limpieza", "detergente", "jabón en polvo", "suavizante", "blanqueador", "cloro", "lavaloza", "lava loza", "limpiador",
                    "desengrasante", "ambientador", "insecticida", "limpia", "multiusos", "lavaplatos"),
            r("Cuidado de piel y belleza", "protector solar", "bloqueador", "sunscreen", "fps", "spf"));

    private static final List<String> FOOD_WITH_LIQUOR = List.of("ponqué", "ponque", "tajada", "salchicha", "salsa", "paleta", "yogur", "vinagre",
            "vinag", "pollo", "chicharr", "gomas", "turrón", "turron", "pasaboca", "maní", "café", "cafe", "chorizo", "malta");
    private static final List<String> BEERS = List.of("club colombia", "aguila", "águila", "poker", "póker", "costeña", "pilsen", "cordilleras",
            "budweiser", "heineken", "corona", "stella", "andina", "cola & pola");

    /** {@code source}: OFF (alimentos), OBF (aseo y belleza) u OPF (hogar). */
    static String categorize(String source, String name, List<String> tags) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if ("OBF".equals(source) || "OPF".equals(source)) {
            String all = n + " " + String.join(" ", tags == null ? List.of() : tags).toLowerCase(Locale.ROOT);
            for (Rule rule : CLEANING) if (rule.keys().stream().anyMatch(all::contains)) return rule.category();
            return "OPF".equals(source) ? "Aseo del hogar: Otros" : "Cuidado de piel y belleza";
        }
        String cat = food(n, tags);
        return liquor(n, tags, cat);
    }

    private static String food(String n, List<String> tags) {
        Hit first = byName(n, Set.of());
        if (first != null && first.pos == 0) return first.category;
        if (tags != null) {
            for (int i = tags.size() - 1; i >= 0; i--) {                 // la etiqueta más específica va al final
                String tag = tags.get(i);
                tag = tag.substring(tag.indexOf(':') + 1).toLowerCase(Locale.ROOT);
                if (GENERIC.contains(tag)) continue;
                for (Rule rule : TAGS) {
                    for (String k : rule.keys()) if (tag.contains(k)) return rule.category();
                }
            }
        }
        return first != null ? first.category : "Otros";
    }

    private record Hit(int pos, String category) {
    }

    /** La categoría cuya palabra aparece PRIMERO en el nombre. */
    private static Hit byName(String n, Set<String> exclude) {
        Hit best = null;
        for (Rule rule : NAME) {
            if (exclude.contains(rule.category())) continue;
            for (String k : rule.keys()) {
                int p = find(n, k);
                if (p >= 0 && (best == null || p < best.pos)) best = new Hit(p, rule.category());
            }
        }
        return best;
    }

    /** Palabra o inicio de palabra: "ron" no coincide con "chicharrón"; "galleta" sí con "galletas". */
    static int find(String text, String k) {
        String end = k.length() <= 4 ? "(?![\\p{L}\\p{N}])" : "";
        Matcher m = Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(k) + end).matcher(text);
        return m.find() ? m.start() : -1;
    }

    private static String liquor(String n, List<String> tags, String cat) {
        boolean liquorWord = find(n, "cerveza") >= 0 || find(n, "aguardiente") >= 0 || find(n, "whisky") >= 0 || find(n, "tequila") >= 0
                || find(n, "vodka") >= 0 || find(n, "vino") >= 0;
        if (!LICORES.equals(cat) && !liquorWord) return cat;
        if (FOOD_WITH_LIQUOR.stream().anyMatch(k -> find(n, k) >= 0)) {
            if (!LICORES.equals(cat)) return cat;
            Hit h = byName(n, Set.of(LICORES));
            return h == null ? "Otros" : h.category;
        }
        String t = String.join(" ", tags == null ? List.of() : tags).toLowerCase(Locale.ROOT);
        if (n.startsWith("ron ")) return "Licores: Rones";
        if (t.contains("beer") || find(n, "cerveza") >= 0 || find(n, "pola") >= 0 || BEERS.stream().anyMatch(n::contains)) return "Licores: Cervezas";
        if (t.contains("wine") || find(n, "vino") >= 0 || n.contains("cabernet") || n.contains("merlot") || n.contains("sangr")) return "Licores: Vinos";
        if (find(n, "aguardiente") >= 0) return "Licores: Aguardientes";
        if (find(n, "ron") >= 0 || t.contains("rum")) return "Licores: Rones";
        if (n.contains("whisk") || t.contains("whisk")) return "Licores: Whisky";
        return "Licores: Vodka, tequila y otros";
    }

    private static final Set<String> SMALL = Set.of("de", "del", "la", "las", "el", "los", "en", "con", "y", "a", "al", "para", "sin", "x");

    /** Nombre para la caja (igual que 5_generar_recurso_pos.py): nombre + marca (si no está) + presentación (si no está). */
    static String displayName(String name, String brand, String quantity) {
        String n = name.replaceAll("\\s+", " ").trim();
        if (n.equals(n.toLowerCase(Locale.ROOT)) || n.equals(n.toUpperCase(Locale.ROOT))) {
            String[] w = n.toLowerCase(Locale.ROOT).split(" ");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < w.length; i++) {
                if (i > 0) sb.append(' ');
                sb.append(i > 0 && SMALL.contains(w[i]) || w[i].isEmpty() ? w[i] : Character.toUpperCase(w[i].charAt(0)) + w[i].substring(1));
            }
            n = sb.toString();
        }
        if (brand != null && !brand.isBlank() && !MasterText.fold(n).contains(MasterText.fold(brand))) n += " " + brand.trim();
        if (quantity != null && !quantity.isBlank()) {
            List<String> nums = new ArrayList<>();
            Matcher m = Pattern.compile("\\d+").matcher(quantity);
            while (m.find()) nums.add(m.group());
            if (nums.isEmpty() || !nums.stream().allMatch(n::contains)) n += " " + quantity.trim();
        }
        return n.length() <= 160 ? n : n.substring(0, 160);
    }
}
