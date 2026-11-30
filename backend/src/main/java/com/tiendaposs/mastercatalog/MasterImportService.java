package com.tiendaposs.mastercatalog;

import com.tiendaposs.common.ApiException;
import org.apache.poi.ss.usermodel.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Fase 3 de PLAN_FUENTES_CATALOGO: el Super Admin carga listas de distribuidores y fabricantes (Excel o CSV) y crea
 * productos uno por uno. Primero se muestra la vista previa (nuevos, ya existentes, inválidos, repetidos y códigos para
 * licores "pendientes"); al confirmar entran como ACTIVOS con origen SUPER_ADMIN. Nunca precios.
 * Los productos de una lista no tienen dataset_key: una versión futura del archivo de la base no los pisa.
 */
@Service
public class MasterImportService {

    static final int MAX_ROWS = 20_000;
    private static final Map<String, List<String>> ALIASES = Map.of(
            "codigo", List.of("codigo", "codigo de barras", "codigo_barras", "cod barras", "ean", "ean13", "gtin", "barcode", "code", "upc"),
            "nombre", List.of("nombre", "descripcion", "producto", "nombre del producto", "name", "product_name", "articulo", "referencia"),
            "marca", List.of("marca", "brand", "brands", "fabricante"),
            "presentacion", List.of("presentacion", "cantidad", "contenido", "quantity", "tamano", "peso"),
            "categoria", List.of("categoria", "category", "linea", "familia"),
            "unidad", List.of("unidad", "unidad de venta", "unit", "se vende por"));

    private final JdbcTemplate jdbc;

    public MasterImportService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record ImportRequest(String fileName, String contentBase64, String csv, String sourceLabel, Boolean replaceNames, Boolean apply) {
    }

    public record Row(int line, String code, String name, String brand, String quantity, String category, String unit, String note) {
    }

    public record ImportResult(boolean applied, int total, int created, int updated, int pendingFilled, List<Row> news, List<Row> existing,
                               List<Row> pendingMatches, List<Row> invalid, List<Row> duplicates) {
    }

    // ------------------------------------------------------------------ lectura

    List<Map<String, String>> read(ImportRequest r) {
        List<List<String>> table;
        String name = r.fileName() == null ? "" : r.fileName().toLowerCase(Locale.ROOT);
        if (r.contentBase64() != null && !r.contentBase64().isBlank()) {
            byte[] bytes;
            try {
                bytes = Base64.getDecoder().decode(r.contentBase64().trim());
            } catch (IllegalArgumentException e) {
                throw ApiException.badRequest("No se pudo leer el archivo");
            }
            if (bytes.length > 15_000_000) throw ApiException.badRequest("El archivo es muy grande (máx. 15 MB)");
            boolean xlsx = name.endsWith(".xlsx") || name.endsWith(".xls") || (bytes.length > 2 && bytes[0] == 'P' && bytes[1] == 'K');
            table = xlsx ? readExcel(bytes) : readCsv(new String(bytes, StandardCharsets.UTF_8));
        } else if (r.csv() != null) {
            table = readCsv(r.csv());
        } else {
            throw ApiException.badRequest("Sube un archivo de Excel o CSV");
        }
        if (table.isEmpty()) throw ApiException.badRequest("El archivo está vacío");
        // Encabezados: el primero que se reconozca de cada columna.
        List<String> head = table.get(0);
        Map<String, Integer> col = new HashMap<>();
        for (int i = 0; i < head.size(); i++) {
            String h = MasterText.fold(head.get(i)).replace('_', ' ').trim();
            for (Map.Entry<String, List<String>> a : ALIASES.entrySet()) {
                if (!col.containsKey(a.getKey()) && (a.getValue().contains(h) || a.getValue().contains(h.replace(' ', '_')))) col.put(a.getKey(), i);
            }
        }
        if (!col.containsKey("codigo") || !col.containsKey("nombre")) {
            throw ApiException.badRequest("El archivo necesita las columnas Código (o EAN) y Nombre (o Descripción)");
        }
        if (table.size() - 1 > MAX_ROWS) throw ApiException.badRequest("Máximo " + MAX_ROWS + " filas por archivo");
        List<Map<String, String>> out = new ArrayList<>();
        for (int i = 1; i < table.size(); i++) {
            List<String> cells = table.get(i);
            Map<String, String> m = new HashMap<>();
            m.put("_line", String.valueOf(i + 1));
            for (Map.Entry<String, Integer> c : col.entrySet()) {
                String v = c.getValue() < cells.size() ? cells.get(c.getValue()) : "";
                m.put(c.getKey(), v == null ? "" : v.trim());
            }
            if (m.get("codigo").isEmpty() && m.get("nombre").isEmpty()) continue;
            out.add(m);
        }
        return out;
    }

