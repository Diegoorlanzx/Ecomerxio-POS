package com.tiendaposs.restaurant;

import com.tiendaposs.audit.AuditService;
import com.tiendaposs.catalog.CatalogRepos.CategoryRepository;
import com.tiendaposs.catalog.CatalogRepos.PresentationRepository;
import com.tiendaposs.catalog.CatalogRepos.ProductRepository;
import com.tiendaposs.catalog.Category;
import com.tiendaposs.catalog.Presentation;
import com.tiendaposs.catalog.Product;
import com.tiendaposs.common.ApiException;
import com.tiendaposs.common.Money;
import com.tiendaposs.pos.AccountAccess;
import com.tiendaposs.pos.PosRepos.SaleLineRepository;
import com.tiendaposs.pos.PosRepos.SaleRepository;
import com.tiendaposs.pos.Sale;
import com.tiendaposs.pos.SaleDtos.*;
import com.tiendaposs.pos.SaleService;
import com.tiendaposs.restaurant.RestaurantRepos.*;
import com.tiendaposs.security.AuthUser;
import com.tiendaposs.security.CurrentUser;
import com.tiendaposs.security.Permission;
import com.tiendaposs.settings.ModulesService;
import com.tiendaposs.settings.SettingsService;
import com.tiendaposs.settings.StoreSettings;
import com.tiendaposs.tenant.TenantContext;
import jakarta.persistence.EntityManager;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Fase 10 — Restaurante. Mesas y salones sobre las cuentas abiertas (una mesa ocupada = una cuenta abierta con mesa),
 * modificadores con precio, platos con nota para la cocina, precuenta, dividir/unir/mover cuentas y propina voluntaria.
 */
@Service
public class RestaurantService {

    private final DiningAreaRepository areas;
    private final DiningTableRepository tables;
    private final ModifierGroupRepository groups;
    private final ModifierOptionRepository options;
    private final SaleRepository sales;
    private final SaleLineRepository lines;
    private final SaleService saleService;
    private final KitchenService kitchen;
    private final ProductRepository products;
    private final PresentationRepository presentations;
    private final CategoryRepository categories;
    private final SettingsService settings;
    private final AuditService audit;
    private final EntityManager em;

    public RestaurantService(DiningAreaRepository areas, DiningTableRepository tables, ModifierGroupRepository groups,
                             ModifierOptionRepository options, SaleRepository sales, SaleLineRepository lines, SaleService saleService,
                             KitchenService kitchen, ProductRepository products, PresentationRepository presentations,
                             CategoryRepository categories, SettingsService settings, AuditService audit, EntityManager em) {
        this.areas = areas;
        this.tables = tables;
        this.groups = groups;
        this.options = options;
        this.sales = sales;
        this.lines = lines;
        this.saleService = saleService;
        this.kitchen = kitchen;
        this.products = products;
        this.presentations = presentations;
        this.categories = categories;
        this.settings = settings;
        this.audit = audit;
        this.em = em;
    }

    private Long tenant() {
        Long t = TenantContext.require();
        ModulesService.check(settings.forTenant(t), "RESTAURANTE");
        return t;
    }

    // =====================================================================
    // Plano: salones, mesas y su estado
    // =====================================================================

    /** mine = el usuario puede abrir la cuenta (el mesero solo abre las suyas, salvo que maneje todas). */
    public record AccountOnTable(Long id, String label, String waiterName, BigDecimal total, int items, int guests, long minutes,
                                 boolean prebill, int ready, int cooking, int pendingToSend, boolean mine, Handoff handoff) {
    }

    /** Lo que el mesero cobró en la mesa y entregó a la caja (null = todavía no). */
    public record Handoff(Instant at, String by, String method, BigDecimal received, BigDecimal total, BigDecimal tip,
                          String tipMethod, String reference, String note) {
        static Handoff of(Sale s) {
            return s.handoffAt == null ? null : new Handoff(s.handoffAt, s.handoffBy, s.handoffMethod, s.handoffReceived, s.handoffTotal,
                    s.handoffTip, s.handoffTipMethod, s.handoffReference, s.handoffNote);
        }
    }

    public record TableDto(Long id, Long areaId, String name, int seats, int sortOrder, String state, List<AccountOnTable> accounts,
                           String qrToken, BigDecimal posX, BigDecimal posY, String shape) {
        static TableDto free(DiningTable tb) {
            return new TableDto(tb.id, tb.areaId, tb.name, tb.seats, tb.sortOrder, "LIBRE", List.of(), tb.qrToken, tb.posX, tb.posY, tb.shape);
        }
    }

    public record AreaDto(Long id, String name, int sortOrder) {
    }

    /** reservations: la próxima reserva de cada mesa (las próximas 3 horas). */
    public record FloorDto(List<AreaDto> areas, List<TableDto> tables, boolean tipsEnabled, BigDecimal tipSuggestedPct,
                           Map<Long, ReservationService.ReservationDto> reservations) {
        public FloorDto with(Map<Long, ReservationService.ReservationDto> r) {
            return new FloorDto(areas, tables, tipsEnabled, tipSuggestedPct, r);
        }
    }

