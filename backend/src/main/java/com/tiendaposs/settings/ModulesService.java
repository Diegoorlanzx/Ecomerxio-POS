package com.tiendaposs.settings;

import com.tiendaposs.audit.AuditService;
import com.tiendaposs.common.ApiException;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

/**
 * Perfiles de negocio y módulos activables. El perfil solo propone qué módulos encender; la tienda puede
 * prender o apagar cada uno después. Los módulos apagados se ocultan en la app y el servidor los rechaza.
 */
@Service
public class ModulesService {

    public record ModuleInfo(String code, String name, String description, boolean available) {
    }

    public record Profile(String code, String name, String description, String icon, List<String> modules) {
    }

    public static final List<ModuleInfo> MODULES = List.of(
            new ModuleInfo("VARIANTES", "Variantes", "Tallas, colores, sabores o referencias de un mismo producto, cada una con su código, precio y stock.", true),
            new ModuleInfo("COMBOS", "Combos y kits", "Un producto que al venderse descuenta varios del inventario (desayuno, kit escolar, ancheta).", true),
            new ModuleInfo("SERIALES", "Seriales e IMEI", "Cada unidad con su número de serie: a quién se vendió y hasta cuándo tiene garantía.", true),
            new ModuleInfo("BASCULA", "Báscula y etiquetas de peso", "Lee etiquetas de balanza (código que empieza por 2), pesa con báscula conectada e imprime etiquetas.", true),
            new ModuleInfo("LOTES", "Lotes y vencimientos", "Controla fechas de vencimiento y vende primero lo que vence antes.", true),
            new ModuleInfo("FIADO", "Fiado (crédito a clientes)", "Ventas a crédito con cupo, plazo y abonos.", true),
            new ModuleInfo("CUENTAS_ABIERTAS", "Cuentas abiertas", "Mesas o cuentas que se van llenando y se cobran al final.", true),
            new ModuleInfo("COMPRAS", "Compras y proveedores", "Órdenes de compra, recepción de mercancía y cuentas por pagar.", true),
            new ModuleInfo("TIENDA_ONLINE", "Tienda en línea y catálogo QR", "Vitrina en internet con QR: el cliente pide desde el celular y el pedido llega a la caja.", true),
            new ModuleInfo("RESTAURANTE", "Restaurante: mesas y cocina", "Plano de mesas, meseros, modificadores (sin cebolla, término), comandas a cocina y bar, recetas, dividir la cuenta y propina voluntaria.", true),
            new ModuleInfo("SERVICIOS", "Servicios y agenda", "Agenda de citas por profesional con recordatorio por WhatsApp y citas desde la tienda en línea, cobro de servicios + productos, comisiones liquidadas como nómina y órdenes de servicio técnico con repuestos y anticipo.", true),
            new ModuleInfo("ORDENES", "Órdenes con anticipo", "Recibe prendas, vehículos, encargos o trabajos con anticipo y fecha de entrega; avisa por WhatsApp cuando esté listo. Taller: historial por placa.", true),
            new ModuleInfo("MASCOTAS", "Mascotas y vacunas", "Ficha de cada mascota con su dueño, vacunas aplicadas y próximas dosis para recordar por WhatsApp.", true),
            new ModuleInfo("OPTICA", "Fórmula óptica", "Fórmula del paciente (esfera, cilindro, eje, adición, distancia pupilar) para los trabajos de laboratorio.", true),
            new ModuleInfo("LISTAS_UTILES", "Listas de útiles", "Listas por colegio y grado que se cargan completas a la caja en un toque.", true),
            new ModuleInfo("MAYORES_EDAD", "Venta a mayores de edad", "Licor, cigarrillos y otros productos marcados piden confirmar que el cliente es mayor de edad antes de cobrar.", true),
            new ModuleInfo("AGRO", "Agroinsumos", "Registro ICA por producto; el fiado admite plazos largos hasta la cosecha.", true),
            new ModuleInfo("MEMBRESIAS", "Membresías y entrada", "Planes por días (mensualidad, trimestre) que se suman al socio al venderlos, control de entrada y socios por vencer.", true),
            new ModuleInfo("MOSTRADOR", "Mostrador con turnos", "Cada venta recibe un número de turno del día; pantalla de pedidos preparando → listo → entregado y vista grande para los clientes.", true),
            new ModuleInfo("DROGUERIA", "Droguería", "Registro INVIMA y principio activo por producto, fórmula médica al vender medicamentos que la exigen, libro de fórmulas y control especial, y nunca vender lotes vencidos.", true),
            new ModuleInfo("DISTRIBUCION", "Distribución y preventa", "Listas de precios por tipo de cliente con descuento por volumen, rutas con día de visita, preventa en el celular (también sin internet), alistamiento, despacho con remisión, entregas parciales, cobro en ruta y cierre de ruta con cuadre.", true));