    static List<List<String>> readCsv(String text) {
        String t = text.startsWith("﻿") ? text.substring(1) : text;
        String first = t.lines().findFirst().orElse("");
        char sep = first.chars().filter(ch -> ch == ';').count() >= first.chars().filter(ch -> ch == ',').count()
                ? (first.indexOf('\t') >= 0 && first.indexOf(';') < 0 ? '\t' : ';') : ',';
        List<List<String>> rows = new ArrayList<>();
        for (String line : t.split("\r?\n")) {
            if (line.isBlank()) continue;
            List<String> cells = new ArrayList<>();
            StringBuilder cur = new StringBuilder();
            boolean q = false;
            for (int i = 0; i < line.length(); i++) {
                char ch = line.charAt(i);
                if (q) {
                    if (ch == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        cur.append('"');
                        i++;
                    } else if (ch == '"') q = false;
                    else cur.append(ch);
                } else if (ch == '"') q = true;
                else if (ch == sep) {
                    cells.add(cur.toString());
                    cur.setLength(0);
                } else cur.append(ch);
            }
            cells.add(cur.toString());
            rows.add(cells);
        }
        return rows;
    }

    static List<List<String>> readExcel(byte[] bytes) {
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
            Sheet sh = wb.getSheetAt(0);
            DataFormatter fmt = new DataFormatter(Locale.ROOT);
            List<List<String>> rows = new ArrayList<>();
            for (org.apache.poi.ss.usermodel.Row row : sh) {
                List<String> cells = new ArrayList<>();
                for (int c = 0; c < Math.max(row.getLastCellNum(), 0); c++) {
                    Cell cell = row.getCell(c, org.apache.poi.ss.usermodel.Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
                    if (cell == null) {
                        cells.add("");
                    } else if (cell.getCellType() == CellType.NUMERIC && !DateUtil.isCellDateFormatted(cell)) {
                        // Los códigos de barras guardados como número salen en notación científica con el formato por defecto.
                        cells.add(new BigDecimal(String.valueOf(cell.getNumericCellValue())).stripTrailingZeros().toPlainString());
                    } else {
                        cells.add(fmt.formatCellValue(cell));
                    }
                }
                rows.add(cells);
            }
            return rows;
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw ApiException.badRequest("No se pudo leer el Excel: guárdalo como .xlsx o como CSV");
        }
    }

    // ------------------------------------------------------------------ vista previa y guardado

    @Transactional
    public ImportResult importList(ImportRequest r) {
        boolean apply = Boolean.TRUE.equals(r.apply());
        boolean replace = Boolean.TRUE.equals(r.replaceNames());
        String label = MasterText.blank(r.sourceLabel());
        if (apply && label == null) throw ApiException.field("sourceLabel", "escribe de dónde sale la lista (ej. Lista Bavaria nov 2026)");
        List<Map<String, String>> rows = read(r);
        List<Row> news = new ArrayList<>(), existing = new ArrayList<>(), pending = new ArrayList<>(), invalid = new ArrayList<>(), dups = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int created = 0, updated = 0, filled = 0;
        for (Map<String, String> m : rows) {
            Row row = toRow(m, null);
            if (!MasterText.validGtin(row.code())) {
                invalid.add(toRow(m, "código inválido (revisa el dígito de control)"));
                continue;
            }
            if (!MasterText.usefulName(MasterText.cleanName(row.name()))) {
                invalid.add(toRow(m, "sin nombre"));
                continue;
            }
            if (!seen.add(row.code())) {
                dups.add(toRow(m, "repetido en el archivo"));
                continue;
            }
            List<Map<String, Object>> cur = jdbc.queryForList("SELECT id, display_name FROM master_products WHERE barcode = ? AND status <> 'RECHAZADO'", row.code());
            if (!cur.isEmpty()) {
                existing.add(toRow(m, "ya está: " + cur.get(0).get("display_name")));
                if (apply && replace) {
                    updateExisting(((Number) cur.get(0).get("id")).longValue(), row, label);
                    updated++;
                }
                continue;
            }
            Long pend = pendingMatch(row.name());
            if (pend != null) {
                String pendName = jdbc.queryForObject("SELECT display_name FROM master_products WHERE id = ?", String.class, pend);
                pending.add(toRow(m, "código para: " + pendName));
                if (apply) {
                    jdbc.update("UPDATE master_products SET barcode = ?, code_type = 'REAL', source_label = ?, updated_at = now() "
                            + "WHERE id = ? AND code_type = 'PENDIENTE'", row.code(), label, pend);
                    filled++;
                }
                continue;
            }
            news.add(row);
            if (apply) {
                insert(row, label);
                created++;
            }
        }
        return new ImportResult(apply, rows.size(), created, updated, filled, sample(news), sample(existing), sample(pending), sample(invalid), sample(dups));
    }

    private static List<Row> sample(List<Row> l) {
        return l.size() <= 200 ? l : l.subList(0, 200);
    }

