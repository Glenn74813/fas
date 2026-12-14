package ph.gov.pcso.fas.inventory.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.suppliers.SupplierDirectory;

/**
 * Inventory reports from the stock card (every movement with its balance after): the stock card / bin card of an item
 * as of a date (TOR 23.19, 23.22(2), 23.22(7)), the summary of all items as of a date at weighted-average cost
 * (TOR 23.18), the report of supplies and materials issued (RSMI, TOR 23.22(6)) and the reorder list (TOR 23.17).
 */
@Service
class InventoryReports {

    private final StockMovementRepository movements;
    private final ItemRepository items;
    private final ItemCategoryRepository categories;
    private final WarehouseRepository warehouses;
    private final SupplierDirectory suppliers;
    private final OrgDirectory org;
    private final MasterDataService master;
    private final AccessGuard access;
    private final BusinessClock clock;
    private final ReportingDimensions dimensions;

    InventoryReports(StockMovementRepository movements, ItemRepository items, ItemCategoryRepository categories, WarehouseRepository warehouses,
            SupplierDirectory suppliers, OrgDirectory org, MasterDataService master, AccessGuard access, BusinessClock clock,
            ReportingDimensions dimensions) {
        this.dimensions = dimensions;
        this.movements = movements;
        this.items = items;
        this.categories = categories;
        this.warehouses = warehouses;
        this.suppliers = suppliers;
        this.org = org;
        this.master = master;
        this.access = access;
        this.clock = clock;
        this.places = new WarehouseScope(warehouses, access);
    }

    private final WarehouseScope places;

    record CardLine(LocalDate date, String warehouseCode, String fundCode, String type, String docNo, String office, String prNo, String poNo, String supplier,
            String siNo, String drNo, String batchNo, LocalDate expiryDate, BigDecimal qtyIn, BigDecimal costIn, BigDecimal qtyOut, BigDecimal costOut,
            BigDecimal unitCost, BigDecimal balanceQty, BigDecimal balanceCost) {
    }

    record StockCard(String itemCode, String itemName, String unit, String categoryCode, String costingMethod, LocalDate asOf, List<CardLine> lines) {
    }

    @Transactional(readOnly = true)
    public StockCard stockCard(String itemCode, String warehouseCode, LocalDate asOf) {
        var allowed = places.allower(access.requireAny(MasterDataService.READ)); // the user's warehouses and funds (Inc 166)
        var item = items.findByItemCode(itemCode == null ? "" : itemCode.trim().toUpperCase(Locale.ROOT)).orElseThrow(() -> new Errors.NotFound("Item"));
        Long wh = warehouseCode == null || warehouseCode.isBlank() ? null
                : warehouses.findByCode(warehouseCode.trim().toUpperCase(Locale.ROOT)).orElseThrow(() -> new Errors.NotFound("Warehouse")).getId();
        var d = asOf == null ? clock.today() : asOf;
        var names = new Names();
        var lines = movements.card(item.getId(), wh, d).stream().filter(m -> allowed.test(m.getWarehouseId(), m.getFundCode())).map(m -> {
            var in = m.getQuantity().signum() > 0;
            return new CardLine(m.getMovementDate(), names.warehouse(m.getWarehouseId()), m.getFundCode(), m.getMovementType(), m.getDocNo(),
                    names.unit(m.getOrgUnitId()), m.getPrNo(), m.getPoNo(), names.supplier(m.getSupplierId()), m.getSiNo(), m.getDrNo(), m.getBatchNo(),
                    m.getExpiryDate(), in ? m.getQuantity() : null, in ? m.getTotalCost() : null, in ? null : m.getQuantity().negate(),
                    in ? null : m.getTotalCost().negate(), m.getUnitCost(), m.getBalanceQty(), m.getBalanceCost());
        }).toList();
        var cat = categories.findById(item.getCategoryId()).orElseThrow();
        return new StockCard(item.getItemCode(), item.getName(), item.getUnit(), cat.getCode(), cat.getCostingMethod(), d, lines);
    }