    /**
     * Estado de cada mesa: LIBRE, OCUPADA, POR_COBRAR (se imprimió la precuenta) o LISTO (hay platos listos para llevar).
     */
    @Transactional(readOnly = true)
    public FloorDto floor() {
        Long t = tenant();
        AuthUser me = AccountAccess.requireServe();
        StoreSettings st = settings.forTenant(t);
        Instant now = Instant.now();
        Map<Long, List<Sale>> byTable = sales.findByTenantIdAndStatusInOrderByCreatedAtAsc(t, List.of("ABIERTA")).stream()
                .filter(s -> s.tableId != null).collect(Collectors.groupingBy(s -> s.tableId));
        List<TableDto> out = new ArrayList<>();
        for (DiningTable tb : tables.findByTenantIdAndActiveTrueOrderBySortOrderAscIdAsc(t)) {
            List<AccountOnTable> accs = new ArrayList<>();
            boolean prebill = false, ready = false, handed = false;
            for (Sale s : byTable.getOrDefault(tb.id, List.of())) {
                var ls = lines.findBySaleIdOrderBySortOrderAscIdAsc(s.id);
                int items = ls.stream().map(l -> l.quantity).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(0, RoundingMode.UP).intValue();
                int pending = (int) ls.stream().filter(l -> l.quantity.compareTo(l.sentQty) != 0).count();
                int[] k = kitchen.counts(s.id);
                accs.add(new AccountOnTable(s.id, s.accountLabel, s.userName, s.total, items, s.guests == null ? 0 : s.guests,
                        Duration.between(s.createdAt, now).toMinutes(), s.prebillAt != null, k[0], k[1], pending, AccountAccess.canSee(me, s),
                        Handoff.of(s)));
                prebill |= s.prebillAt != null;
                ready |= k[0] > 0;
                handed |= s.handoffAt != null;
            }
            String state = accs.isEmpty() ? "LIBRE" : ready ? "LISTO" : handed ? "EN_CAJA" : prebill ? "POR_COBRAR" : "OCUPADA";
            out.add(new TableDto(tb.id, tb.areaId, tb.name, tb.seats, tb.sortOrder, state, accs, tb.qrToken, tb.posX, tb.posY, tb.shape));
        }
        List<AreaDto> as = areas.findByTenantIdAndActiveTrueOrderBySortOrderAscIdAsc(t).stream()
                .map(a -> new AreaDto(a.id, a.name, a.sortOrder)).toList();
        return new FloorDto(as, out, st.tipsEnabled, st.tipSuggestedPct, Map.of());
    }

    public record AreaRequest(@NotBlank(message = "ponle un nombre") @Size(max = 60) String name, Integer sortOrder) {
    }

    @Transactional
    public AreaDto saveArea(Long id, AreaRequest r) {
        Long t = tenant();
        CurrentUser.require(Permission.CONFIG_EDITAR);
        DiningArea a = id == null ? new DiningArea() : areas.findByIdAndTenantId(id, t).orElseThrow(() -> ApiException.notFound("Salón no encontrado"));
        a.tenantId = t;
        a.name = r.name().trim();
        if (r.sortOrder() != null) a.sortOrder = r.sortOrder();
        a = areas.save(a);
        return new AreaDto(a.id, a.name, a.sortOrder);
    }

    @Transactional
    public void deleteArea(Long id) {
        Long t = tenant();
        CurrentUser.require(Permission.CONFIG_EDITAR);
        DiningArea a = areas.findByIdAndTenantId(id, t).orElseThrow(() -> ApiException.notFound("Salón no encontrado"));
        a.active = false;
        for (DiningTable tb : tables.findByTenantIdAndActiveTrueOrderBySortOrderAscIdAsc(t)) if (id.equals(tb.areaId)) tb.areaId = null;
    }

    public record TableRequest(@NotBlank(message = "ponle un nombre (Mesa 1, Barra 2…)") @Size(max = 40) String name, Long areaId,
                               @Min(value = 1, message = "mínimo 1 puesto") @Max(value = 40, message = "máximo 40") Integer seats,
                               Integer sortOrder, String shape) {
    }

    public static final Set<String> SHAPES = Set.of("CUADRADA", "REDONDA", "LARGA");

    static String shapeOf(String v) {
        String s = v == null ? "" : v.trim().toUpperCase();
        if (!SHAPES.contains(s)) throw ApiException.field("shape", "forma no válida (cuadrada, redonda o larga)");
        return s;
    }

