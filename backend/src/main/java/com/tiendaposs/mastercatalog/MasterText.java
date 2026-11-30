package com.tiendaposs.mastercatalog;

import java.text.Normalizer;
import java.util.*;

/** Utilidades de texto del catálogo maestro: buscar sin tildes ni mayúsculas y comparar nombres parecidos. */
final class MasterText {

    private MasterText() {
    }

    /** "Atún Van Camps" → "atun van camps". */
    static String fold(String s) {
        if (s == null) return "";
        String n = Normalizer.normalize(s.toLowerCase(Locale.ROOT), Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return n.replaceAll("[^a-z0-9%&+.,/ -]", " ").replaceAll("\\s+", " ").trim();
    }

    /** Palabras de 2+ letras, sin tildes. */
    static List<String> tokens(String s) {
        List<String> out = new ArrayList<>();
        for (String t : fold(s).split("[ /,.-]+")) if (t.length() >= 2) out.add(t);
        return out;
    }

    /** Escapa % y _ para LIKE. */
    static String like(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    /**
     * Qué tan parecidos son dos nombres (0 a 1): proporción de palabras compartidas sobre las del nombre más corto.
     * "Atún Van Camps en agua 160 g" vs "atun van camps agua" → 1,0. Sirve para aprobar aportes.
     */
    static double similarity(String a, String b) {
        Set<String> x = new HashSet<>(tokens(a)), y = new HashSet<>(tokens(b));
        x.removeAll(STOP);
        y.removeAll(STOP);
        if (x.isEmpty() || y.isEmpty()) return 0;
        Set<String> common = new HashSet<>(x);
        common.retainAll(y);
        return common.size() / (double) Math.min(x.size(), y.size());
    }

    private static final Set<String> STOP = Set.of("de", "del", "la", "el", "en", "con", "y", "x", "por", "para", "sin");

    /** Un código de barras real: EAN-8, UPC-12, EAN-13 o GTIN-14. */
    static boolean isBarcode(String code) {
        return code != null && code.trim().matches("\\d{8}|\\d{12,14}");
    }

    /**
     * Código GTIN válido para la base compartida: EAN-8, UPC-A (12), EAN-13 o GTIN-14 con dígito de control correcto, y que no
     * sea de "circulación restringida" (los que empiezan por 2 los inventa cada tienda o la báscula: no identifican un producto).
     */
    static boolean validGtin(String raw) {
        if (!isBarcode(raw)) return false;
        String c = raw.trim();
        if (c.length() == 13 && c.charAt(0) == '2') return false;
        if (c.length() == 12 && c.charAt(0) == '2') return false;
        if (c.length() == 8 && (c.charAt(0) == '2' || c.charAt(0) == '0')) return false;
        if (c.chars().distinct().count() == 1) return false;           // 0000000000000, 7777777777777…
        int sum = 0;
        for (int i = c.length() - 2, w = 3; i >= 0; i--, w = 4 - w) sum += (c.charAt(i) - '0') * w;
        return (10 - sum % 10) % 10 == c.charAt(c.length() - 1) - '0';
    }

    /** El dígito de control que le falta a un código (para pruebas y para armar códigos válidos). */
    static String withCheckDigit(String body) {
        int sum = 0;
        for (int i = body.length() - 1, w = 3; i >= 0; i--, w = 4 - w) sum += (body.charAt(i) - '0') * w;
        return body + (10 - sum % 10) % 10;
    }

    /**
     * Limpia una descripción que llega de una factura o de una lista: quita referencias internas del proveedor ("REF 1234",
     * "COD. AB12", "PLU 55", "#123"), signos repetidos y espacios. El formato final lo da MasterCategorizer.displayName.
     */
    static String cleanName(String raw) {
        if (raw == null) return "";
        String s = raw.replace(' ', ' ')
                .replaceAll("(?i)\\b(ref|referencia|cod|codigo|código|plu|sku|item)\\b\\.?\\s*[:#-]?\\s*[A-Za-z0-9-]*\\d[A-Za-z0-9-]*", " ")
                .replaceAll("#\\s*\\d+", " ")
                .replaceAll("[*_|]+", " ")
                .replaceAll("\\s+", " ").trim();
        return s.replaceAll("^[-.,;: ]+|[-.,;: ]+$", "");
    }

    /**
     * Entre filas "pendientes por escanear" (id, display_name), la que corresponde a {@code name}: la más parecida (en los dos
     * sentidos) con al menos {@code min} y con ventaja clara (0,1) sobre la segunda. Así "media 375 ml" no se confunde con
     * "botella 750 ml" del mismo aguardiente. null si no hay una clara.
     */
    static Long bestPending(String name, java.util.List<java.util.Map<String, Object>> rows, double min) {
        Long best = null;
        double top = 0, second = 0;
        for (java.util.Map<String, Object> m : rows) {
            String d = (String) m.get("display_name");
            double s = Math.min(similarity(name, d), similarity(d, name)) + 0.5 * jaccard(name, d);
            if (s > top) {
                second = top;
                top = s;
                best = ((Number) m.get("id")).longValue();
            } else if (s > second) {
                second = s;
            }
        }
        return best != null && top >= min && top - second >= 0.1 ? best : null;
    }

    /** Palabras compartidas sobre todas las palabras (castiga las que sobran en cualquiera de los dos nombres). */
    static double jaccard(String a, String b) {
        Set<String> x = new HashSet<>(tokens(a)), y = new HashSet<>(tokens(b));
        x.removeAll(STOP);
        y.removeAll(STOP);
        Set<String> u = new HashSet<>(x);
        u.addAll(y);
        if (u.isEmpty()) return 0;
        x.retainAll(y);
        return x.size() / (double) u.size();
    }

    /** Un nombre que sirve: al menos 3 letras y no solo números o códigos. */
    static boolean usefulName(String n) {
        return n != null && n.replaceAll("[^\\p{L}]", "").length() >= 3;
    }

    static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
