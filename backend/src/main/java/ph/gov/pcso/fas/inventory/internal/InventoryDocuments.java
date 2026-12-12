package ph.gov.pcso.fas.inventory.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.DocumentFormat;
import ph.gov.pcso.fas.documents.ReportDocuments;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The COA supplies forms and registers (GAM Appendices 57–66), printed through PCSO's approved templates: the IAR and
 * RIS of one document, the stock card and supplies ledger card of one item, the RPCI of one count, the RSMI of a month
 * and the supply office's lists and monitoring reports.
 */
@Component
class InventoryDocuments extends ReportDocuments {

    static final String IAR = "INSPECTION_ACCEPTANCE_REPORT";

    private final ReceivingService receiving;
    private final IssueService issues;
    private final InventoryReports reports;
    private final CountService counts;
    private final MasterDataService master;
    private final OrgDirectory org;
    private final BusinessClock clock;
    private final ph.gov.pcso.fas.procurement.PurchaseOrderApi orders;

    InventoryDocuments(ReceivingService receiving, IssueService issues, InventoryReports reports, CountService counts, MasterDataService master, OrgDirectory org,
            BusinessClock clock, ph.gov.pcso.fas.procurement.PurchaseOrderApi orders) {
        this.orders = orders;
        this.receiving = receiving;
        this.issues = issues;
        this.reports = reports;
        this.counts = counts;
        this.master = master;
        this.org = org;
        this.clock = clock;
    }

    private static final String PERIOD = "a period, from:to (e.g. 2026-01-01:2026-11-10)";
    private static final List<String> PRINTED = List.of("copyLabel", "printedBy", "printedAt");

    @Override
    protected LocalDate today() {
        return clock.today();
    }

    @Override
    public Map<String, String> timelinePermissions() {
        return Map.of(ReceivingService.WORKFLOW, MasterDataService.READ, IssueService.WORKFLOW, MasterDataService.READ);
    }