    public static final List<Profile> PROFILES = List.of(
            new Profile("TIENDA", "Tienda de barrio o minimercado", "Abarrotes, bebidas, fiado y cuentas de mesa.", "storefront",
                    List.of("LOTES", "FIADO", "CUENTAS_ABIERTAS", "COMPRAS", "COMBOS", "MAYORES_EDAD")),
            new Profile("MODA", "Ropa, calzado y accesorios", "Tallas y colores por referencia, combos y cambios.", "checkroom",
                    List.of("VARIANTES", "COMBOS", "COMPRAS")),
            new Profile("TECNOLOGIA", "Celulares, tecnología y electrodomésticos", "Seriales e IMEI con garantía, variantes de color o capacidad.", "smartphone",
                    List.of("SERIALES", "VARIANTES", "COMBOS", "COMPRAS")),
            new Profile("FRUVER_CARNICERIA", "Fruver o carnicería", "Venta por peso con báscula y etiquetas, vencimientos.", "scale",
                    List.of("BASCULA", "LOTES", "FIADO", "COMPRAS")),
            new Profile("RESTAURANTE", "Restaurante, cafetería o bar", "Mesas, comandas a cocina, recetas y propina.", "restaurant",
                    List.of("RESTAURANTE", "CUENTAS_ABIERTAS", "COMBOS", "COMPRAS")),
            new Profile("SERVICIOS", "Servicios (peluquería, taller, spa)", "Servicios sin inventario y productos de venta.", "content_cut",
                    List.of("SERVICIOS", "CUENTAS_ABIERTAS", "COMBOS", "FIADO")),
            new Profile("DISTRIBUIDORA", "Distribuidora o mayorista", "Compras grandes, lotes y crédito a clientes.", "local_shipping",
                    List.of("DISTRIBUCION", "COMPRAS", "LOTES", "FIADO")),
            // Plan de tipos de negocio (docs/PLAN_TIPOS_DE_NEGOCIO.md), fase 1: cada uno con los módulos que ese negocio usa.
            new Profile("SUPERMERCADO", "Supermercado o autoservicio", "Varias cajas, báscula, vencimientos, combos y domicilios.", "shopping_cart",
                    List.of("LOTES", "BASCULA", "COMBOS", "FIADO", "COMPRAS", "TIENDA_ONLINE", "MAYORES_EDAD")),
            new Profile("DROGUERIA", "Droguería o farmacia", "Lotes y vencimientos, compras a laboratorios y domicilios.", "local_pharmacy",
                    List.of("DROGUERIA", "LOTES", "FIADO", "COMPRAS", "TIENDA_ONLINE")),
            new Profile("FERRETERIA", "Ferretería o depósito de materiales", "Venta por peso o medida, referencias y crédito a maestros.", "hardware",
                    List.of("BASCULA", "VARIANTES", "FIADO", "COMPRAS")),
            new Profile("PAPELERIA", "Papelería o miscelánea", "Útiles por referencia, kits escolares y fiado.", "edit_note",
                    List.of("VARIANTES", "COMBOS", "FIADO", "COMPRAS", "LISTAS_UTILES")),
            new Profile("LICORERA", "Licorera o estanco", "Cuentas de mesa, combos y domicilios.", "liquor",
                    List.of("CUENTAS_ABIERTAS", "COMBOS", "COMPRAS", "TIENDA_ONLINE", "MAYORES_EDAD")),
            new Profile("PANADERIA", "Panadería o pastelería", "Venta por peso, vencimientos, combos y cuentas de mesa.", "bakery_dining",
                    List.of("BASCULA", "LOTES", "COMBOS", "FIADO", "CUENTAS_ABIERTAS", "ORDENES")),
            new Profile("CAFETERIA", "Cafetería, heladería o comidas rápidas", "Venta en mostrador, combos y cuentas abiertas, sin plano de mesas.", "local_cafe",
                    List.of("MOSTRADOR", "COMBOS", "CUENTAS_ABIERTAS", "LOTES", "COMPRAS")),
            new Profile("LAVANDERIA", "Lavandería, modistería o remontadora", "Órdenes con anticipo y entrega, sin inventario grande.", "local_laundry_service",
                    List.of("ORDENES", "FIADO")),
            new Profile("TALLER", "Taller de motos o carros", "Órdenes de servicio con repuestos, compras y crédito.", "car_repair",
                    List.of("ORDENES", "COMPRAS", "FIADO")),
            new Profile("VETERINARIA", "Veterinaria o tienda de mascotas", "Agenda de consultas, productos con vencimiento y compras.", "pets",
                    List.of("SERVICIOS", "MASCOTAS", "LOTES", "COMPRAS", "FIADO")),
            new Profile("AGRO", "Agropecuaria o agroinsumos", "Venta por bulto o kilo, vencimientos y crédito a los productores.", "agriculture",
                    List.of("AGRO", "LOTES", "BASCULA", "FIADO", "COMPRAS")),
            new Profile("OPTICA", "Óptica", "Órdenes de trabajo con anticipo, monturas por referencia.", "visibility",
                    List.of("OPTICA", "ORDENES", "VARIANTES", "COMPRAS", "FIADO")),
            new Profile("GIMNASIO", "Gimnasio o centro deportivo", "Agenda de clases, planes y productos.", "fitness_center",
                    List.of("MEMBRESIAS", "SERVICIOS", "COMBOS", "FIADO")),
            new Profile("MIXTO", "Varios tipos a la vez", "Todo encendido; apaga lo que no uses.", "category",
                    List.of("VARIANTES", "COMBOS", "SERIALES", "BASCULA", "LOTES", "FIADO", "CUENTAS_ABIERTAS", "COMPRAS", "TIENDA_ONLINE",
                            "RESTAURANTE", "SERVICIOS", "DISTRIBUCION", "DROGUERIA", "MOSTRADOR", "ORDENES", "MASCOTAS", "OPTICA",
                            "LISTAS_UTILES", "MAYORES_EDAD", "AGRO", "MEMBRESIAS")));

