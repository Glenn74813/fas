package ph.gov.pcso.fas.inventory.internal;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Item categories, the centralized item master and warehouses (TOR 23.3, 23.8, 23.16, 23.25). A category's costing
 * method changes only with approval ({@value #COSTING_WORKFLOW}) and only while none of its items is in stock, so one
 * method values every layer of an item (TOR 23.14, 23.15); every change is audited.
 */
@Service
class MasterDataService {

    static final String MODULE = "inventory";
    static final String READ = "inv:read";
    static final String MANAGE = "inv:item:manage";
    static final String COSTING_WORKFLOW = "INV_COSTING";
    private static final Set<String> METHODS = Set.of(Costing.FIFO, Costing.WEIGHTED_AVERAGE);
    private static final Pattern CODE = Pattern.compile("^[A-Z0-9][A-Z0-9._-]{0,49}$");

    private final ItemCategoryRepository categories;
    private final ItemRepository items;
    private final WarehouseRepository warehouses;
    private final StockBalanceRepository balances;
    private final OrgDirectory org;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final BusinessClock clock;
    private final AuditTrail audit;

    MasterDataService(ItemCategoryRepository categories, ItemRepository items, WarehouseRepository warehouses, StockBalanceRepository balances,
            OrgDirectory org, WorkflowApi workflow, AccessGuard access, BusinessClock clock, AuditTrail audit) {
        this.categories = categories;
        this.items = items;
        this.warehouses = warehouses;
        this.balances = balances;
        this.org = org;
        this.workflow = workflow;
        this.access = access;
        this.clock = clock;
        this.audit = audit;
    }

    // --- categories ---

    record CategoryView(UUID id, String code, String name, String costingMethod, String pendingMethod, String pendingReason) {
    }

    @Transactional(readOnly = true)
    public List<CategoryView> categories() {
        access.requireAny(READ); // shared reference data (Inc 166)
        return categories.findAllByOrderByCodeAsc().stream().map(MasterDataService::view).toList();
    }

    @Transactional
    public CategoryView createCategory(String code, String name, String method) {
        access.require(MANAGE);
        var c = code(code, "Category code");
        if (categories.findByCode(c).isPresent()) {
            throw new Errors.Conflict("CATEGORY_EXISTS", "Category " + c + " already exists");
        }
        var m = method(method);
        var cat = categories.save(new ItemCategory(c, required(name, "name"), m, clock.now()));
        audit.record(AuditEntry.of(MODULE, "categories", "CATEGORY_CREATED").object("ItemCategory", c).after(Map.of("costingMethod", m)).build());
        return view(cat);
    }

    /** Requests a change of the costing method; refused while any item of the category is in stock (TOR 23.14). */
    @Transactional
    public CategoryView requestCostingChange(UUID id, String method, String reason) {
        access.require(MANAGE);
        var cat = categories.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Category"));
        var m = method(method);
        if (m.equals(cat.getCostingMethod())) {
            throw new Errors.RuleViolation("SAME_METHOD", "The category already uses " + m);
        }
        if (balances.quantityInCategory(cat.getId()).signum() > 0) {
            throw new Errors.RuleViolation("STOCK_ON_HAND", "Items of " + cat.getCode() + " are in stock; the costing method can change only when none is");
        }
        cat.changeRequested(m, required(reason, "reason"));
        workflow.start(new WorkflowApi.StartRequest(COSTING_WORKFLOW, cat.getPublicId().toString(), "Costing method of " + cat.getCode() + ": "
                + cat.getCostingMethod() + " → " + m, null, null, null, null, Set.of()));
        audit.record(AuditEntry.of(MODULE, "categories", "COSTING_CHANGE_REQUESTED").object("ItemCategory", cat.getCode()).severity(AuditEntry.Severity.MEDIUM)
                .reason(reason).before(Map.of("costingMethod", cat.getCostingMethod())).after(Map.of("costingMethod", m)).build());
        return view(cat);
    }

    @Transactional
    void completeCostingChange(WorkflowEvents.InstanceCompleted e) {
        var cat = categories.findByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        var approved = e.outcome() == WorkflowEvents.Outcome.APPROVED;
        if (approved && balances.quantityInCategory(cat.getId()).signum() > 0) {
            throw new Errors.RuleViolation("STOCK_ON_HAND", "Items of " + cat.getCode() + " were received meanwhile; the method cannot change");
        }
        var before = cat.getCostingMethod();
        cat.changeDecided(approved);
        audit.record(AuditEntry.of(MODULE, "categories", approved ? "COSTING_METHOD_CHANGED" : "COSTING_CHANGE_REFUSED").object("ItemCategory", cat.getCode())
                .severity(AuditEntry.Severity.HIGH).reason(e.reason()).before(Map.of("costingMethod", before))
                .after(Map.of("costingMethod", cat.getCostingMethod())).build());
    }

    // --- items ---

    /** {@code stocked}: kept in stock (default); false for property, non-stock supplies and services that are only catalogued. */
    record ItemInput(String itemCode, String name, String description, String categoryCode, String unit, BigDecimal reorderPoint, BigDecimal criticalLevel,
            Boolean active, Boolean stocked, String standardCode) {
        ItemInput(String itemCode, String name, String description, String categoryCode, String unit, BigDecimal reorderPoint, BigDecimal criticalLevel,
                Boolean active) {
            this(itemCode, name, description, categoryCode, unit, reorderPoint, criticalLevel, active, null, null);
        }
    }

    record ItemView(UUID id, String itemCode, String name, String description, String categoryCode, String costingMethod, String unit,
            BigDecimal reorderPoint, BigDecimal criticalLevel, boolean active, BigDecimal onHand, BigDecimal value, String stockLevel,
            boolean stocked, String standardCode) {
    }

    @Transactional(readOnly = true)
    public List<ItemView> items() {
        var visible = access.requireAny(READ); // the catalogue is shared; on-hand figures are the user's offices' (Inc 166)
        var units = new java.util.HashMap<Long, Long>();
        return items.findAllByOrderByItemCodeAsc().stream().map(i -> view(i, visible, units)).toList();
    }

    /** On-hand quantity by item code, e.g. for a purchase request (TOR 23.12). */
    @Transactional(readOnly = true)
    public Optional<ItemView> item(String itemCode) {
        var visible = access.requireAny(READ);
        var units = new java.util.HashMap<Long, Long>();
        return items.findByItemCode(itemCode.trim().toUpperCase(Locale.ROOT)).map(i -> view(i, visible, units));
    }

    @Transactional
    public ItemView saveItem(UUID id, ItemInput in) {
        access.require(MANAGE);
        Item item;
        Map<String, Object> before = null;
        if (id == null) {
            var c = code(in.itemCode(), "Item code");
            if (items.findByItemCode(c).isPresent()) {
                throw new Errors.Conflict("ITEM_EXISTS", "Item " + c + " already exists");
            }
            item = new Item(c, clock.now());
        } else {
            item = items.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Item"));
            before = snapshot(item);
        }
        var cat = categories.findByCode(in.categoryCode() == null ? "" : in.categoryCode().trim().toUpperCase(Locale.ROOT))
                .orElseThrow(() -> new Errors.RuleViolation("UNKNOWN_CATEGORY", "Choose the item's category"));
        if (id != null && item.getCategoryId() != cat.getId() && balances.findByItemId(item.getId()).stream().anyMatch(b -> b.getQuantity().signum() > 0)) {
            throw new Errors.RuleViolation("STOCK_ON_HAND", "The item is in stock; its category (and so its costing and accounts) cannot change");
        }
        if (negative(in.reorderPoint()) || negative(in.criticalLevel())) {
            throw new Errors.RuleViolation("INVALID_LEVEL", "Reorder point and critical level cannot be negative");
        }
        var stocked = in.stocked() == null ? (id == null || item.isStocked()) : in.stocked();
        if (!stocked && id != null && balances.findByItemId(item.getId()).stream().anyMatch(b -> b.getQuantity().signum() > 0)) {
            throw new Errors.RuleViolation("STOCK_ON_HAND", "The item is in stock; issue or adjust its stock before it stops being stocked");
        }
        var standard = blank(in.standardCode()) == null ? null : in.standardCode().trim().toUpperCase(Locale.ROOT);
        if (standard != null && (standard.length() > 50 || !standard.matches("[A-Z0-9][A-Z0-9._/-]*"))) {
            throw new Errors.RuleViolation("INVALID_STANDARD_CODE", "A standard code is up to 50 letters, digits, dots, dashes or slashes");
        }
        final var self = item;
        if (standard != null && items.findByStandardCode(standard).filter(o -> !o.getId().equals(self.getId())).isPresent()) {
            throw new Errors.Conflict("STANDARD_CODE_TAKEN", "Another item already has the standard code " + standard);
        }
        item.update(required(in.name(), "name"), blank(in.description()), cat.getId(), required(in.unit(), "unit of measure"), in.reorderPoint(),
                in.criticalLevel(), in.active() == null || in.active(), clock.now());
        item.coding(stocked, standard);
        item = items.save(item);
        audit.record(AuditEntry.of(MODULE, "items", before == null ? "ITEM_CREATED" : "ITEM_UPDATED").object("Item", item.getItemCode()).before(before)
                .after(snapshot(item)).build());
        return view(item);
    }

    // --- warehouses ---

    record WarehouseInput(String code, String name, UUID orgUnitId, String parentCode, Boolean active) {
    }

    record WarehouseView(UUID id, String code, String name, String orgUnitCode, String parentCode, boolean active) {
    }

    @Transactional(readOnly = true)
    public List<WarehouseView> warehouses() {
        access.requireAny(READ); // every warehouse, as reference data: transfers go to other offices' warehouses (Inc 166)
        return warehouses.findAllByOrderByCodeAsc().stream().map(this::view).toList();
    }

    @Transactional
    public WarehouseView saveWarehouse(UUID id, WarehouseInput in) {
        access.require(MANAGE);
        var w = id == null ? new Warehouse(code(in.code(), "Warehouse code"), clock.now())
                : warehouses.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Warehouse"));
        if (id == null && warehouses.findByCode(w.getCode()).isPresent()) {
            throw new Errors.Conflict("WAREHOUSE_EXISTS", "Warehouse " + w.getCode() + " already exists");
        }
        var unit = in.orgUnitId() == null ? Optional.<OrgDirectory.UnitRef>empty() : org.unitOn(in.orgUnitId(), clock.today());
        if (unit.isEmpty()) {
            throw new Errors.RuleViolation("UNKNOWN_ORG_UNIT", "Choose the office the warehouse belongs to");
        }
        Long parent = null;
        if (in.parentCode() != null && !in.parentCode().isBlank()) {
            var p = warehouses.findByCode(in.parentCode().trim().toUpperCase(Locale.ROOT)).orElseThrow(() -> new Errors.NotFound("Parent warehouse"));
            for (var cur = p; cur != null; cur = cur.getParentId() == null ? null : warehouses.findById(cur.getParentId()).orElse(null)) {
                if (cur.getCode().equals(w.getCode())) {
                    throw new Errors.RuleViolation("CYCLE", "A warehouse cannot be under itself");
                }
            }
            parent = p.getId();
        }
        w.update(required(in.name(), "name"), unit.get().id(), parent, in.active() == null || in.active());
        w = warehouses.save(w);
        audit.record(AuditEntry.of(MODULE, "warehouses", id == null ? "WAREHOUSE_CREATED" : "WAREHOUSE_UPDATED").object("Warehouse", w.getCode()).build());
        return view(w);
    }

    // --- views ---

    private static CategoryView view(ItemCategory c) {
        return new CategoryView(c.getPublicId(), c.getCode(), c.getName(), c.getCostingMethod(), c.getPendingMethod(), c.getPendingReason());
    }

    ItemView view(Item i) {
        return view(i, ph.gov.pcso.fas.shared.security.DataScope.all(), new java.util.HashMap<>());
    }

    /** With on-hand quantity and value over the warehouses and funds of {@code visible} only. */
    private ItemView view(Item i, ph.gov.pcso.fas.shared.security.DataScope visible, Map<Long, Long> units) {
        var cat = categories.findById(i.getCategoryId()).orElseThrow();
        var bals = balances.findByItemId(i.getId()).stream().filter(b -> visible.everything() || visible.allows(units.computeIfAbsent(b.getWarehouseId(),
                w -> warehouses.findById(w).map(Warehouse::getOrgUnitId).orElse(null)), b.getFundCode())).toList();
        var qty = bals.stream().map(StockBalance::getQuantity).reduce(BigDecimal.ZERO, BigDecimal::add);
        var value = bals.stream().map(StockBalance::getTotalCost).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new ItemView(i.getPublicId(), i.getItemCode(), i.getName(), i.getDescription(), cat.getCode(), cat.getCostingMethod(), i.getUnit(),
                i.getReorderPoint(), i.getCriticalLevel(), i.isActive(), qty, value, i.isStocked() ? stockLevel(i, qty) : "OK", i.isStocked(),
                i.getStandardCode());
    }

    /** CRITICAL at or below the critical level, REORDER at or below the reorder point, else OK (TOR 23.17). */
    static String stockLevel(Item i, BigDecimal qty) {
        if (i.getCriticalLevel() != null && qty.compareTo(i.getCriticalLevel()) <= 0) {
            return "CRITICAL";
        }
        if (i.getReorderPoint() != null && qty.compareTo(i.getReorderPoint()) <= 0) {
            return "REORDER";
        }
        return "OK";
    }

    private WarehouseView view(Warehouse w) {
        return new WarehouseView(w.getPublicId(), w.getCode(), w.getName(), org.unit(w.getOrgUnitId()).orElseThrow().code(),
                w.getParentId() == null ? null : warehouses.findById(w.getParentId()).map(Warehouse::getCode).orElse(null), w.isActive());
    }

    private static Map<String, Object> snapshot(Item i) {
        var m = new java.util.LinkedHashMap<String, Object>();
        m.put("name", String.valueOf(i.getName()));
        m.put("categoryId", i.getCategoryId());
        m.put("unit", String.valueOf(i.getUnit()));
        m.put("reorderPoint", String.valueOf(i.getReorderPoint()));
        m.put("criticalLevel", String.valueOf(i.getCriticalLevel()));
        m.put("active", i.isActive());
        return m;
    }

    private static String method(String m) {
        var s = m == null ? "" : m.trim().toUpperCase(Locale.ROOT);
        if (!METHODS.contains(s)) {
            throw new Errors.RuleViolation("INVALID_METHOD", "The costing method is FIFO or WEIGHTED_AVERAGE (TOR 23.13)");
        }
        return s;
    }

    private static String code(String c, String what) {
        var s = c == null ? "" : c.trim().toUpperCase(Locale.ROOT);
        if (!CODE.matcher(s).matches()) {
            throw new Errors.RuleViolation("INVALID_CODE", what + ": letters, digits, '.', '-' or '_', up to 50 characters");
        }
        return s;
    }

    private static String required(String s, String what) {
        if (s == null || s.isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "The " + what + " is required");
        }
        return s.trim();
    }

    private static boolean negative(BigDecimal b) {
        return b != null && b.signum() < 0;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}

/**
 * Places inventory records by their warehouse's office (Inc 166): stock, IARs, stock documents, counts and write-downs
 * carry a warehouse and a fund, and the warehouse belongs to an org unit. Each service makes its own from its repository.
 */
final class WarehouseScope {

    private final WarehouseRepository warehouses;
    private final AccessGuard access;

    WarehouseScope(WarehouseRepository warehouses, AccessGuard access) {
        this.warehouses = warehouses;
        this.access = access;
    }

    Long unitOf(long warehouseId) {
        return warehouses.findById(warehouseId).map(Warehouse::getOrgUnitId).orElse(null);
    }

    boolean allows(ph.gov.pcso.fas.shared.security.DataScope visible, long warehouseId, String fund) {
        return visible.everything() || visible.allows(unitOf(warehouseId), fund);
    }

    /** For a report over many rows: whether a warehouse and fund are inside {@code visible}, warehouses' offices cached for the call. */
    java.util.function.BiPredicate<Long, String> allower(ph.gov.pcso.fas.shared.security.DataScope visible) {
        if (visible.everything()) {
            return (w, f) -> true;
        }
        var units = new java.util.HashMap<Long, Long>();
        return (w, f) -> visible.allows(units.computeIfAbsent(w, this::unitOf), f);
    }

    /** 404 "{@code what} not found" when the warehouse's office and fund are outside the user's scope. */
    void requireRecord(String permission, long warehouseId, String fund, String what) {
        access.requireRecord(permission, unitOf(warehouseId), fund, what);
    }

    /** 403 unless the user holds {@code permission} for the warehouse's office and fund (creating there). */
    void require(String permission, long warehouseId, String fund) {
        access.require(permission, AccessGuard.Scope.of(unitOf(warehouseId), fund));
    }

    boolean can(String permission, long warehouseId, String fund) {
        return access.can(permission, AccessGuard.Scope.of(unitOf(warehouseId), fund));
    }

    /** The SQL filter of rows with a warehouse column and a fund column. */
    static ph.gov.pcso.fas.shared.security.OfficeFilter filter(ph.gov.pcso.fas.shared.security.DataScope visible, String warehouseColumn,
            String fundColumn, String prefix) {
        return ph.gov.pcso.fas.shared.security.OfficeFilter.of(visible, "(SELECT w_" + prefix + ".org_unit_id FROM inv.warehouse w_" + prefix
                + " WHERE w_" + prefix + ".id = " + warehouseColumn + ")", fundColumn, prefix);
    }
}