    @Override
    protected List<Report> reports() {
        return List.of(
                new Report(IAR, "Inspection and Acceptance Report", "the IAR's ID", List.of("iarNo", "date", "fundCluster", "supplier", "poNo", "poDate", "invoiceNo", "invoiceDate", "drNo", "rcCode", "inspectedOn",
                        "warehouse", "office", "remarks", "status", "accepted", "complete", "partial", "acceptedAmount", "dateAccepted",
                        "lines[stockNo, description, unit, quantityDelivered, quantityAccepted, unitCost, amount]", "copyLabel", "printedBy", "printedAt"), this::iar),
                new Report("REQUISITION_ISSUE_SLIP", "Requisition and Issue Slip (RIS)", "the RIS's ID",
                        with("risNo", "date", "fundCluster", "division", "office", "rcCode", "purpose", "status", "issuedOn",
                                "lines[stockNo, unit, description, requested, isAvailable, isUnavailable, issued, remarks]"), this::ris),
                new Report("RSMI", "Report of Supplies and Materials Issued (RSMI)", PERIOD + " (usually a month); dimensionUnitId= (and dimensionAsOf=REPORT_DATE or CURRENT) for the offices under a sector, region, branch …",
                        with("periodLabel", "coverage", "monthLabel", "rows[risNo, rcCode, stockNo, item, unit, quantity, unitCost, amount]", "recap[stockNo, quantity, unitCost, totalCost]",
                                "total"), this::rsmi),
                new Report("STOCK_CARD", "Stock Card", "the item code; asOf=",
                        with("item", "description", "stockNo", "unit", "reorderPoint", "asOf", "lines[date, reference, receiptQty, issueQty, office, balanceQty, days]"),
                        r -> card(r, false)),
                new Report("SUPPLIES_LEDGER_CARD", "Supplies Ledger Card", "the item code; asOf=",
                        with("item", "description", "stockNo", "unit", "reorderPoint", "asOf",
                                "lines[date, reference, receiptQty, receiptUnitCost, receiptCost, issueQty, issueUnitCost, issueCost, balanceQty, balanceUnitCost, balanceCost, days]"),
                        r -> card(r, true)),
                new Report("RPCI", "Report on the Physical Count of Inventories (RPCI)",
                        "the inventory count's ID; accountable=, designation=, assumed= the accountable officer, position and date of assumption",
                        with("countNo", "asOf", "fundCluster", "warehouse", "status", "inventoryType", "accountableOfficer", "designation", "assumedOn",
                                "rows[article, description, stockNo, unit, unitValue, perCard, perCount, shortageQty, shortageValue, remarks]"), this::rpci),
                new Report("ITEM_MASTER_LIST", "Supplies and Materials (Item) Master List", "an as-of date (e.g. 2026-11-10)",
                        with("asOf", "rows[itemCode, name, category, costing, unit, reorderPoint, criticalLevel, onHand, unitCost, value, stockLevel]", "count", "total"),
                        this::itemList),
                new Report("AVAILABLE_SUPPLIES", "List of Available and Commonly-used Supplies", PERIOD + " (the usage period)",
                        with("asOf", "periodLabel", "rows[itemCode, name, category, unit, onHand, reorderPoint, unitCost, issuedQty, timesIssued, isCommon]"),
                        this::available),
                new Report("REORDERING_POINT", "Reordering Point", "an as-of date (e.g. 2026-11-10)",
                        with("asOf", "rows[itemCode, name, category, unit, onHand, reorderPoint, criticalLevel, level, unitCost]", "count"), this::reorder),
                new Report("STOCK_MOVEMENTS", "Stock Card Movements", PERIOD,
                        with("periodLabel", "rows[date, stockNo, item, unit, movement, receiptQty, issueQty, balanceQty, reference, party, warehouse]", "count"),
                        this::movements),
                new Report("IAR_MONITORING", "Inspection and Acceptance Report (IAR) Monitoring", PERIOD,
                        with("periodLabel", "rows[iarNo, poNo, supplier, deliveryDate, status, qtyDelivered, qtyAccepted, qtyRejected, amount]", "count",
                                "total.qtyDelivered", "total.qtyAccepted", "total.qtyRejected", "total.amount"), this::iarMonitoring),
                new Report("RIS_MONITORING", "Requisition and Issue Slip (RIS) Monitoring", PERIOD,
                        with("periodLabel", "rows[risNo, office, date, issuedOn, status, lineCount, amount, purpose]", "count", "total"), this::risMonitoring),
                new Report("BOOK_INVENTORY", "Inventory Book (book of accounts)", "an as-of date (e.g. 2026-12-31)",
                        with("asOf", "rows[date, productCode, productName, description, unit, quantity, unitPrice, amount]", "count", "total"), this::inventoryBook),
                new Report("INVENTORY_COUNTS", "Physical Counts of Inventories", PERIOD,
                        with("periodLabel", "rows[countNo, date, warehouse, fund, status, lineCount, uncounted, shortage, overage, remarks]", "count"),
                        this::countRegister));
    }

    private static List<String> with(String... fields) {
        var out = new ArrayList<>(List.of(fields));
        out.addAll(PRINTED);
        return out;
    }

    // --- one document ---