    private static final Set<String> ACTIVE_CODES = new HashSet<>(MODULES.stream().filter(ModuleInfo::available).map(ModuleInfo::code).toList());

    private final SettingsService settings;
    private final AuditService audit;
    private final com.tiendaposs.users.RoleSeeder roleSeeder;

    public ModulesService(SettingsService settings, AuditService audit, com.tiendaposs.users.RoleSeeder roleSeeder) {
        this.settings = settings;
        this.audit = audit;
        this.roleSeeder = roleSeeder;
    }

    public record ModulesDto(String businessType, List<String> enabled, List<ModuleInfo> modules, List<Profile> profiles,
                             String scalePrefixes, String scaleMode, int scalePluDigits, boolean productPhotos, boolean shareCatalog,
                             boolean catalogSuggestions) {
    }

    public record ModulesRequest(
            @NotBlank String businessType,
            @NotNull List<String> modules,
            @Size(max = 60) String scalePrefixes,
            @Pattern(regexp = "PESO|PRECIO", message = "modo no válido") String scaleMode,
            @Min(value = 4, message = "mínimo 4") @Max(value = 6, message = "máximo 6") Integer scalePluDigits,
            Boolean productPhotos,
            Boolean shareCatalog,
            Boolean catalogSuggestions) {
    }

    public ModulesDto get() {
        StoreSettings s = settings.current();
        return new ModulesDto(s.businessType, s.moduleList(), MODULES, PROFILES, s.scalePrefixes, s.scaleMode, s.scalePluDigits, s.productPhotos, s.shareCatalog,
                s.catalogSuggestions);
    }

    public static Profile profile(String code) {
        return PROFILES.stream().filter(p -> p.code().equals(code)).findFirst()
                .orElseThrow(() -> ApiException.field("businessType", "tipo de negocio no válido"));
    }