    @Transactional
    public TableDto saveTable(Long id, TableRequest r) {
        Long t = tenant();
        CurrentUser.require(Permission.CONFIG_EDITAR);
        DiningTable tb = id == null ? new DiningTable() : tables.findByIdAndTenantId(id, t).orElseThrow(() -> ApiException.notFound("Mesa no encontrada"));
        String name = r.name().trim();
        for (DiningTable o : tables.findByTenantIdAndActiveTrueOrderBySortOrderAscIdAsc(t)) {
            if (!o.id.equals(tb.id) && o.name.equalsIgnoreCase(name)) throw ApiException.field("name", "ya hay una mesa con ese nombre");
        }
        if (r.areaId() != null) areas.findByIdAndTenantId(r.areaId(), t).orElseThrow(() -> ApiException.field("areaId", "el salón no existe"));
        Long oldArea = tb.areaId;
        tb.tenantId = t;
        tb.name = name;
        tb.areaId = r.areaId();
        if (r.seats() != null) tb.seats = r.seats();
        if (r.sortOrder() != null) tb.sortOrder = r.sortOrder();
        if (r.shape() != null) tb.shape = shapeOf(r.shape());
        // Cambió de salón: en el plano del nuevo salón se acomoda sola hasta que la muevan.
        if (id != null && !Objects.equals(oldArea, tb.areaId)) tb.posX = tb.posY = null;
        tb = tables.save(tb);
        return TableDto.free(tb);
    }

    public record LayoutItem(@NotNull Long id, @NotNull @DecimalMin("0") @DecimalMax("100") BigDecimal posX,
                             @NotNull @DecimalMin("0") @DecimalMax("100") BigDecimal posY, String shape) {
    }

    public record LayoutRequest(@NotNull @Size(max = 300) List<@Valid LayoutItem> tables) {
    }

    /** Guarda el plano: dónde queda cada mesa en su salón y su forma. Solo cambia las mesas que vienen. */
    @Transactional
    public FloorDto saveLayout(LayoutRequest r) {
        Long t = tenant();
        CurrentUser.require(Permission.CONFIG_EDITAR);
        Map<Long, DiningTable> mine = tables.findByTenantIdAndActiveTrueOrderBySortOrderAscIdAsc(t).stream()
                .collect(Collectors.toMap(x -> x.id, x -> x));
        for (LayoutItem it : r.tables()) {
            DiningTable tb = mine.get(it.id());
            if (tb == null) throw ApiException.notFound("Mesa no encontrada");
            tb.posX = it.posX().setScale(2, RoundingMode.HALF_UP);
            tb.posY = it.posY().setScale(2, RoundingMode.HALF_UP);
            if (it.shape() != null) tb.shape = shapeOf(it.shape());
        }
        tables.saveAll(mine.values());
        audit.log("PLANO_MESAS", "SETTINGS", t, "Organizó el plano de mesas (" + r.tables().size() + " mesas)");
        return floor();
    }

    @Transactional
    public void deleteTable(Long id) {
        Long t = tenant();
        CurrentUser.require(Permission.CONFIG_EDITAR);
        DiningTable tb = tables.findByIdAndTenantId(id, t).orElseThrow(() -> ApiException.notFound("Mesa no encontrada"));
        boolean busy = sales.findByTenantIdAndStatusInOrderByCreatedAtAsc(t, List.of("ABIERTA")).stream().anyMatch(s -> id.equals(s.tableId));
        if (busy) throw ApiException.conflict(tb.name + " tiene una cuenta abierta: cóbrala o muévela antes de quitar la mesa");
        tb.active = false;
    }

    public record OpenTableRequest(@Min(value = 1, message = "mínimo 1 persona") @Max(value = 99) Integer guests) {
    }

    /** Abre la mesa (o devuelve su cuenta si ya está abierta). El mesero queda como responsable de la cuenta. */
    @Transactional
    public SaleDto openTable(Long tableId, OpenTableRequest r) {
        Long t = tenant();
        DiningTable tb = tables.findByIdAndTenantId(tableId, t).filter(x -> x.active).orElseThrow(() -> ApiException.notFound("Mesa no encontrada"));
        Optional<Sale> open = sales.findByTenantIdAndStatusInOrderByCreatedAtAsc(t, List.of("ABIERTA")).stream()
                .filter(s -> tableId.equals(s.tableId)).findFirst();
        if (open.isPresent()) return saleService.getAccount(open.get().id);
        SaleDto dto = saleService.openAccount(new AccountRequest(tb.name, null, null), tb.id);
        Sale s = sales.findById(dto.id()).orElseThrow();
        s.guests = r == null ? null : r.guests();
        sales.save(s);
        return saleService.get(s.id);
    }

    public record MoveRequest(@NotNull Long tableId) {
    }

