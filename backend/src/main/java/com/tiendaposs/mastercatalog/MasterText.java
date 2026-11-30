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

    static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
