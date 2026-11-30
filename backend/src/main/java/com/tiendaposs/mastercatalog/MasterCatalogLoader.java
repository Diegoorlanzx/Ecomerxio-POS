package com.tiendaposs.mastercatalog;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Carga el archivo del catálogo maestro (master-catalog/catalogo_maestro.csv) al arrancar, SOLO si su versión
 * ("#version=N" en la primera línea) es mayor que la ya cargada. Inserta o actualiza por fila del archivo
 * ({@code dataset_key}) y nunca borra ni pisa lo que aportaron las tiendas (source = TIENDAS) ni lo rechazado a mano.
 * El archivo se genera con scripts/catalogo_maestro (Fase 6: actualización mensual).
 */
@Component
public class MasterCatalogLoader implements ApplicationRunner {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(MasterCatalogLoader.class);
    static final String RESOURCE = "master-catalog/catalogo_maestro.csv";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final boolean enabled;

    public MasterCatalogLoader(JdbcTemplate jdbc, TransactionTemplate tx,
                               @Value("${app.master-catalog.load-on-start:true}") boolean enabled) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.enabled = enabled;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!enabled) return;
        try {
            load();
        } catch (Exception e) {
            // El POS sigue funcionando sin catálogo maestro (el formulario queda manual).
            log.error("No se pudo cargar el catálogo maestro", e);
        }
    }

    /** Devuelve cuántas filas cargó (0 si ya estaba al día). */
    public int load() throws Exception {
        ClassPathResource res = new ClassPathResource(RESOURCE);
        if (!res.exists()) return 0;
        List<String[]> rows = new ArrayList<>();
        int version;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(res.getInputStream(), StandardCharsets.UTF_8))) {
            String first = r.readLine();
            if (first == null || !first.startsWith("#version=")) throw new IllegalStateException("Falta #version en " + RESOURCE);
            version = Integer.parseInt(first.substring(9).trim());
            Integer loaded = jdbc.queryForObject("SELECT max(version) FROM master_catalog_versions", Integer.class);
            if (loaded != null && loaded >= version) return 0;
            r.readLine(); // encabezados
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isBlank()) continue;
                rows.add(split(line));
            }
        }
        final int v = version;
        Integer count = tx.execute(st -> {
            int n = 0;
            List<Object[]> batch = new ArrayList<>();
            for (String[] c : rows) {
                // codigo;tipo;nombre;nombre_completo;marca;presentacion;unidad;categoria;fuente
                if (c.length < 9) continue;
                String code = MasterText.blank(c[0]), type = c[1], name = c[2], display = c[3];
                String barcode = "REAL".equals(type) ? code : null;
                String internal = "INTERNO".equals(type) ? code : null;
                String key = switch (type) {
                    case "REAL" -> "B:" + code;
                    case "INTERNO" -> "I:" + code;
                    default -> "P:" + MasterText.fold(display);
                };
                if ("REAL".equals(type) && !MasterText.isBarcode(code)) continue;
                batch.add(new Object[]{barcode, internal, type, cut(name, 200), cut(display, 200), cut(MasterText.fold(display), 400),
                        cut(MasterText.blank(c[4]), 100), cut(MasterText.blank(c[5]), 60), c[6].isBlank() ? "UNIDAD" : c[6],
                        cut(MasterText.blank(c[7]), 80), c[8], cut(key, 220)});
                n++;
            }
            // Si una tienda ya había aportado ese código (fila TIENDAS), la fila del archivo no la pisa: se salta.
            jdbc.batchUpdate("""
                    INSERT INTO master_products (barcode, internal_code, code_type, name, display_name, name_search, brand, quantity,
                                                 unit, category, source, dataset_key)
                    SELECT CAST(? AS varchar), CAST(? AS varchar), CAST(? AS varchar), CAST(? AS varchar), CAST(? AS varchar),
                           CAST(? AS varchar), CAST(? AS varchar), CAST(? AS varchar), CAST(? AS varchar), CAST(? AS varchar),
                           CAST(? AS varchar), CAST(? AS varchar)
                    WHERE NOT EXISTS (SELECT 1 FROM master_products m WHERE m.barcode = CAST(? AS varchar) AND m.dataset_key IS NULL)
                    ON CONFLICT (dataset_key) WHERE dataset_key IS NOT NULL DO UPDATE SET
                        name = EXCLUDED.name, display_name = EXCLUDED.display_name, name_search = EXCLUDED.name_search,
                        brand = EXCLUDED.brand, quantity = EXCLUDED.quantity, unit = EXCLUDED.unit, category = EXCLUDED.category,
                        updated_at = now()
                    WHERE master_products.status <> 'RECHAZADO' AND master_products.barcode IS NOT DISTINCT FROM EXCLUDED.barcode
                    """, batch.stream().map(b -> {
                Object[] withCode = new Object[b.length + 1];
                System.arraycopy(b, 0, withCode, 0, b.length);
                withCode[b.length] = b[0];
                return withCode;
            }).toList());
            jdbc.update("INSERT INTO master_catalog_versions (version, rows) VALUES (?, ?)", v, n);
            return n;
        });
        log.info("Catálogo maestro v{} cargado: {} productos", version, count);
        return count == null ? 0 : count;
    }

    private static String cut(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }

    /** Separa por ';' respetando comillas dobles (formato del módulo csv de Python). */
    static String[] split(String line) {
        List<String> out = new ArrayList<>();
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
            else if (ch == ';') {
                out.add(cur.toString());
                cur.setLength(0);
            } else cur.append(ch);
        }
        out.add(cur.toString());
        return out.toArray(new String[0]);
    }
}