    /** Cambia la cuenta de mesa (el grupo se pasó a otra). La mesa nueva debe estar libre. */
    @Transactional
    public SaleDto move(Long accountId, MoveRequest r) {
        Long t = tenant();
        Sale s = openAccount(accountId, t);
        AccountAccess.check(s);
        DiningTable tb = tables.findByIdAndTenantId(r.tableId(), t).filter(x -> x.active).orElseThrow(() -> ApiException.notFound("Mesa no encontrada"));
        boolean busy = sales.findByTenantIdAndStatusInOrderByCreatedAtAsc(t, List.of("ABIERTA")).stream()
                .anyMatch(o -> tb.id.equals(o.tableId) && !o.id.equals(s.id));
        if (busy) throw ApiException.conflict(tb.name + " está ocupada: usa \"Unir\" para juntar las cuentas");
        String old = s.accountLabel;
        s.tableId = tb.id;
        s.accountLabel = tb.name;
        sales.save(s);
        audit.log("MESA_MOVIDA", "SALE", s.id, "Pasó la cuenta de " + old + " a " + tb.name);
        return saleService.get(s.id);
    }

    public record MergeRequest(@NotNull Long intoAccountId) {
    }

    public SaleDto merge(Long accountId, MergeRequest r) {
        tenant();
        return saleService.mergeAccounts(accountId, r.intoAccountId());
    }

    public record SplitRequest(@NotEmpty(message = "elige qué productos pasan a la otra cuenta") List<SaleService.SplitLine> lines) {
    }

    public SaleDto split(Long accountId, SplitRequest r) {
        tenant();
        return saleService.splitAccount(accountId, r.lines());
    }

    public record SplitEqualRequest(@NotNull @Min(value = 2, message = "mínimo 2 partes") @Max(value = 20, message = "máximo 20 partes") Integer parts) {
    }

    /** Divide la cuenta en partes iguales: cada persona queda con su propia cuenta para pagar y pedir su comprobante. */
    public SaleDto splitEqual(Long accountId, SplitEqualRequest r) {
        tenant();
        return saleService.splitEqual(accountId, r.parts());
    }

    /** Precuenta: la mesa queda "por cobrar" (el comprobante se imprime con la vista de recibo de la cuenta). */
    @Transactional
    public SaleDto prebill(Long accountId) {
        Long t = tenant();
        Sale s = openAccount(accountId, t);
        AccountAccess.check(s);
        s.prebillAt = Instant.now();
        sales.save(s);
        audit.log("PRECUENTA", "SALE", s.id, "Imprimió la precuenta de " + s.accountLabel + " por " + Money.fmt(s.total));
        return saleService.get(s.id);
    }

    public record HandoffRequest(@NotBlank(message = "elige cómo pagó el cliente") String method,
                                 @DecimalMin(value = "0", message = "no puede ser negativo") BigDecimal received,
                                 @DecimalMin(value = "0", message = "no puede ser negativa") BigDecimal tip, String tipMethod,
                                 @Size(max = 80) String reference, @Size(max = 200) String note) {
    }

    /**
     * El mesero cobró en la mesa y entrega a la caja: queda anotado cómo pagó el cliente, con cuánto (efectivo), la
     * propina y una nota. La venta NO se cierra aquí: la caja la confirma con su turno abierto, con los datos ya puestos.
     */
    @Transactional
    public SaleDto handoff(Long accountId, HandoffRequest r) {
        Long t = tenant();
        Sale s = openAccount(accountId, t);
        AccountAccess.check(s);
        if (lines.findBySaleIdOrderBySortOrderAscIdAsc(s.id).isEmpty()) throw ApiException.conflict("La cuenta está vacía");
        StoreSettings st = settings.forTenant(t);
        String method = r.method().trim().toUpperCase();
        if ("FIADO".equals(method)) throw ApiException.field("method", "el fiado lo registra la caja con los datos del cliente");
        if (!st.paymentMethodList().contains(method)) throw ApiException.field("method", "la tienda no recibe ese medio de pago");
        BigDecimal tip = r.tip() == null ? BigDecimal.ZERO : r.tip().setScale(2, RoundingMode.HALF_UP);
        String tipMethod = null;
        if (tip.signum() > 0) {
            if (!st.tipsEnabled) throw ApiException.field("tip", "la tienda no recibe propinas");
            tipMethod = r.tipMethod() == null || r.tipMethod().isBlank() ? method : r.tipMethod().trim().toUpperCase();
            if ("FIADO".equals(tipMethod) || !st.paymentMethodList().contains(tipMethod)) throw ApiException.field("tip", "medio de la propina no válido");
        }
        BigDecimal received = r.received() == null ? s.total : r.received().setScale(2, RoundingMode.HALF_UP);
        if ("EFECTIVO".equals(method)) {
            BigDecimal needed = s.total.add("EFECTIVO".equals(tipMethod) ? tip : BigDecimal.ZERO);
            if (received.compareTo(needed) < 0) throw ApiException.field("received", "lo recibido no alcanza: faltan " + Money.fmt(needed.subtract(received)));
        } else {
            received = s.total;
        }
        AuthUser me = AccountAccess.requireServe();
        s.handoffAt = Instant.now();
        s.handoffBy = me.fullName();
        s.handoffMethod = method;
        s.handoffReceived = received;
        s.handoffTotal = s.total;
        s.handoffTip = tip.signum() > 0 ? tip : null;
        s.handoffTipMethod = tipMethod;
        s.handoffReference = r.reference() == null || r.reference().isBlank() ? null : r.reference().trim();
        s.handoffNote = r.note() == null || r.note().isBlank() ? null : r.note().trim();
        if (s.prebillAt == null) s.prebillAt = s.handoffAt;
        sales.save(s);
        audit.log("CUENTA_A_CAJA", "SALE", s.id, "Entregó a caja " + s.accountLabel + " por " + Money.fmt(s.total) + " (" + method.toLowerCase()
                + ("EFECTIVO".equals(method) ? ", recibió " + Money.fmt(received) : "") + (tip.signum() > 0 ? ", propina " + Money.fmt(tip) : "") + ")");
        return saleService.get(s.id);
    }