    record SummaryRow(String itemCode, String itemName, String categoryCode, String unit, String warehouseCode, String fundCode, BigDecimal quantity,
            BigDecimal averageCost, BigDecimal totalCost, String lastSupplier, String lastSiNo, String lastDrNo) {
    }

    record Summary(LocalDate asOf, List<SummaryRow> rows, BigDecimal totalCost, String coverage) {
    }

    /** Every item on hand as of a date, by warehouse and fund, with weighted-average cost and its last receipt (TOR 23.18). */
    @Transactional(readOnly = true)
    public Summary summary(LocalDate asOf) {
        return summary(asOf, ReportingDimensions.By.ALL);
    }

    /** As above for the warehouses of the offices under a unit of a reporting dimension (TOR 1.2). */
    @Transactional(readOnly = true)
    public Summary summary(LocalDate asOf, ReportingDimensions.By dimension) {
        var allowed = places.allower(access.requireAny(MasterDataService.READ));
        var d = asOf == null ? clock.today() : asOf;
        var by = dimensions.filter(dimension, d);
        var whUnits = new HashMap<Long, Long>();
        var last = new LinkedHashMap<String, StockMovement>();
        var lastReceipt = new HashMap<String, StockMovement>();
        for (var m : movements.upTo(d)) {
            if (!allowed.test(m.getWarehouseId(), m.getFundCode())) {
                continue;
            }
            if (!by.all() && !by.includes(whUnits.computeIfAbsent(m.getWarehouseId(), w -> warehouses.findById(w).map(Warehouse::getOrgUnitId).orElse(null)))) {
                continue;
            }
            var k = m.getItemId() + "|" + m.getWarehouseId() + "|" + m.getFundCode();
            last.put(k, m);
            if ("RECEIPT".equals(m.getMovementType())) {
                lastReceipt.put(k, m);
            }
        }
        var names = new Names();
        var rows = new ArrayList<SummaryRow>();
        last.forEach((k, m) -> {
            if (m.getBalanceQty().signum() == 0) {
                return;
            }
            var item = items.findById(m.getItemId()).orElseThrow();
            var r = lastReceipt.get(k);
            rows.add(new SummaryRow(item.getItemCode(), item.getName(), categories.findById(item.getCategoryId()).orElseThrow().getCode(), item.getUnit(),
                    names.warehouse(m.getWarehouseId()), m.getFundCode(), m.getBalanceQty(), m.getBalanceCost().divide(m.getBalanceQty(), 4, RoundingMode.HALF_UP),
                    m.getBalanceCost(), r == null ? null : names.supplier(r.getSupplierId()), r == null ? null : r.getSiNo(), r == null ? null : r.getDrNo()));
        });
        rows.sort(java.util.Comparator.comparing(SummaryRow::itemCode).thenComparing(SummaryRow::warehouseCode).thenComparing(SummaryRow::fundCode));
        return new Summary(d, rows, rows.stream().map(SummaryRow::totalCost).reduce(BigDecimal.ZERO, BigDecimal::add), by.label());
    }

    record IssueRow(LocalDate date, String risNo, String office, String itemCode, String itemName, String unit, BigDecimal quantity, BigDecimal unitCost,
            BigDecimal amount, String fundCode, String warehouseCode) {
    }

    record Rsmi(LocalDate from, LocalDate to, List<IssueRow> rows, Map<String, BigDecimal> totalByItem, BigDecimal total, String coverage) {
    }

    /** Report of supplies and materials issued in a period (TOR 23.22(6)). */
    @Transactional(readOnly = true)
    public Rsmi rsmi(LocalDate from, LocalDate to) {
        return rsmi(from, to, ReportingDimensions.By.ALL);
    }