    @Transactional
    public ModulesDto update(ModulesRequest r) {
        Profile p = profile(r.businessType());
        for (String m : r.modules()) {
            if (!ACTIVE_CODES.contains(m)) throw ApiException.field("modules", "módulo no disponible: " + m);
        }
        StoreSettings s = settings.current();
        List<String> before = s.moduleList();
        apply(s, p.code(), r.modules());
        if (r.scalePrefixes() != null) {
            String prefixes = r.scalePrefixes().replaceAll("\\s", "");
            if (!prefixes.matches("2\\d(,2\\d)*")) throw ApiException.field("scalePrefixes", "escribe prefijos de 20 a 29 separados por coma");
            s.scalePrefixes = prefixes;
        }
        if (r.scaleMode() != null) s.scaleMode = r.scaleMode();
        if (r.scalePluDigits() != null) s.scalePluDigits = r.scalePluDigits();
        if (r.productPhotos() != null && r.productPhotos() != s.productPhotos) {
            s.productPhotos = r.productPhotos();
            audit.sensitive("CONFIG_MODULOS", "TENANT", s.tenantId, r.productPhotos() ? "Mostrar fotos de productos en la caja" : "Ocultar fotos de productos en la caja");
        }
        if (r.shareCatalog() != null && r.shareCatalog() != s.shareCatalog) {
            s.shareCatalog = r.shareCatalog();
            audit.sensitive("CONFIG_MODULOS", "TENANT", s.tenantId, r.shareCatalog()
                    ? "Sus productos nuevos (sin precios) ayudan al catálogo compartido" : "Dejó de aportar productos al catálogo compartido");
        }
        if (r.catalogSuggestions() != null && r.catalogSuggestions() != s.catalogSuggestions) {
            s.catalogSuggestions = r.catalogSuggestions();
            audit.sensitive("CONFIG_MODULOS", "TENANT", s.tenantId, r.catalogSuggestions()
                    ? "Activó las sugerencias del catálogo al registrar productos" : "Apagó las sugerencias del catálogo al registrar productos");
        }
        List<String> after = s.moduleList();
        // Encender el restaurante crea los roles de mesero y cocina (si la tienda no los tiene).
        roleSeeder.ensureModuleRoles(s.tenantId, after);
        List<String> on = after.stream().filter(x -> !before.contains(x)).toList();
        List<String> off = before.stream().filter(x -> !after.contains(x)).toList();
        audit.sensitive("CONFIG_MODULOS", "TENANT", s.tenantId, "Tipo de negocio: " + p.name()
                + (on.isEmpty() ? "" : ". Activó: " + String.join(", ", on))
                + (off.isEmpty() ? "" : ". Apagó: " + String.join(", ", off)));
        return get();
    }

    /** Aplica el perfil y los módulos (sin auditoría; también lo usa el registro de la tienda). */
    public static void apply(StoreSettings s, String businessType, List<String> modules) {
        s.businessType = businessType;
        boolean fiado = modules.contains("FIADO");
        s.modules = String.join(",", new LinkedHashSet<>(modules.stream().filter(m -> !"FIADO".equals(m) && ACTIVE_CODES.contains(m)).toList()));
        // El módulo manda: fiado encendido = medio de pago "Fiado" disponible (aunque el crédito ya estuviera activo).
        s.creditEnabled = fiado;
        List<String> methods = new ArrayList<>(s.paymentMethodList());
        if (fiado && !methods.contains("FIADO")) methods.add("FIADO");
        if (!fiado) methods.remove("FIADO");
        s.paymentMethods = String.join(",", methods);
        s.updatedAt = Instant.now();
    }

    /** Lanza un error claro si el módulo está apagado. */
    public void require(String module) {
        check(settings.current(), module);
    }

    public static void check(StoreSettings s, String module) {
        if (!s.hasModule(module)) {
            String name = MODULES.stream().filter(m -> m.code().equals(module)).map(ModuleInfo::name).findFirst().orElse(module);
            throw ApiException.conflict("El módulo \"" + name + "\" está apagado. Actívalo en Más → Tipo de negocio y módulos.");
        }
    }
}