    /** Deshace la entrega a caja (el cliente cambió de medio de pago o pidió algo más). */
    @Transactional
    public SaleDto cancelHandoff(Long accountId) {
        Long t = tenant();
        Sale s = openAccount(accountId, t);
        AccountAccess.check(s);
        if (s.handoffAt == null) return saleService.get(s.id);
        s.handoffAt = null;
        s.handoffBy = s.handoffMethod = s.handoffTipMethod = s.handoffReference = s.handoffNote = null;
        s.handoffReceived = s.handoffTotal = s.handoffTip = null;
        sales.save(s);
        audit.log("CUENTA_A_CAJA_DESHECHA", "SALE", s.id, "Deshizo la entrega a caja de " + s.accountLabel);
        return saleService.get(s.id);
    }

    public record HandoffItem(Long accountId, String label, String waiterName, BigDecimal total, Handoff handoff) {
    }

    /** Cuentas que los meseros entregaron a la caja y esperan que la caja confirme el cobro (las más viejas primero). */
    @Transactional(readOnly = true)
    public List<HandoffItem> handoffs() {
        Long t = tenant();
        CurrentUser.require(Permission.POS_VENDER);
        return sales.findByTenantIdAndStatusInOrderByCreatedAtAsc(t, List.of("ABIERTA")).stream()
                .filter(s -> s.handoffAt != null)
                .sorted(Comparator.comparing((Sale s) -> s.handoffAt))
                .map(s -> new HandoffItem(s.id, s.accountLabel, s.userName, s.total, Handoff.of(s)))
                .toList();
    }

    private Sale openAccount(Long id, Long t) {
        Sale s = sales.findById(id).filter(x -> t.equals(x.tenantId)).orElseThrow(() -> ApiException.notFound("La cuenta ya no existe"));
        if (!"ABIERTA".equals(s.status)) throw ApiException.conflict("Esa cuenta ya no está abierta");
        return s;
    }

    // =====================================================================
    // Platos con modificadores
    // =====================================================================

    public record DishRequest(@NotNull Long presentationId,
                              @NotNull @DecimalMin(value = "0.001", message = "la cantidad debe ser mayor que cero") BigDecimal quantity,
                              List<Long> modifierIds, @Size(max = 200) String note, List<String> approvals) {
    }

    /**
     * Agrega un plato: valida los modificadores contra los grupos del producto (mínimos y máximos) y suma su precio al
     * precio del plato. El precio lo calcula el servidor, nunca la caja.
     */
    @Transactional
    public SaleDto addDish(Long accountId, DishRequest r) {
        Long t = tenant();
        Presentation pr = presentations.findByIdAndTenantId(r.presentationId(), t).orElseThrow(() -> ApiException.notFound("Producto no encontrado"));
        Product p = products.findByIdAndTenantId(pr.productId, t).orElseThrow();
        List<ModifierOption> chosen = validateOptions(t, p, r.modifierIds());
        BigDecimal extra = chosen.stream().map(o -> o.price).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal unitPrice = extra.signum() > 0 ? pr.price.add(extra).setScale(2, RoundingMode.HALF_UP) : null;
        return saleService.addDishLine(accountId, new LineRequest(pr.id, r.quantity(), unitPrice, null), r.approvals(),
                modifiersText(chosen), r.note(), modifierStock(chosen));
    }

    /** Lo mismo a partir de los ids de las opciones (pedido en línea). */
    public String modifierStockFor(Long t, List<Long> optionIds) {
        if (optionIds == null || optionIds.isEmpty()) return null;
        return modifierStock(options.findByIdInAndTenantId(optionIds, t));
    }

    /** Lo que descuentan del inventario las opciones elegidas (la gaseosa a elección), por cada plato. */
    public static String modifierStock(Collection<ModifierOption> chosen) {
        String v = chosen.stream().filter(o -> o.productId != null && o.productQty != null && o.productQty.signum() > 0)
                .map(o -> o.productId + ":" + o.productQty.stripTrailingZeros().toPlainString()).collect(Collectors.joining(","));
        return v.isEmpty() ? null : v;
    }