    /** As above for the issues to the offices under a unit of a reporting dimension (TOR 1.2). */
    @Transactional(readOnly = true)
    public Rsmi rsmi(LocalDate from, LocalDate to, ReportingDimensions.By dimension) {
        var visible = access.requireAny(MasterDataService.READ);
        var allowed = places.allower(visible);
        var t = to == null ? clock.today() : to;
        var f = from == null ? t.withDayOfMonth(1) : from;
        var by = dimensions.filter(dimension, t);
        var names = new Names();
        var rows = new ArrayList<IssueRow>();
        var byItem = new java.util.TreeMap<String, BigDecimal>();
        for (var m : movements.issuesBetween(f, t)) {
            if (!by.includes(m.getOrgUnitId())) {
                continue;
            }
            // issues from the user's warehouses, or to the user's offices (Inc 166)
            if (!allowed.test(m.getWarehouseId(), m.getFundCode()) && !visible.allows(m.getOrgUnitId(), m.getFundCode())) {
                continue;
            }
            var item = items.findById(m.getItemId()).orElseThrow();
            var amount = m.getTotalCost().negate();
            rows.add(new IssueRow(m.getMovementDate(), m.getDocNo(), names.unit(m.getOrgUnitId()), item.getItemCode(), item.getName(), item.getUnit(),
                    m.getQuantity().negate(), m.getUnitCost(), amount, m.getFundCode(), names.warehouse(m.getWarehouseId())));
            byItem.merge(item.getItemCode(), amount, BigDecimal::add);
        }
        return new Rsmi(f, t, rows, byItem, rows.stream().map(IssueRow::amount).reduce(BigDecimal.ZERO, BigDecimal::add), by.label());
    }

    record MovementRow(LocalDate date, String itemCode, String itemName, String unit, String type, BigDecimal qtyIn, BigDecimal qtyOut, BigDecimal balanceQty,
            String docNo, String party, String warehouseCode) {
    }

    /** Every stock movement in a period, by item and date: receipts, issues, transfers, adjustments and returns. */
    @Transactional(readOnly = true)
    public List<MovementRow> movements(LocalDate from, LocalDate to) {
        var allowed = places.allower(access.requireAny(MasterDataService.READ));
        var names = new Names();
        var byItem = new HashMap<Long, Item>();
        var rows = new ArrayList<MovementRow>();
        for (var m : movements.upTo(to)) {
            if (m.getMovementDate().isBefore(from) || !allowed.test(m.getWarehouseId(), m.getFundCode())) {
                continue;
            }
            var item = byItem.computeIfAbsent(m.getItemId(), k -> items.findById(k).orElseThrow());
            var in = m.getQuantity().signum() > 0;
            var party = m.getSupplierId() != null ? names.supplier(m.getSupplierId()) : names.unit(m.getOrgUnitId());
            rows.add(new MovementRow(m.getMovementDate(), item.getItemCode(), item.getName(), item.getUnit(), m.getMovementType(), in ? m.getQuantity() : null,
                    in ? null : m.getQuantity().negate(), m.getBalanceQty(), m.getDocNo(), party, names.warehouse(m.getWarehouseId())));
        }
        rows.sort(java.util.Comparator.comparing(MovementRow::itemCode).thenComparing(MovementRow::warehouseCode).thenComparing(MovementRow::date));
        return rows;
    }

    /** Items at or below their reorder point or critical level (TOR 23.17). */
    @Transactional(readOnly = true)
    public List<MasterDataService.ItemView> reorder() {
        // on hand in the user's warehouses and funds (Inc 166)
        return master.items().stream().filter(v -> v.active() && !"OK".equals(v.stockLevel())).toList();
    }

    /** Caches names for a report. */
    private final class Names {
        private final Map<Long, String> wh = new HashMap<>();
        private final Map<Long, String> units = new HashMap<>();
        private final Map<Long, String> sup = new HashMap<>();

        String warehouse(long id) {
            return wh.computeIfAbsent(id, k -> warehouses.findById(k).orElseThrow().getCode());
        }

        String unit(Long id) {
            return id == null ? null : units.computeIfAbsent(id, k -> org.unit(k).orElseThrow().code());
        }

        String supplier(Long id) {
            return id == null ? null : sup.computeIfAbsent(id, k -> suppliers.findById(k).map(SupplierDirectory.SupplierRef::name).orElse(null));
        }
    }
}