    private static Row toRow(Map<String, String> m, String note) {
        String code = m.getOrDefault("codigo", "").replaceAll("[^0-9]", "");
        return new Row(Integer.parseInt(m.get("_line")), code, m.getOrDefault("nombre", ""), MasterText.blank(m.get("marca")),
                MasterText.blank(m.get("presentacion")), MasterText.blank(m.get("categoria")), MasterText.blank(m.get("unidad")), note);
    }

    private static String unit(String u) {
        if (u == null) return "UNIDAD";
        String f = MasterText.fold(u).toUpperCase(Locale.ROOT);
        if (f.startsWith("LIB") || f.equals("LB")) return "LIBRA";
        if (f.startsWith("KIL") || f.equals("KG")) return "KILOGRAMO";
        if (f.startsWith("GRA") || f.equals("G") || f.equals("GR")) return "GRAMO";
        if (f.startsWith("LIT") || f.equals("L") || f.equals("LT")) return "LITRO";
        if (f.startsWith("MILI") || f.equals("ML")) return "MILILITRO";
        if (f.startsWith("MET") || f.equals("M")) return "METRO";
        return "UNIDAD";
    }

    /** Crea un producto activo (lista del Super Admin o uno por uno). */
    void insert(Row row, String label) {
        String name = MasterText.cleanName(row.name());
        String display = MasterCategorizer.displayName(name, row.brand(), row.quantity());
        String category = row.category() != null ? row.category() : MasterCategorizer.categorize("OFF", name, List.of());
        jdbc.update("""
                INSERT INTO master_products (barcode, code_type, name, display_name, name_search, brand, quantity, unit, category, source,
                                             status, origin, source_label)
                VALUES (?, 'REAL', ?, ?, ?, ?, ?, ?, ?, 'LISTA', 'ACTIVO', 'SUPER_ADMIN', ?)""",
                row.code(), cut(name, 200), cut(display, 200), cut(MasterText.fold(display), 400), cut(row.brand(), 100), cut(row.quantity(), 60),
                unit(row.unit()), cut(category, 80), cut(label, 80));
    }

    private void updateExisting(long id, Row row, String label) {
        String name = MasterText.cleanName(row.name());
        String display = MasterCategorizer.displayName(name, row.brand(), row.quantity());
        jdbc.update("""
                UPDATE master_products SET name = ?, display_name = ?, name_search = ?, brand = coalesce(?, brand), quantity = coalesce(?, quantity),
                       category = coalesce(?, category), source_label = ?, updated_at = now() WHERE id = ?""",
                cut(name, 200), cut(display, 200), cut(MasterText.fold(display), 400), cut(row.brand(), 100), cut(row.quantity(), 60),
                cut(row.category(), 80), cut(label, 80), id);
    }

    /** Fila "pendiente por escanear" con nombre muy parecido y única (para llenar el código de los licores). */
    private Long pendingMatch(String name) {
        String n = MasterText.cleanName(name);
        List<String> toks = MasterText.tokens(n);
        if (toks.size() < 2) return null;
        String key = toks.stream().max(Comparator.comparingInt(String::length)).orElse("");
        List<Map<String, Object>> cands = jdbc.queryForList("SELECT id, display_name FROM master_products WHERE code_type = 'PENDIENTE' "
                + "AND status = 'ACTIVO' AND name_search LIKE ?", "%" + MasterText.like(key) + "%");
        return MasterText.bestPending(n, cands, MasterContributionService.PENDING_MATCH);
    }

    public record NewItem(String barcode, String name, String brand, String quantity, String category, String unit, String sourceLabel) {
    }

    /** Un producto suelto (formulario "Nuevo producto en la base" o desde "Lo más escaneado que no está"). */
    @Transactional
    public Map<String, Object> create(NewItem it) {
        String code = it.barcode() == null ? "" : it.barcode().trim();
        if (!MasterText.validGtin(code)) throw ApiException.field("barcode", "código de barras inválido (revisa el dígito de control)");
        if (!MasterText.usefulName(MasterText.cleanName(it.name()))) throw ApiException.field("name", "escribe el nombre");
        Integer taken = jdbc.queryForObject("SELECT count(*) FROM master_products WHERE barcode = ? AND status <> 'RECHAZADO'", Integer.class, code);
        if (taken != null && taken > 0) throw ApiException.field("barcode", "ese código ya está en la base");
        insert(new Row(0, code, it.name(), MasterText.blank(it.brand()), MasterText.blank(it.quantity()), MasterText.blank(it.category()),
                MasterText.blank(it.unit()), null), MasterText.blank(it.sourceLabel()) == null ? "Super Admin" : it.sourceLabel().trim());
        jdbc.update("DELETE FROM master_misses WHERE barcode = ?", code);
        return Map.of("ok", true);
    }

    private static String cut(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }
}