    /**
     * Valida las opciones elegidas para un producto contra sus grupos (mínimos, máximos, que apliquen) y devuelve las
     * opciones en orden. La usan el plato en la mesa y el pedido en línea.
     */
    public List<ModifierOption> validateOptions(Long t, Product p, List<Long> modifierIds) {
        List<Long> ids = modifierIds == null ? List.of() : modifierIds.stream().distinct().toList();
        List<ModifierOption> chosen = ids.isEmpty() ? List.of() : options.findByIdInAndTenantId(ids, t);
        if (chosen.size() != ids.size()) throw ApiException.field("modifierIds", "una opción ya no existe");
        Map<Long, ModifierGroup> gs = new LinkedHashMap<>();
        for (Long gid : productGroups(p.id)) groups.findByIdAndTenantId(gid, t).filter(g -> g.active).ifPresent(g -> gs.put(g.id, g));
        for (ModifierOption o : chosen) {
            if (!gs.containsKey(o.groupId) || !o.active) throw ApiException.field("modifierIds", o.name + " no aplica a " + p.name);
        }
        for (ModifierGroup g : gs.values()) {
            long n = chosen.stream().filter(o -> o.groupId.equals(g.id)).count();
            if (n < g.minSelect) throw ApiException.field("modifierIds", "elige " + (g.minSelect == 1 ? "una opción" : g.minSelect + " opciones") + " de \"" + g.name + "\" en " + p.name);
            if (g.maxSelect > 0 && n > g.maxSelect) throw ApiException.field("modifierIds", "en \"" + g.name + "\" se eligen máximo " + g.maxSelect);
        }
        List<Long> order = new ArrayList<>(gs.keySet());
        return chosen.stream().sorted(Comparator.comparing((ModifierOption o) -> order.indexOf(o.groupId)).thenComparing(o -> o.sortOrder)).toList();
    }

    /** Texto de las opciones para la cuenta y la cocina: "Término medio · Extra queso (+$3.000)". */
    public static String modifiersText(List<ModifierOption> chosen) {
        String mods = chosen.stream().map(o -> o.name + (o.price.signum() > 0 ? " (+" + Money.fmt(o.price) + ")" : "")).collect(Collectors.joining(" · "));
        return mods.isEmpty() ? null : mods;
    }

    /** Grupos de opciones de cada producto (para la tienda en línea). */
    @SuppressWarnings("unchecked")
    public Map<Long, List<Long>> groupsByProduct(Long t) {
        Map<Long, List<Long>> out = new HashMap<>();
        for (Object[] row : (List<Object[]>) em.createNativeQuery("""
                        select pmg.product_id, pmg.group_id from product_modifier_groups pmg join modifier_groups g on g.id = pmg.group_id
                        where g.tenant_id = :t and g.active order by pmg.sort_order, pmg.group_id""").setParameter("t", t).getResultList()) {
            out.computeIfAbsent(((Number) row[0]).longValue(), k -> new ArrayList<>()).add(((Number) row[1]).longValue());
        }
        return out;
    }

    // =====================================================================
    // Modificadores (configuración)
    // =====================================================================

    public record OptionDto(Long id, String name, BigDecimal price, int sortOrder, Long productId, String productName, BigDecimal productQty) {
    }

    public record GroupDto(Long id, String name, int minSelect, int maxSelect, int sortOrder, List<OptionDto> options, List<Long> productIds) {
    }

    @SuppressWarnings("unchecked")
    private List<Long> productGroups(Long productId) {
        return ((List<Number>) em.createNativeQuery("select group_id from product_modifier_groups where product_id = :p order by sort_order, group_id")
                .setParameter("p", productId).getResultList()).stream().map(Number::longValue).toList();
    }

    @Transactional(readOnly = true)
    public List<GroupDto> modifiers() {
        return modifiersFor(tenant());
    }

    /** Mesa por el código de su QR (la tienda en línea). */
    @Transactional(readOnly = true)
    public DiningTable tableByQr(Long t, String token) {
        return tables.findByTenantIdAndQrTokenAndActiveTrue(t, token == null ? "" : token.trim())
                .orElseThrow(() -> ApiException.notFound("No encontramos esa mesa. Pídele al mesero el código de nuevo."));
    }

    /** Cambia el código QR de una mesa (si alguien se llevó la foto del QR y hace pedidos falsos). */
    @Transactional
    public TableDto newQr(Long id) {
        Long t = tenant();
        CurrentUser.require(Permission.CONFIG_EDITAR);
        DiningTable tb = tables.findByIdAndTenantId(id, t).orElseThrow(() -> ApiException.notFound("Mesa no encontrada"));
        tb.qrToken = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        audit.log("MESA_QR", "TABLE", tb.id, "Cambió el código QR de " + tb.name);
        return TableDto.free(tb);
    }