    private Map<String, Object> iar(Request r) {
        var v = receiving.get(r.id("IAR"));
        var m = new HashMap<String, Object>();
        m.put("iarNo", v.iarNo() == null ? "(not yet numbered — " + v.status().toLowerCase(Locale.ROOT).replace('_', ' ') + ")" : v.iarNo());
        m.put("date", date(v.deliveryDate()));
        m.put("fundCluster", v.fundCode());
        m.put("supplier", v.supplierName());
        m.put("poNo", v.poNo());
        m.put("invoiceNo", v.siNo() == null ? "" : v.siNo());
        m.put("drNo", v.drNo() == null ? "" : v.drNo());
        m.put("warehouse", v.warehouseCode());
        // the requisitioning office and its responsibility center code, and the PO's date, from the PO
        var paper = receiving.paper(v.id());
        var po = orders.find(paper.poId());
        var unit = po.flatMap(o -> org.unit(o.orgUnitId()));
        m.put("office", unit.map(OrgDirectory.UnitRef::name).orElse(""));
        m.put("rcCode", unit.map(OrgDirectory.UnitRef::code).orElse(""));
        m.put("poDate", po.map(o -> date(o.poDate())).orElse(""));
        m.put("invoiceDate", "");
        m.put("inspectedOn", paper.decidedAt() == null ? "" : date(LocalDate.ofInstant(paper.decidedAt(), ZoneId.of("Asia/Manila"))));
        m.put("remarks", v.inspectionRemarks() == null ? "" : v.inspectionRemarks());
        m.put("status", v.status());
        m.put("accepted", "ACCEPTED".equals(v.status()));
        var complete = v.lines().stream().allMatch(l -> l.qtyAccepted() != null && l.qtyDelivered() != null && l.qtyAccepted().compareTo(l.qtyDelivered()) == 0);
        m.put("complete", complete);
        m.put("partial", !complete);
        m.put("acceptedAmount", amount(v.acceptedAmount()));
        m.put("dateAccepted", "ACCEPTED".equals(v.status()) ? date(v.deliveryDate()) : "");
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : v.lines()) {
            lines.add(row("stockNo", l.itemCode(), "description", l.description() + (l.batchNo() == null ? "" : " (batch " + l.batchNo() + ")"), "unit", l.unit(),
                    "quantityDelivered", qty(l.qtyDelivered()), "quantityAccepted", qty(l.qtyAccepted()), "unitCost", amount(l.unitCost()), "amount", amount(l.amount())));
        }
        m.put("lines", padded(lines, 12));
        return trail(m, List.of(ReceivingService.WORKFLOW), v.id(), v.iarNo());
    }

    private Map<String, Object> ris(Request r) {
        var v = issues.get(r.id("RIS"));
        var m = new HashMap<String, Object>();
        m.put("risNo", v.risNo() == null ? "(not yet numbered — " + words(v.status()).toLowerCase(Locale.ROOT) + ")" : v.risNo());
        m.put("date", date(v.risDate()));
        m.put("fundCluster", text(v.fundCode()));
        var office = officeName(v.orgUnitCode());
        m.put("division", office);
        m.put("office", office);
        m.put("rcCode", text(v.orgUnitCode()));
        m.put("purpose", text(v.purpose()));
        m.put("status", words(v.status()));
        m.put("issuedOn", v.issuedAt() == null ? "" : date(LocalDate.ofInstant(v.issuedAt(), ZoneId.of("Asia/Manila"))));
        var done = "ISSUED".equals(v.status());
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : v.lines()) {
            var available = l.onHand() != null && l.requested() != null && l.onHand().compareTo(l.requested()) >= 0;
            var issued = l.issued() == null ? BigDecimal.ZERO : l.issued();
            lines.add(row("stockNo", l.itemCode(), "unit", l.unit(), "description", l.itemName(), "requested", qty(l.requested()),
                    "isAvailable", done ? issued.signum() > 0 : available, "isUnavailable", done ? issued.signum() == 0 : !available,
                    "issued", done ? qty(issued) : "", "remarks", done ? (issued.compareTo(l.requested()) >= 0 ? "Issued" : issued.signum() == 0 ? "Not issued" : "Partly issued") : ""));
        }
        m.put("lines", padded(lines, 18));
        return trail(m, List.of(IssueService.WORKFLOW), v.id(), v.risNo());
    }

    private Map<String, Object> card(Request r, boolean costs) {
        var asOf = r.param("asOf") == null ? today() : LocalDate.parse(r.param("asOf"));
        var c = reports.stockCard(r.ref(), r.param("warehouse"), asOf);
        var item = master.item(c.itemCode()).orElseThrow(() -> new Errors.NotFound("Item"));
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : c.lines()) {
            var party = "ISSUE".equals(l.type()) || l.supplier() == null ? text(l.office()) : l.supplier();
            lines.add(row("date", date(l.date()), "reference", text(l.docNo()) + (l.poNo() == null ? "" : " (PO " + l.poNo() + ")"),
                    "receiptQty", qty(l.qtyIn()), "receiptUnitCost", l.qtyIn() == null ? "" : amount(l.unitCost()), "receiptCost", amount(l.costIn()),
                    "issueQty", qty(l.qtyOut()), "issueUnitCost", l.qtyOut() == null ? "" : amount(l.unitCost()), "issueCost", amount(l.costOut()),
                    "office", l.qtyOut() == null ? "" : party, "balanceQty", qty(l.balanceQty()),
                    "balanceUnitCost", l.balanceQty().signum() == 0 ? "" : amount(l.balanceCost().divide(l.balanceQty(), 2, RoundingMode.HALF_UP)),
                    "balanceCost", amount(l.balanceCost()), "days", ""));
        }
        var m = new HashMap<String, Object>();
        m.put("item", c.itemName());
        m.put("description", text(item.description()));
        m.put("stockNo", c.itemCode());
        m.put("unit", c.unit());
        m.put("reorderPoint", qty(item.reorderPoint()));
        m.put("asOf", date(c.asOf()));
        m.put("lines", padded(lines, costs ? 15 : 18));
        return m;
    }

    private Map<String, Object> rpci(Request r) {
        var c = counts.get(r.id("Count"));
        var categories = categoryNames();
        var rows = new ArrayList<Map<String, Object>>();
        for (var l : c.lines()) {
            var item = master.item(l.itemCode()).orElse(null);
            var short_ = l.variance() == null ? null : l.variance();
            rows.add(row("article", item == null ? "" : categories.getOrDefault(item.categoryCode(), item.categoryCode()), "description", l.itemName(),
                    "stockNo", l.itemCode(), "unit", l.unit(), "unitValue", amount(l.unitCost()), "perCard", qty(l.systemQty()), "perCount", qty(l.countedQty()),
                    "shortageQty", short_ == null || short_.signum() == 0 ? "" : qty(short_), "shortageValue", amountOrBlank(l.varianceValue()), "remarks", text(l.remarks())));
        }
        var m = new HashMap<String, Object>();
        m.put("countNo", text(c.countNo()));
        m.put("asOf", DocumentFormat.longDate(c.countDate()));
        m.put("fundCluster", text(c.fundCode()));
        m.put("warehouse", text(c.warehouseCode()));
        m.put("status", words(c.status()));
        // the type of inventory counted is its categories; the accountable officer and assumption date are not held, so they come with the print request
        m.put("inventoryType", rows.stream().map(x -> String.valueOf(x.get("article"))).filter(t -> !t.isBlank()).distinct().reduce((a, b) -> a + ", " + b)
                .orElse("Inventories"));
        m.put("accountableOfficer", r.param("accountable") == null ? "______________________" : r.param("accountable"));
        m.put("designation", r.param("designation") == null ? "______________________" : r.param("designation"));
        m.put("assumedOn", r.param("assumed") == null ? "______________" : r.param("assumed"));
        m.put("rows", padded(rows, 10));
        return trail(m, List.of(CountService.WORKFLOW), c.id(), c.countNo());
    }

    // --- period reports ---

    private Map<String, Object> rsmi(Request r) {
        var p = r.period();
        var x = reports.rsmi(p[0], p[1], ph.gov.pcso.fas.organization.ReportingDimensions.By.of(r.param("dimensionUnitId"), r.param("dimensionAsOf")));
        var rows = x.rows().stream().map(i -> row("risNo", i.risNo(), "rcCode", i.office(), "stockNo", i.itemCode(), "item", i.itemName(), "unit", i.unit(),
                "quantity", qty(i.quantity()), "unitCost", amount(i.unitCost()), "amount", amount(i.amount()))).toList();
        var qtyByItem = new TreeMap<String, BigDecimal>();
        x.rows().forEach(i -> qtyByItem.merge(i.itemCode(), i.quantity(), BigDecimal::add));
        var recap = qtyByItem.entrySet().stream().map(e -> {
            var total = x.totalByItem().get(e.getKey());
            return row("stockNo", e.getKey(), "quantity", qty(e.getValue()), "unitCost", e.getValue().signum() == 0 ? "" : amount(total.divide(e.getValue(), 2,
                    RoundingMode.HALF_UP)), "totalCost", amount(total));
        }).toList();
        var m = new HashMap<String, Object>();
        // the heading names the reporting dimension covered (TOR 1.2)
        m.put("periodLabel", x.coverage().isEmpty() ? periodLabel(p) : periodLabel(p) + " · " + x.coverage());
        m.put("coverage", x.coverage());
        m.put("monthLabel", p[1].getMonth().getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH) + " " + p[1].getYear());
        m.put("rows", padded(rows, 18));
        m.put("recap", padded(recap, 8));
        m.put("total", amount(x.total()));
        return m;
    }

    private Map<String, Object> itemList(Request r) {
        var categories = categoryNames();
        var items = master.items();
        var rows = items.stream().map(i -> row("itemCode", i.itemCode(), "name", i.name(), "category", categories.getOrDefault(i.categoryCode(), i.categoryCode()),
                "costing", "FIFO".equals(i.costingMethod()) ? "FIFO" : "Weighted average", "unit", i.unit(), "reorderPoint", qty(i.reorderPoint()),
                "criticalLevel", qty(i.criticalLevel()), "onHand", qty(i.onHand()), "unitCost", unitCost(i), "value", amount(i.value()),
                "stockLevel", level(i))).toList();
        var m = new HashMap<String, Object>();
        m.put("asOf", date(r.asOf()));
        m.put("rows", rows);
        m.put("count", String.valueOf(rows.size()));
        m.put("total", amount(sum(items.stream().map(MasterDataService.ItemView::value).toList())));
        return m;
    }

    private Map<String, Object> available(Request r) {
        var p = r.period();
        var categories = categoryNames();
        var usage = reports.rsmi(p[0], p[1]);
        var issuedQty = new HashMap<String, BigDecimal>();
        var slips = new HashMap<String, Set<String>>();
        usage.rows().forEach(i -> {
            issuedQty.merge(i.itemCode(), i.quantity(), BigDecimal::add);
            slips.computeIfAbsent(i.itemCode(), k -> new HashSet<>()).add(i.risNo());
        });
        var rows = master.items().stream().filter(i -> i.active() && i.onHand() != null && i.onHand().signum() > 0)
                .sorted(Comparator.comparing((MasterDataService.ItemView i) -> issuedQty.getOrDefault(i.itemCode(), BigDecimal.ZERO)).reversed()
                        .thenComparing(MasterDataService.ItemView::itemCode))
                .map(i -> {
                    var times = slips.getOrDefault(i.itemCode(), Set.of()).size();
                    return row("itemCode", i.itemCode(), "name", i.name(), "category", categories.getOrDefault(i.categoryCode(), i.categoryCode()), "unit", i.unit(),
                            "onHand", qty(i.onHand()), "reorderPoint", qty(i.reorderPoint()), "unitCost", unitCost(i),
                            "issuedQty", qty(issuedQty.getOrDefault(i.itemCode(), BigDecimal.ZERO)), "timesIssued", String.valueOf(times), "isCommon", times >= 2);
                }).toList();
        var m = new HashMap<String, Object>();
        m.put("asOf", date(p[1]));
        m.put("periodLabel", periodLabel(p));
        m.put("rows", rows);
        return m;
    }

    private Map<String, Object> reorder(Request r) {
        var categories = categoryNames();
        var rows = reports.reorder().stream().map(i -> row("itemCode", i.itemCode(), "name", i.name(), "category", categories.getOrDefault(i.categoryCode(),
                i.categoryCode()), "unit", i.unit(), "onHand", qty(i.onHand()), "reorderPoint", qty(i.reorderPoint()), "criticalLevel", qty(i.criticalLevel()),
                "level", level(i), "unitCost", unitCost(i))).toList();
        var m = new HashMap<String, Object>();
        m.put("asOf", date(r.asOf()));
        m.put("rows", rows);
        m.put("count", String.valueOf(rows.size()));
        return m;
    }

    private Map<String, Object> movements(Request r) {
        var p = r.period();
        var rows = reports.movements(p[0], p[1]).stream().map(x -> row("date", date(x.date()), "stockNo", x.itemCode(), "item", x.itemName(), "unit", x.unit(),
                "movement", movement(x.type(), x.qtyIn() != null), "receiptQty", qty(x.qtyIn()), "issueQty", qty(x.qtyOut()), "balanceQty", qty(x.balanceQty()),
                "reference", x.docNo(), "party", x.party(), "warehouse", x.warehouseCode())).toList();
        return register(p, rows);
    }

    private Map<String, Object> iarMonitoring(Request r) {
        var p = r.period();
        var list = receiving.list(null).stream().filter(v -> v.deliveryDate() != null && within(v.deliveryDate(), p) && !"DRAFT".equals(v.status()))
                .sorted(Comparator.comparing(ReceivingService.IarView::deliveryDate)).toList();
        BigDecimal delivered = BigDecimal.ZERO, accepted = BigDecimal.ZERO, amount = BigDecimal.ZERO;
        var rows = new ArrayList<Map<String, Object>>();
        for (var v : list) {
            var d = sum(v.lines().stream().map(ReceivingService.IarLineView::qtyDelivered).toList());
            var a = sum(v.lines().stream().map(ReceivingService.IarLineView::qtyAccepted).toList());
            rows.add(row("iarNo", v.iarNo() == null ? "(pending)" : v.iarNo(), "poNo", v.poNo(), "supplier", v.supplierName(), "deliveryDate", date(v.deliveryDate()),
                    "status", words(v.status()), "qtyDelivered", qty(d), "qtyAccepted", qty(a), "qtyRejected", qty(d.subtract(a)), "amount", amount(v.acceptedAmount())));
            delivered = delivered.add(d);
            accepted = accepted.add(a);
            amount = amount.add(v.acceptedAmount() == null ? BigDecimal.ZERO : v.acceptedAmount());
        }
        var m = register(p, rows);
        m.put("total", Map.of("qtyDelivered", qty(delivered), "qtyAccepted", qty(accepted), "qtyRejected", qty(delivered.subtract(accepted)), "amount", amount(amount)));
        return m;
    }

    private Map<String, Object> risMonitoring(Request r) {
        var p = r.period();
        var list = issues.list(null).stream().filter(v -> v.risDate() != null && within(v.risDate(), p) && !"DRAFT".equals(v.status()))
                .sorted(Comparator.comparing(IssueService.RisView::risDate)).toList();
        var total = BigDecimal.ZERO;
        var rows = new ArrayList<Map<String, Object>>();
        for (var v : list) {
            var amt = sum(v.lines().stream().map(IssueService.LineView::totalCost).toList());
            rows.add(row("risNo", v.risNo() == null ? "(pending)" : v.risNo(), "office", officeName(v.orgUnitCode()), "date", date(v.risDate()),
                    "issuedOn", v.issuedAt() == null ? "" : date(LocalDate.ofInstant(v.issuedAt(), ZoneId.of("Asia/Manila"))), "status", words(v.status()),
                    "lineCount", String.valueOf(v.lines().size()), "amount", amountOrBlank(amt), "purpose", text(v.purpose())));
            total = total.add(amt);
        }
        var m = register(p, rows);
        m.put("total", amount(total));
        return m;
    }

    private Map<String, Object> countRegister(Request r) {
        var p = r.period();
        var rows = counts.list(null).stream().filter(c -> within(c.countDate(), p)).sorted(Comparator.comparing(CountService.CountView::countDate))
                .map(c -> row("countNo", c.countNo(), "date", date(c.countDate()), "warehouse", c.warehouseCode(), "fund", c.fundCode(), "status", words(c.status()),
                        "lineCount", String.valueOf(c.lines().size()), "uncounted", String.valueOf(c.uncounted()), "shortage", amountOrBlank(c.shortageValue()),
                        "overage", amountOrBlank(c.overageValue()), "remarks", text(c.remarks())))
                .toList();
        return register(p, rows);
    }

    /** Stock on hand per item as of a date, at weighted-average or FIFO cost (RR 9-2009; RMC 5-2021 Annex B item 3.e). */
    private Map<String, Object> inventoryBook(Request r) {
        var asOf = r.asOf();
        var summary = reports.summary(asOf);
        var byItem = new TreeMap<String, BigDecimal[]>();
        var names = new HashMap<String, InventoryReports.SummaryRow>();
        for (var x : summary.rows()) {
            byItem.computeIfAbsent(x.itemCode(), k -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
            byItem.get(x.itemCode())[0] = byItem.get(x.itemCode())[0].add(x.quantity());
            byItem.get(x.itemCode())[1] = byItem.get(x.itemCode())[1].add(x.totalCost());
            names.putIfAbsent(x.itemCode(), x);
        }
        var rows = new ArrayList<Map<String, Object>>();
        byItem.forEach((code, v) -> {
            var x = names.get(code);
            var item = master.item(code).orElse(null);
            rows.add(row("date", date(asOf), "productCode", code, "productName", x.itemName(), "description", item == null ? "" : text(item.description()),
                    "unit", x.unit(), "quantity", qty(v[0]), "unitPrice", v[0].signum() == 0 ? "" : amount(v[1].divide(v[0], 2, RoundingMode.HALF_UP)),
                    "amount", amount(v[1])));
        });
        var m = new HashMap<String, Object>();
        m.put("asOf", date(asOf));
        m.put("rows", rows);
        m.put("count", String.valueOf(rows.size()));
        m.put("total", amount(summary.totalCost()));
        return m;
    }

    // --- helpers ---

    private static Map<String, Object> register(LocalDate[] p, List<Map<String, Object>> rows) {
        var m = new HashMap<String, Object>();
        m.put("periodLabel", periodLabel(p));
        m.put("rows", rows);
        m.put("count", String.valueOf(rows.size()));
        return m;
    }

    private static boolean within(LocalDate d, LocalDate[] p) {
        return !d.isBefore(p[0]) && !d.isAfter(p[1]);
    }

    private static String unitCost(MasterDataService.ItemView i) {
        return i.onHand() == null || i.onHand().signum() == 0 || i.value() == null ? "" : amount(i.value().divide(i.onHand(), 2, RoundingMode.HALF_UP));
    }

    private static String level(MasterDataService.ItemView i) {
        return switch (i.stockLevel() == null ? "" : i.stockLevel()) {
            case "OK" -> "In stock";
            case "REORDER" -> "At reorder point";
            case "CRITICAL" -> "Critical";
            case "OUT" -> "Out of stock";
            default -> words(i.stockLevel());
        };
    }

    private static String movement(String type, boolean in) {
        return switch (type) {
            case StockLedger.RECEIPT -> "Receipt";
            case StockLedger.ISSUE -> "Issue";
            case StockLedger.TRANSFER -> in ? "Transfer in" : "Transfer out";
            case StockLedger.ADJUST -> in ? "Adjustment in" : "Adjustment out";
            case StockLedger.RETURN -> "Return to supplier";
            default -> words(type);
        };
    }

    private Map<String, String> categoryNames() {
        return master.categories().stream().collect(Collectors.toMap(MasterDataService.CategoryView::code, MasterDataService.CategoryView::name, (a, b) -> a));
    }

    private String officeName(String code) {
        return code == null ? "" : org.unitByCodeOn(code, today()).map(OrgDirectory.UnitRef::name).orElse(code);
    }
}