    /** Grupos de opciones de una tienda (sin revisar sesión: lo usa también la tienda en línea). */
    @SuppressWarnings("unchecked")
    @Transactional(readOnly = true)
    public List<GroupDto> modifiersFor(Long t) {
        Map<Long, String> names = new HashMap<>();
        Map<Long, List<OptionDto>> opts = options.findByTenantIdAndActiveTrueOrderBySortOrderAscIdAsc(t).stream()
                .collect(Collectors.groupingBy(o -> o.groupId, LinkedHashMap::new,
                        Collectors.mapping(o -> new OptionDto(o.id, o.name, o.price, o.sortOrder, o.productId,
                                o.productId == null ? null : names.computeIfAbsent(o.productId, id -> products.findById(id).map(x -> x.name).orElse(null)),
                                o.productQty), Collectors.toList())));
        Map<Long, List<Long>> prods = new HashMap<>();
        for (Object[] row : (List<Object[]>) em.createNativeQuery("""
                        select pmg.group_id, pmg.product_id from product_modifier_groups pmg join modifier_groups g on g.id = pmg.group_id
                        where g.tenant_id = :t order by pmg.sort_order""").setParameter("t", t).getResultList()) {
            prods.computeIfAbsent(((Number) row[0]).longValue(), k -> new ArrayList<>()).add(((Number) row[1]).longValue());
        }
        return groups.findByTenantIdAndActiveTrueOrderBySortOrderAscIdAsc(t).stream()
                .map(g -> new GroupDto(g.id, g.name, g.minSelect, g.maxSelect, g.sortOrder, opts.getOrDefault(g.id, List.of()),
                        prods.getOrDefault(g.id, List.of()))).toList();
    }

    /** productId: lo que sale del inventario al elegir la opción (gaseosa a elección), productQty por plato. */
    public record OptionRequest(Long id, @NotBlank(message = "ponle un nombre a la opción") @Size(max = 60) String name,
                                @DecimalMin(value = "0", message = "no puede ser negativo") BigDecimal price,
                                Long productId, @DecimalMin(value = "0.001", message = "la cantidad debe ser mayor que cero") BigDecimal productQty) {
    }

    public record GroupRequest(@NotBlank(message = "ponle un nombre (Término, Adiciones…)") @Size(max = 60) String name,
                               @Min(0) Integer minSelect, @Min(0) Integer maxSelect,
                               @NotEmpty(message = "agrega al menos una opción") List<@Valid OptionRequest> options,
                               List<Long> productIds) {
    }

    @Transactional
    public GroupDto saveGroup(Long id, GroupRequest r) {
        Long t = tenant();
        CurrentUser.require(Permission.PRODUCTOS_EDITAR);
        ModifierGroup g = id == null ? new ModifierGroup() : groups.findByIdAndTenantId(id, t).orElseThrow(() -> ApiException.notFound("Grupo no encontrado"));
        int min = r.minSelect() == null ? 0 : r.minSelect();
        int max = r.maxSelect() == null ? 1 : r.maxSelect();
        if (max > 0 && min > max) throw ApiException.field("minSelect", "el mínimo no puede ser mayor que el máximo");
        if (min > r.options().size()) throw ApiException.field("minSelect", "hay menos opciones que el mínimo");
        g.tenantId = t;
        g.name = r.name().trim();
        g.minSelect = min;
        g.maxSelect = max;
        g = groups.save(g);
        // Opciones: se actualizan las que vienen, se desactivan las que no.
        Map<Long, ModifierOption> current = new HashMap<>();
        for (ModifierOption o : options.findByGroupIdOrderBySortOrderAscIdAsc(g.id)) current.put(o.id, o);
        Set<Long> keep = new HashSet<>();
        int order = 0;
        for (OptionRequest or : r.options()) {
            ModifierOption o = or.id() != null && current.containsKey(or.id()) ? current.get(or.id()) : new ModifierOption();
            o.tenantId = t;
            o.groupId = g.id;
            o.name = or.name().trim();
            o.price = or.price() == null ? BigDecimal.ZERO : or.price().setScale(2, RoundingMode.HALF_UP);
            if (or.productId() != null) {
                Product op = products.findByIdAndTenantId(or.productId(), t).orElseThrow(() -> ApiException.field("options", "el producto de \"" + or.name() + "\" no existe"));
                if ("COMBO".equals(op.productType) || "PADRE".equals(op.productType)) {
                    throw ApiException.field("options", "\"" + or.name() + "\" debe descontar un producto simple, no un combo ni un producto con variantes");
                }
            }
            o.productId = or.productId();
            o.productQty = or.productQty() == null ? BigDecimal.ONE : or.productQty().setScale(3, RoundingMode.HALF_UP);
            o.sortOrder = order++;
            o.active = true;
            o = options.save(o);
            keep.add(o.id);
        }
        for (ModifierOption o : current.values()) if (!keep.contains(o.id)) o.active = false;
        if (r.productIds() != null) {
            em.createNativeQuery("delete from product_modifier_groups where group_id = :g").setParameter("g", g.id).executeUpdate();
            for (Long pid : new LinkedHashSet<>(r.productIds())) {
                products.findByIdAndTenantId(pid, t).orElseThrow(() -> ApiException.field("productIds", "un producto no existe"));
                em.createNativeQuery("insert into product_modifier_groups (product_id, group_id, sort_order) values (:p, :g, :o)")
                        .setParameter("p", pid).setParameter("g", g.id).setParameter("o", g.sortOrder).executeUpdate();
            }
        }
        audit.log("MODIFICADORES", "MODIFIER_GROUP", g.id, "Guardó el grupo de modificadores \"" + g.name + "\" (" + keep.size() + " opciones)");
        final Long gid = g.id;
        return modifiers().stream().filter(x -> x.id().equals(gid)).findFirst().orElseThrow();
    }

    @Transactional
    public void deleteGroup(Long id) {
        Long t = tenant();
        CurrentUser.require(Permission.PRODUCTOS_EDITAR);
        ModifierGroup g = groups.findByIdAndTenantId(id, t).orElseThrow(() -> ApiException.notFound("Grupo no encontrado"));
        g.active = false;
        em.createNativeQuery("delete from product_modifier_groups where group_id = :g").setParameter("g", g.id).executeUpdate();
    }

    // =====================================================================
    // Estaciones (cocina / bar) por categoría y producto
    // =====================================================================

    public record StationCategoryDto(Long id, String name, String station) {
    }

    @Transactional(readOnly = true)
    public List<StationCategoryDto> stations() {
        Long t = tenant();
        return categories.findByTenantIdOrderBySortOrderAscNameAsc(t).stream()
                .map(c -> new StationCategoryDto(c.id, c.name, c.station)).toList();
    }

    public record StationsRequest(Map<Long, String> categories) {
    }

    @Transactional
    public List<StationCategoryDto> saveStations(StationsRequest r) {
        Long t = tenant();
        CurrentUser.require(Permission.CONFIG_EDITAR);
        if (r.categories() != null) {
            for (Map.Entry<Long, String> e : r.categories().entrySet()) {
                Category c = categories.findByIdAndTenantId(e.getKey(), t).orElseThrow(() -> ApiException.notFound("Categoría no encontrada"));
                c.station = normalizeStation(e.getValue());
            }
        }
        return stations();
    }

    public static String normalizeStation(String v) {
        if (v == null || v.isBlank()) return null;
        String s = v.trim().toUpperCase();
        if (!KitchenService.STATIONS.contains(s)) throw ApiException.field("station", "elige Cocina o Bar");
        return s;
    }

    @Transactional
    public void saveTipSettings(boolean enabled, BigDecimal pct) {
        Long t = tenant();
        CurrentUser.require(Permission.CONFIG_EDITAR);
        StoreSettings st = settings.forTenant(t);
        st.tipsEnabled = enabled;
        st.tipSuggestedPct = pct == null ? BigDecimal.TEN : pct.setScale(2, RoundingMode.HALF_UP);
        em.merge(st);
        audit.log("PROPINAS", "SETTINGS", t, "Propina voluntaria " + (enabled ? "sugerida al " + st.tipSuggestedPct.stripTrailingZeros().toPlainString() + " %" : "desactivada"));
    }

    // =====================================================================
    // Cobro con propina voluntaria
    // =====================================================================

    public record TipRequest(@DecimalMin(value = "0", message = "no puede ser negativa") BigDecimal amount, String method) {
    }

    public record CheckoutRequest(@NotNull @Valid AccountCheckoutRequest checkout, @Valid TipRequest tip) {
    }

    /**
     * Cobra la cuenta y registra la propina voluntaria aparte del total (no es venta ni lleva impuestos). La propina en
     * efectivo entra a la gaveta, se suma al esperado del turno y se descuenta del cambio que se devuelve.
     */
    @Transactional
    public SaleDto checkout(Long accountId, CheckoutRequest r) {
        Long t = tenant();
        StoreSettings st = settings.forTenant(t);
        BigDecimal tip = r.tip() == null || r.tip().amount() == null ? BigDecimal.ZERO : r.tip().amount().setScale(2, RoundingMode.HALF_UP);
        String method = null;
        if (tip.signum() > 0) {
            if (!st.tipsEnabled) throw ApiException.field("tip", "la tienda no recibe propinas");
            method = r.tip().method() == null ? "EFECTIVO" : r.tip().method().trim().toUpperCase();
            if ("FIADO".equals(method) || !st.paymentMethodList().contains(method)) throw ApiException.field("tip", "medio de la propina no válido");
        }
        SaleDto dto = saleService.checkoutAccount(accountId, r.checkout());
        if (tip.signum() > 0) {
            Sale s = sales.findById(dto.id()).orElseThrow();
            s.tipAmount = tip;
            s.tipMethod = method;
            if ("EFECTIVO".equals(method)) saleService.takeCashTipFromChange(s, tip);
            sales.save(s);
            audit.log("PROPINA", "SALE", s.id, "Propina voluntaria de " + Money.fmt(tip) + " por " + method.toLowerCase() + " en la venta #" + s.number);
            return saleService.get(s.id);
        }
        return dto;
    }
}
