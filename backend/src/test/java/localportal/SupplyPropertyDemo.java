package localportal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import ph.gov.pcso.fas.accountsreceivable.internal.ArTestSupport;
import ph.gov.pcso.fas.fixedassets.internal.FaDemoSupport;
import ph.gov.pcso.fas.fixedassets.internal.FaTestSupport;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.inventory.internal.InvDemoSupport;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.procurement.PurchaseOrderApi;
import ph.gov.pcso.fas.procurement.internal.ProcDemoSupport;
import ph.gov.pcso.fas.procurement.internal.ProcTestSupport;

/**
 * Demo records for: Procurement, inventory and property, including the all-roles account's own accountability.
 *
 * <p>Everything is topped up beside the foundation's records, which the browser tests rely on: no stock of the
 * foundation's items (PEN-BLK, PAPER-A4, FORM-DV) is received or moved, HO-WH1 and HO-WH2 are not touched, the new
 * property sits in the HO-FIN and HO-OPS offices (the head office's count still finds the projector and two desktops
 * only), no new item is called a desktop computer, no property count is left waiting for Ray, depreciation is posted
 * only up to the month before last (the projector's improvement still asks for last month's run), and the new
 * lessor leases have ended (the lease report's rental income stays 15,000.00).
 */
final class SupplyPropertyDemo implements DemoArea {

    private static final String FUND = "OPERATING";
    private static final String SUPPLIES = "50203010";

    /** Months depreciated by the load (January to the month before last); impairments need at least one. */
    private int depreciationRuns = Math.max(0, LocalDate.now().getMonthValue() - 2);

    @Override
    public void load(DemoContext d) {
        var offices = new Offices(d.ho(), unit(d, "HO-FIN"), unit(d, "HO-OPS"), unit(d, "NCR-01"));
        var stock = loadProcurementAndStock(d, offices);
        loadInventoryMovements(d, offices, stock);
        loadProperty(d, offices);
    }

    @Override
    public Map<String, Integer> expected() {
        var m = new LinkedHashMap<String, Integer>();
        m.put("procurement.purchase_request", 13);
        m.put("procurement.purchase_order", 10);
        m.put("procurement.quotation", 20);
        m.put("procurement.framework_agreement", 5);
        m.put("procurement.app_item", 12); // 8 here, 2 in DemoData budget planning and its amendment and supplemental item (Inc 180)
        m.put("inv.item", 11);
        m.put("inv.warehouse", 10);
        m.put("inv.iar", 10);
        m.put("inv.ris", 10);
        m.put("inv.stock_document", 10);
        m.put("inv.physical_count", 5);
        m.put("fa.asset", 31);
        m.put("fa.accountability", 12);
        m.put("fa.property_transfer", 10);
        m.put("fa.repair", 10);
        m.put("fa.gate_pass", 6);
        m.put("procurement.cnas", 3);
        m.put("fa.disposal", 10);
        m.put("fa.physical_count", 4);
        m.put("fa.lease", 10);
        m.put("fa.depreciation_run", depreciationRuns);
        m.put("fa.impairment", depreciationRuns > 0 ? 4 : 0);
        return m;
    }

    private record Offices(UUID ho, UUID fin, UUID ops, UUID ncr) {
    }

    private static UUID unit(DemoContext d, String code) {
        return d.bean(OrgDirectory.class).unitByCodeOn(code, d.today()).orElseThrow().publicId();
    }

    private static UUID supplier(DemoContext d, String code) {
        return d.jdbc().sql("SELECT public_id FROM sup.supplier WHERE code = :c").param("c", code).query(UUID.class).single();
    }

    /** {@code days} before today, but not before the first of January (the demo's documents are this year's). */
    private static LocalDate daysAgo(DemoContext d, int days) {
        var day = d.today().minusDays(days);
        var jan1 = d.today().withDayOfYear(1);
        return day.isBefore(jan1) ? jan1 : day;
    }

    // ------------------------------------------------------------------------------------------------------------
    // Procurement and receiving
    // ------------------------------------------------------------------------------------------------------------

    /** A new stock item: code, name, category, unit, reorder point, critical level. */
    private static final String[][] ITEMS = {
            {"STAPLER-STD", "Stapler, standard (demo)", "OFFICE_SUPPLIES", "piece", "6", "2"},
            {"STAPLE-35", "Staple wire, No. 35, 5,000 per box (demo)", "OFFICE_SUPPLIES", "box", "10", "4"},
            {"FOLDER-LGL", "Folder, legal, 100 per pack (demo)", "OFFICE_SUPPLIES", "pack", "5", "2"},
            {"ENV-LGL", "Envelope, legal, brown, 500 per box (demo)", "OFFICE_SUPPLIES", "box", "4", "1"},
            {"TONER-LJ", "Toner cartridge, laser printer (demo)", "ICT_CONSUMABLES", "piece", "4", "2"},
            {"ALCOHOL-500", "Isopropyl alcohol, 500 ml (demo)", "JANITORIAL", "bottle", "12", "6"},
            {"TISSUE-2PLY", "Toilet tissue, 2-ply, 12 rolls per pack (demo)", "JANITORIAL", "pack", "6", "2"},
            {"FORM-OR", "Official receipt booklets, 50 receipts each (demo)", "ACCOUNTABLE_FORMS", "booklet", "10", "4"}};

    /** A new warehouse: code, name, office (HO, FIN, OPS or NCR). Codes avoid "HO-WH1…" and "HO-WH2…", which the browser tests pick. */
    private static final String[][] WAREHOUSES = {
            {"HO-WH3", "Annex supply room (demo)", "HO"}, {"HO-WH4", "Records section stockroom (demo)", "HO"},
            {"HO-WH5", "Janitorial stockroom (demo)", "HO"}, {"HO-WH6", "ICT consumables cabinet (demo)", "HO"},
            {"HO-WH7", "Accountable forms vault (demo)", "HO"}, {"FIN-WH1", "Finance office supply cabinet (demo)", "FIN"},
            {"OPS-WH1", "Operations office supply cabinet (demo)", "OPS"}, {"NCR-WH1", "NCR-01 branch stockroom (demo)", "NCR"}};

    /**
     * A purchase request of stock items, canvassed by both demo suppliers: purpose, then per line item code, quantity,
     * estimate, SUP-0001's price and SUP-0004's price. The lowest price wins each line, so a PR may give two POs.
     */
    private record Purchase(String purpose, int neededInDays, List<String[]> lines) {
    }

    private static final List<Purchase> PURCHASES = List.of(
            new Purchase("Stationery for the finance office (demo)", 14, List.of(new String[] {"STAPLER-STD", "10", "450.00", "420.00", "440.00"},
                    new String[] {"STAPLE-35", "30", "65.00", "60.00", "58.00"})),
            new Purchase("Filing supplies for the records section (demo)", 21, List.of(new String[] {"FOLDER-LGL", "20", "380.00", "360.00", "370.00"},
                    new String[] {"ENV-LGL", "10", "520.00", "510.00", "495.00"})),
            new Purchase("Printer toner for the head office (demo)", 10, List.<String[]>of(new String[] {"TONER-LJ", "12", "3200.00", "3050.00", "3150.00"})),
            new Purchase("Cleaning and sanitation supplies (demo)", 14, List.of(new String[] {"ALCOHOL-500", "48", "95.00", "92.00", "89.00"},
                    new String[] {"TISSUE-2PLY", "24", "210.00", "205.00", "215.00"})),
            new Purchase("Official receipt booklets for the cashiers (demo)", 30, List.<String[]>of(new String[] {"FORM-OR", "40", "150.00", "145.00", "140.00"})));

    /** What the stock flows need: the warehouses by code and the accepted IARs by DR number. */
    private record Stock(Map<String, UUID> warehouses, Map<String, UUID> iars) {
    }

    /**
     * Items, warehouses and the annual plan; five canvassed PRs giving eight POs (six approved, one waiting for
     * approval, one draft) and deliveries against them; a PR still in canvass, one waiting for approval, one
     * rejected and two drafts; and framework agreements in each status.
     */
    private Stock loadProcurementAndStock(DemoContext d, Offices o) {
        long sol = d.user("Sol Supply Officer");
        long ria = d.user("Ria Requisitioner");
        long ken = d.user("Ken Procurement Officer");
        long lou = d.user("Lou Procurement Approver");
        long ike = d.user("Ike Inspection Officer");
        var inv = new InvDemoSupport(d.ctx());
        var proc = new ProcDemoSupport(d.ctx());
        var office = supplier(d, "SUP-0001");
        var paper = supplier(d, "SUP-0004");

        inv.category(sol, "JANITORIAL", "Janitorial and sanitation supplies (demo)", "WEIGHTED_AVERAGE");
        inv.category(sol, "ICT_CONSUMABLES", "ICT consumables (demo)", "FIFO");
        for (var i : ITEMS) {
            inv.item(sol, i[0], i[1], i[2], i[3], i[4], i[5]);
        }
        var warehouses = new HashMap<String, UUID>();
        var unitOf = Map.of("HO", o.ho(), "FIN", o.fin(), "OPS", o.ops(), "NCR", o.ncr());
        for (var w : WAREHOUSES) {
            warehouses.put(w[0], inv.warehouse(sol, w[0], w[1], unitOf.get(w[2])));
        }

        // the year's procurement plan for the new items, approved by the budget approver
        var year = d.today().getYear();
        var app = new StringBuilder("year,fund_code,org_unit_code,item_code,description,account_code,unit,quantity,estimated_cost,mode,schedule\n");
        String[][] plan = {{"STAPLER-STD", "20", "9000.00", "Q1"}, {"STAPLE-35", "60", "3900.00", "Q1"}, {"FOLDER-LGL", "40", "15200.00", "Q2"},
                {"ENV-LGL", "20", "10400.00", "Q2"}, {"TONER-LJ", "24", "76800.00", "Q3"}, {"ALCOHOL-500", "96", "9120.00", "Q3"},
                {"TISSUE-2PLY", "48", "10080.00", "Q4"}, {"FORM-OR", "80", "12000.00", "Q4"}};
        for (var p : plan) {
            var item = java.util.Arrays.stream(ITEMS).filter(i -> i[0].equals(p[0])).findFirst().orElseThrow();
            app.append(year).append(",OPERATING,HO,").append(p[0]).append(',').append(item[1].replace(",", "")).append(',').append(SUPPLIES).append(',')
                    .append(item[3]).append(',').append(p[1]).append(',').append(p[2]).append(",Small value procurement,").append(p[3]).append('\n');
        }
        d.upload("Ella Budget Officer", "Fe Budget Approver", "APP_ITEMS", "IMPORT_APP_ITEMS", "demo-app-supplies.csv", app.toString());

        // canvassed and awarded PRs, ordered from the lowest bidder of each line
        var orders = new ArrayList<UUID>();
        var cnasNo = 0;
        for (var p : PURCHASES) {
            var items = p.lines().stream().map(l -> new ProcTestSupport.Item(o.ho(), SUPPLIES, l[0], null, null, l[1], l[2])).toList();
            var pr = proc.draftPr(ria, FUND, o.ho(), "SUPPLIES", p.purpose(), d.today().plusDays(p.neededInDays()), withNames(items));
            proc.submitPr(ria, pr);
            proc.approvePr(pr, lou);
            if (cnasNo < 2) {
                // common-use supplies: asked of PS-DBM first; the certificate that they are out of stock opens the canvass (RA 12009)
                cnasNo++;
                proc.cnas(ken, pr, "CNAS-" + year + "-DEMO" + cnasNo, d.today(), "APR-" + year + "-DEMO" + cnasNo, d.today(), "PS-DBM Depot Officer (demo)");
            }
            var lines = proc.prLines(ken, pr);
            for (int i = 0; i < lines.size(); i++) {
                var l = p.lines().get(i);
                proc.quote(ken, lines.get(i), office, l[3], 5);
                proc.quote(ken, lines.get(i), paper, l[4], 7);
                proc.award(ken, lines.get(i), new BigDecimal(l[3]).compareTo(new BigDecimal(l[4])) <= 0 ? office : paper, null);
            }
            orders.addAll(proc.draftPos(ken, pr, d.today().plusDays(p.neededInDays()), "Head office supply room"));
        }
        // POs 0-5 approved; the alcohol PO (6) is approved too, the tissue PO (7) stays a draft and the receipts PO (8) waits for approval
        var po = new HashMap<String, UUID>();
        var api = d.bean(PurchaseOrderApi.class);
        for (var id : orders) {
            var first = api.find(id).orElseThrow().lines().get(0).itemCode();
            po.put(first, id);
            if (first.equals("TISSUE-2PLY")) {
                continue;
            }
            proc.submitPo(ken, id);
            if (!first.equals("FORM-OR")) {
                proc.approvePo(id, lou);
            }
        }

        // deliveries: accepted by the inspector, one waiting for inspection and one still a draft
        var iars = new HashMap<String, UUID>();
        record Receipt(String item, String warehouse, String dr, String delivered, String accepted, String remarks, int status) {
        }
        var receipts = List.of(
                new Receipt("STAPLER-STD", "HO-WH3", "DR-DEMO-101", "10", null, "Complete and in good order", 2),
                new Receipt("STAPLE-35", "HO-WH3", "DR-DEMO-102", "20", null, "Partial delivery; 10 boxes to follow", 2),
                new Receipt("STAPLE-35", "HO-WH3", "DR-DEMO-103", "10", null, "Balance of the order", 1),
                new Receipt("FOLDER-LGL", "HO-WH4", "DR-DEMO-104", "18", null, "Partial delivery; 2 packs to follow", 2),
                new Receipt("FOLDER-LGL", "HO-WH4", "DR-DEMO-108", "2", null, "Balance of the order", 0),
                new Receipt("ENV-LGL", "HO-WH4", "DR-DEMO-105", "10", "9", "One box torn in transit, not accepted", 2),
                new Receipt("TONER-LJ", "HO-WH6", "DR-DEMO-106", "8", null, "First batch", 2),
                new Receipt("TONER-LJ", "HO-WH6", "DR-DEMO-109", "4", null, "Second batch", 2),
                new Receipt("ALCOHOL-500", "HO-WH5", "DR-DEMO-107", "48", null, "Complete; seals intact", 2));
        for (var r : receipts) {
            var order = po.get(r.item());
            var line = api.find(order).orElseThrow().lines().stream().filter(l -> r.item().equals(l.itemCode())).findFirst().orElseThrow().id();
            var iar = inv.iar(sol, order, warehouses.get(r.warehouse()), d.today(), r.dr(), r.remarks() + " (demo)",
                    List.of(new InvDemoSupport.Delivery(line, r.delivered(), r.accepted())), r.status() > 0);
            if (r.status() == 2) {
                inv.acceptIar(iar, ike);
            }
            iars.put(r.dr(), iar);
        }

        // a PR in canvass (quoted, not yet awarded), one waiting for approval, one rejected and two drafts (non-stock items)
        var pantry = proc.draftPr(ria, FUND, o.ho(), "SUPPLIES", "Pantry supplies for the board room (demo)", d.today().plusDays(10), List.of(
                new ProcTestSupport.Item(o.ho(), SUPPLIES, null, "Coffee, 3-in-1, 30 sachets per pack (demo)", "pack", "20", "280.00"),
                new ProcTestSupport.Item(o.ho(), SUPPLIES, null, "Bottled water, 500 ml, 24 per case (demo)", "case", "15", "260.00")));
        proc.submitPr(ria, pantry);
        proc.approvePr(pantry, lou);
        proc.cnas(ken, pantry, "CNAS-" + year + "-DEMO3", d.today(), "APR-" + year + "-DEMO3", d.today(), "PS-DBM Depot Officer (demo)");
        var pantryLines = proc.prLines(ken, pantry);
        proc.quote(ken, pantryLines.get(0), office, "275.00", 3);
        proc.quote(ken, pantryLines.get(0), paper, "268.00", 5);
        proc.quote(ken, pantryLines.get(1), office, "255.00", 3);
        proc.quote(ken, pantryLines.get(1), paper, "262.00", 5);
        var calendars = proc.draftPr(ria, FUND, o.ho(), "SUPPLIES", "Desk calendars and planners for next year (demo)", d.today().plusDays(30), List.of(
                new ProcTestSupport.Item(o.ho(), SUPPLIES, null, "Desk calendar, next year (demo)", "piece", "50", "120.00"),
                new ProcTestSupport.Item(o.ho(), SUPPLIES, null, "Planner, A5, next year (demo)", "piece", "50", "180.00")));
        proc.submitPr(ria, calendars);
        var duplicate = proc.draftPr(ria, FUND, o.ho(), "SUPPLIES", "Ballpens for the training rooms (demo)", d.today().plusDays(14), List.of(
                new ProcTestSupport.Item(o.ho(), SUPPLIES, null, "Ballpen, blue, 12 per box (demo)", "box", "10", "120.00")));
        proc.submitPr(ria, duplicate);
        proc.rejectPr(duplicate, lou, "Already covered by the fourth-quarter office supplies PR (demo)");
        proc.draftPr(ria, FUND, o.ho(), "SUPPLIES", "Whiteboard markers for the training rooms (demo)", d.today().plusDays(21), List.of(
                new ProcTestSupport.Item(o.ho(), SUPPLIES, null, "Whiteboard marker, assorted, 4 per set (demo)", "set", "30", "160.00")));
        proc.draftPr(ria, FUND, o.ho(), "EQUIPMENT", "Extension cords for the ICT section (demo)", d.today().plusDays(21), List.of(
                new ProcTestSupport.Item(o.ho(), SUPPLIES, null, "Extension cord, 4 gang, 5 m (demo)", "piece", "10", "650.00")));

        loadFrameworks(d, proc, ken, lou, office, paper);
        return new Stock(warehouses, iars);
    }

    /** Catalogued items take their name from the item master. */
    private static List<ProcTestSupport.Item> withNames(List<ProcTestSupport.Item> items) {
        return items.stream().map(i -> new ProcTestSupport.Item(i.orgUnitId(), i.accountCode(), i.itemCode(),
                java.util.Arrays.stream(ITEMS).filter(x -> x[0].equals(i.itemCode())).findFirst().orElseThrow()[1], i.unit(), i.quantity(), i.unitCost()))
                .toList();
    }

    /** Framework agreements: two in force, one waiting for approval, one draft and last year's, terminated. */
    private static void loadFrameworks(DemoContext d, ProcDemoSupport proc, long ken, long lou, UUID office, UUID paper) {
        var jan1 = d.today().withDayOfYear(1);
        var dec31 = jan1.plusYears(1).minusDays(1);
        var paperFa = proc.draftFramework(ken, "FA-DEMO-" + jan1.getYear() + "-01", "Bond paper for the year (demo)", paper, jan1, dec31, "250000.00",
                List.of(new ProcDemoSupport.AgreedItem("PAPER-A4", "Bond paper, A4, 500 sheets", "ream", "235.00", "800"),
                        new ProcDemoSupport.AgreedItem(null, "Bond paper, legal, 500 sheets (demo)", "ream", "265.00", "200")));
        var janitorial = proc.draftFramework(ken, "FA-DEMO-" + jan1.getYear() + "-02", "Janitorial supplies (demo)", office, jan1, dec31, "60000.00",
                List.of(new ProcDemoSupport.AgreedItem("ALCOHOL-500", "Isopropyl alcohol, 500 ml (demo)", "bottle", "88.00", "400"),
                        new ProcDemoSupport.AgreedItem("TISSUE-2PLY", "Toilet tissue, 2-ply, 12 rolls per pack (demo)", "pack", "200.00", "120")));
        var toner = proc.draftFramework(ken, "FA-DEMO-" + jan1.getYear() + "-03", "Printer toner and ink (demo)", office, d.today(), dec31.plusYears(1),
                "180000.00", List.of(new ProcDemoSupport.AgreedItem("TONER-LJ", "Toner cartridge, laser printer (demo)", "piece", "2980.00", "60")));
        proc.draftFramework(ken, "FA-DEMO-" + jan1.getYear() + "-04", "Courier services within Metro Manila (demo)", paper, d.today(), dec31.plusYears(1),
                "48000.00", List.of(new ProcDemoSupport.AgreedItem(null, "Document delivery within Metro Manila (demo)", "delivery", "120.00", null)));
        var lastYear = proc.draftFramework(ken, "FA-DEMO-" + (jan1.getYear() - 1) + "-01", "Office supplies, last year (demo)", office, jan1.minusYears(1),
                dec31.minusYears(1), "120000.00", List.of(new ProcDemoSupport.AgreedItem("STAPLER-STD", "Stapler, standard (demo)", "piece", "410.00", "50")));
        for (var fa : List.of(paperFa, janitorial, toner, lastYear)) {
            proc.submitFramework(ken, fa);
        }
        for (var fa : List.of(paperFa, janitorial, lastYear)) {
            proc.approveFramework(fa, lou);
        }
        proc.terminateFramework(ken, lastYear, "Superseded by this year's agreements (demo)");
    }

    // ------------------------------------------------------------------------------------------------------------
    // Inventory movements
    // ------------------------------------------------------------------------------------------------------------

    /**
     * Transfers, adjustments and returns (approved, and one of each waiting), requisitions in every status, and
     * physical counts: three approved (one with a shortage), one waiting for the chief accountant and one in progress.
     */
    private static void loadInventoryMovements(DemoContext d, Offices o, Stock s) {
        long sol = d.user("Sol Supply Officer");
        long ria = d.user("Ria Requisitioner");
        long ina = d.user("Ina Inventory Approver");
        long carla = d.user("Carla Chief Accountant");
        var inv = new InvDemoSupport(d.ctx());
        var wh = s.warehouses();
        var today = d.today();

        record Move(String from, String to, String reason, Map<String, String> lines, boolean approve) {
        }
        for (var m : List.of(new Move("HO-WH3", "FIN-WH1", "Stock the finance office cabinet (demo)", Map.of("STAPLER-STD", "3", "STAPLE-35", "5"), true),
                new Move("HO-WH4", "FIN-WH1", "Folders for the finance office (demo)", Map.of("FOLDER-LGL", "6"), true),
                new Move("HO-WH5", "OPS-WH1", "Sanitation supplies for the operations office (demo)", Map.of("ALCOHOL-500", "12"), true),
                new Move("HO-WH6", "NCR-WH1", "Toner for the NCR-01 branch printers (demo)", Map.of("TONER-LJ", "2"), true),
                new Move("HO-WH4", "OPS-WH1", "Envelopes for the operations office (demo)", Map.of("ENV-LGL", "3"), false))) {
            var t = inv.transfer(sol, wh.get(m.from()), wh.get(m.to()), FUND, today, m.reason(), m.lines());
            inv.submitMovement(sol, t);
            if (m.approve()) {
                inv.approveTransfer(t, ina);
            }
        }
        var broken = inv.adjustment(sol, wh.get("HO-WH5"), FUND, today, "Two bottles broken in handling (demo)", "ALCOHOL-500", "-2", null);
        var found = inv.adjustment(sol, wh.get("HO-WH3"), FUND, today, "Found during shelf rearrangement (demo)", "STAPLE-35", "2", null);
        var leaking = inv.adjustment(sol, wh.get("HO-WH6"), FUND, today, "Cartridge damaged, leaking (demo)", "TONER-LJ", "-1", null);
        for (var a : List.of(broken, found, leaking)) {
            inv.submitMovement(sol, a);
        }
        inv.approveAdjustment(broken, carla);
        inv.approveAdjustment(found, carla);
        var spring = inv.purchaseReturn(sol, s.iars().get("DR-DEMO-101"), today, "Defective spring; replacement requested (demo)", 1, "1");
        var strength = inv.purchaseReturn(sol, s.iars().get("DR-DEMO-107"), today, "Wrong concentration delivered (demo)", 1, "4");
        inv.submitMovement(sol, spring);
        inv.submitMovement(sol, strength);
        inv.approveReturn(spring, ina);

        // requisitions: issued, approved and waiting to be issued, waiting for approval, and a draft (status 3, 2, 1, 0)
        record Requisition(String warehouse, UUID office, String purpose, Map<String, String> lines, int status) {
        }
        for (var r : List.of(new Requisition("FIN-WH1", o.fin(), "Stapling supplies for the finance office (demo)", Map.of("STAPLER-STD", "2", "STAPLE-35", "3"), 3),
                new Requisition("FIN-WH1", o.fin(), "Folders for the year-end files (demo)", Map.of("FOLDER-LGL", "4"), 3),
                new Requisition("OPS-WH1", o.ops(), "Sanitation of the operations office (demo)", Map.of("ALCOHOL-500", "6"), 3),
                new Requisition("HO-WH3", o.ho(), "Staplers for new staff (demo)", Map.of("STAPLER-STD", "2"), 3),
                new Requisition("HO-WH4", o.ho(), "Folders for the records section (demo)", Map.of("FOLDER-LGL", "4"), 3),
                new Requisition("HO-WH6", o.ho(), "Toner for the accounting printers (demo)", Map.of("TONER-LJ", "3"), 3),
                new Requisition("HO-WH5", o.ho(), "Alcohol for the front desk (demo)", Map.of("ALCOHOL-500", "6"), 2),
                new Requisition("NCR-WH1", o.ncr(), "Toner for the branch printer (demo)", Map.of("TONER-LJ", "1"), 2),
                new Requisition("HO-WH3", o.fin(), "Staple wire for the cashiers (demo)", Map.of("STAPLE-35", "4"), 1),
                new Requisition("OPS-WH1", o.ops(), "Alcohol refill for the operations office (demo)", Map.of("ALCOHOL-500", "3"), 0))) {
            var ris = inv.ris(ria, r.office(), wh.get(r.warehouse()), FUND, r.purpose(), r.lines());
            if (r.status() >= 1) {
                inv.submitRis(ria, ris);
            }
            if (r.status() >= 2) {
                inv.approveRis(ris, ina);
            }
            if (r.status() == 3) {
                inv.issueRis(sol, ris);
            }
        }

        // physical counts, opened after the movements above
        for (var c : List.of(new String[] {"FIN-WH1", null}, new String[] {"HO-WH4", "FOLDER-LGL"}, new String[] {"OPS-WH1", null})) {
            var count = inv.count(sol, wh.get(c[0]), FUND, today, "Quarterly count (demo)", c[1], "1", true);
            inv.approveCount(count, carla);
        }
        inv.count(sol, wh.get("NCR-WH1"), FUND, today, "Branch count (demo)", null, null, true);
        inv.count(sol, wh.get("HO-WH3"), FUND, today, "Spot count, in progress (demo)", null, null, false);
    }

    // ------------------------------------------------------------------------------------------------------------
    // Property (PPE and semi-expendables)
    // ------------------------------------------------------------------------------------------------------------

    /** An opening asset: class, description, serial number, cost, years since acquisition, location. */
    private record Asset(String cls, String description, String serial, String cost, int years, String location) {
    }

    /** Held by the all-roles account (HO-FIN): four PARs' worth of PPE and two ICSs' worth of semi-expendables. */
    private static final List<Asset> MINE_PPE = List.of(
            new Asset("ICT", "Laptop computer, 14-inch (demo)", "LT-D001", "62000.00", 1, "Finance office"),
            new Asset("ICT", "Tablet computer, 12-inch (demo)", "TB-D001", "52000.00", 1, "Finance office"),
            new Asset("ICT", "All-in-one printer, A3 (demo)", "PR-D001", "58000.00", 2, "Finance office"),
            new Asset("ICT", "Document scanner, high-speed (demo)", "SC-D001", "75000.00", 2, "Finance office"),
            new Asset("ICT", "Network storage, 4-bay (demo)", "NAS-D001", "68000.00", 3, "Finance office server closet"),
            new Asset("ICT", "Video conferencing set (demo)", "VC-D001", "85000.00", 1, "Finance conference room"));
    private static final List<Asset> MINE_SEMI = List.of(
            new Asset("FURN", "Office chair, ergonomic (demo)", "CH-D001", "8500.00", 1, "Finance office"),
            new Asset("FURN", "Mobile pedestal, 3-drawer (demo)", "MP-D001", "6800.00", 1, "Finance office"),
            new Asset("FURN", "Filing cabinet, 4-drawer, steel (demo)", "FC-D001", "14500.00", 2, "Finance office"),
            new Asset("FURN", "Office desk, L-type (demo)", "OD-D001", "18000.00", 2, "Finance office"));

    /** In storage at HO-OPS: kept (impairment, repairs), and old property to be disposed of. */
    private static final List<Asset> STORED = List.of(
            new Asset("ICT", "Server, rack-mounted (demo)", "SV-D001", "180000.00", 2, "Operations storage room"),
            new Asset("ICT", "Network switch, 48-port (demo)", "NS-D001", "72000.00", 2, "Operations storage room"),
            new Asset("ICT", "Uninterruptible power supply, 3 kVA (demo)", "UPS-D001", "56000.00", 3, "Operations storage room"),
            new Asset("ICT", "Spare laptop computer, 14-inch (demo)", "LT-D009", "60000.00", 2, "Operations storage room"));
    private static final List<Asset> OLD = List.of(
            new Asset("ICT", "Photocopier, analog (demo)", "PC-D001", "85000.00", 8, "Operations storage room"),
            new Asset("ICT", "Typewriter, electric (demo)", "TW-D001", "52000.00", 9, "Operations storage room"),
            new Asset("ICT", "Server, tower, old (demo)", "SV-D000", "120000.00", 7, "Operations storage room"),
            new Asset("ICT", "CRT monitor set (demo)", "CRT-D001", "50000.00", 9, "Operations storage room"),
            new Asset("ICT", "Fax machine, plain paper (demo)", "FX-D001", "51000.00", 8, "Operations storage room"),
            new Asset("FURN", "Conference table, wooden (demo)", "CT-D001", "30000.00", 10, "Operations storage room"),
            new Asset("FURN", "Steel shelving, 6 layers (demo)", "SS-D001", "9000.00", 8, "Operations storage room"),
            new Asset("FURN", "Visitor chairs, set of 4 (demo)", "VC-D000", "12000.00", 8, "Operations storage room"),
            new Asset("ICT", "Laptop computer, old model (demo)", "LT-D000", "55000.00", 6, "Operations storage room"),
            new Asset("ICT", "Plotter printer, wide-format (demo)", "PL-D001", "150000.00", 7, "Operations storage room"));

    /**
     * Property of the all-roles account and three staff in HO-FIN and HO-OPS: PAR/ICS (one draft), transfers and
     * returns, repairs, disposals, this year's depreciation up to the month before last, impairments, physical
     * counts, two registrations waiting for approval, and more leases.
     */
    private void loadProperty(DemoContext d, Offices o) {
        long pat = d.user("Pat Property Officer");
        long ray = d.user("Ray Property Approver");
        long wes = d.user("Wes AR Accountant");
        var fa = new FaDemoSupport(d.ctx());
        var ar = new ArTestSupport(d.ctx());

        // employees: the all-roles account (linked to its sign-in, so "My accountability" shows its property) and three staff
        long meUser = d.user(DemoContext.ALL_ROLES_USER);
        var me = d.jdbc().sql("SELECT public_id FROM ar.employee WHERE fas_user_id = :u").param("u", meUser).query(UUID.class).optional()
                .orElseGet(() -> ar.employee(wes, "EMP-1001", DemoContext.ALL_ROLES_USER, o.fin(), null, new IdentityFixtures(d.ctx()).publicId(meUser)));
        var rico = ar.employee(wes, "EMP-1002", "Rico Dela Paz", o.fin(), null);
        var lara = ar.employee(wes, "EMP-1003", "Lara Mendoza", o.ops(), null);
        var tomas = ar.employee(wes, "EMP-1004", "Tomas Villanueva", o.ops(), null);
        // a contract-of-service worker: not a plantilla employee, so the chair issued to them is covered by a letter of undertaking
        var nina = ar.employee(wes, "COS-0001", "Nina Castillo", o.ops(), "Encoder (contract of service)", "CONTRACT_OF_SERVICE");

        java.util.function.BiFunction<Asset, UUID, UUID> register = (a, office) -> fa.approvedOpening(pat, ray, a.cls(), a.description(), null, a.serial(),
                a.cost(), d.today().minusYears(a.years()).withDayOfMonth(1).plusDays(14), FUND, office, a.location());
        var minePpe = MINE_PPE.stream().map(a -> register.apply(a, o.fin())).toList();
        var mineSemi = MINE_SEMI.stream().map(a -> register.apply(a, o.fin())).toList();
        var r1 = register.apply(new Asset("ICT", "Laptop computer, 15-inch (demo)", "LT-D002", "65000.00", 1, "Finance office"), o.fin());
        var r2 = register.apply(new Asset("ICT", "Laser printer, network (demo)", "PR-D002", "52000.00", 2, "Finance office"), o.fin());
        var r3 = register.apply(new Asset("FURN", "Office chair, ergonomic (demo)", "CH-D002", "8500.00", 1, "Finance office"), o.fin());
        var r4 = register.apply(new Asset("FURN", "Steel cabinet, 2-door (demo)", "SC-D002", "12000.00", 3, "Finance office"), o.fin());
        var l1 = register.apply(new Asset("ICT", "Laptop computer, 14-inch (demo)", "LT-D003", "62000.00", 1, "Operations office"), o.ops());
        var l2 = register.apply(new Asset("ICT", "Digital camera, mirrorless (demo)", "CM-D001", "55000.00", 2, "Operations office"), o.ops());
        var l3 = register.apply(new Asset("FURN", "Office table, 6-seater (demo)", "OT-D001", "22000.00", 4, "Operations office"), o.ops());
        var t1 = register.apply(new Asset("ICT", "Laptop computer, 13-inch (demo)", "LT-D004", "58000.00", 1, "Operations office"), o.ops());
        var t2 = register.apply(new Asset("ICT", "Wireless access point set (demo)", "AP-D001", "54000.00", 2, "Operations office"), o.ops());
        var stored = STORED.stream().map(a -> register.apply(a, o.ops())).toList();
        var old = OLD.stream().map(a -> register.apply(a, o.ops())).toList();

        // PAR and ICS: the all-roles account's ten items on five documents (two acknowledged), and the staff's
        var jan = d.today().withDayOfYear(1);
        var par1 = fa.accountability(pat, me, daysAgo(d, 200), "Issued on assumption of duty (demo)", minePpe.subList(0, 2), true);
        fa.accountability(pat, me, daysAgo(d, 150), null, minePpe.subList(2, 4), true);
        fa.accountability(pat, me, daysAgo(d, 90), "For the finance office's records system (demo)", minePpe.subList(4, 6), true);
        var ics1 = fa.accountability(pat, me, daysAgo(d, 200), null, mineSemi.subList(0, 2), true);
        fa.accountability(pat, me, daysAgo(d, 120), null, mineSemi.subList(2, 4), true);
        fa.acknowledge(pat, par1, DemoContext.ALL_ROLES_USER, daysAgo(d, 199));
        fa.acknowledge(pat, ics1, DemoContext.ALL_ROLES_USER, daysAgo(d, 199));
        fa.accountability(pat, rico, daysAgo(d, 180), null, List.of(r1, r2), true);
        fa.accountability(pat, rico, daysAgo(d, 180), null, List.of(r3, r4), true);
        fa.accountability(pat, lara, daysAgo(d, 160), null, List.of(l1, l2), true);
        fa.accountability(pat, lara, daysAgo(d, 160), null, List.of(l3), true);
        fa.accountability(pat, tomas, daysAgo(d, 140), null, List.of(t1, t2), true);
        var c1 = register.apply(new Asset("FURN", "Office chair, mesh back (demo)", "CH-D003", "6500.00", 1, "Operations office"), o.ops());
        fa.accountability(pat, nina, daysAgo(d, 60), "Issued under a letter of undertaking (demo)", List.of(c1), true);

        // this year's depreciation, month by month, up to the month before last
        long carla = d.user("Carla Chief Accountant");
        var last = YearMonth.from(d.today()).minusMonths(2);
        depreciationRuns = 0;
        for (var m = YearMonth.from(jan); !m.isAfter(last); m = m.plusMonths(1)) {
            fa.postedDepreciation(pat, carla, m.toString());
            depreciationRuns++;
        }

        // repairs: back in service, beyond repair (to be disposed of) and still out
        record Repair(UUID asset, int sentDaysAgo, String repairer, String problem, Integer back, String outcome, String cost, String finding) {
        }
        for (var r : List.of(new Repair(stored.get(2), 60, "Demo Power Systems", "Battery no longer holds a charge", 50, "REPAIRED", "4500.00", "Batteries replaced"),
                new Repair(l2, 40, "Demo Camera Service Center", "Shutter jams", 30, "REPAIRED", "2800.00", null),
                new Repair(r2, 20, "Demo Printer Clinic", "Paper feed fails", 15, "REPAIRED", "1500.00", "Pick-up roller replaced"),
                new Repair(minePpe.get(2), 25, "Demo Printer Clinic", "Streaks on scanned copies", 18, "REPAIRED", "1200.00", null),
                new Repair(old.get(0), 100, "Demo Office Machines", "Drum and fuser worn out", 95, "BEYOND_REPAIR", "0.00", "Parts no longer manufactured"),
                new Repair(old.get(2), 90, "Demo ICT Services", "Does not boot", 80, "BEYOND_REPAIR", "0.00", "Motherboard failed; no parts available"),
                new Repair(old.get(8), 70, "Demo ICT Services", "Display and keyboard failed", 65, "BEYOND_REPAIR", "0.00", "Repair costs more than a new unit"),
                new Repair(old.get(9), 45, "Demo Office Machines", "Print head damaged", 35, "BEYOND_REPAIR", "0.00", "Model discontinued; no print heads"),
                new Repair(stored.get(3), 10, "Demo ICT Services", "Battery swelling", null, null, null, null),
                new Repair(t2, 5, "Demo Network Services", "Intermittent connection", null, null, null, null))) {
            var id = fa.sendForRepair(pat, r.asset(), daysAgo(d, r.sentDaysAgo()), r.repairer(), r.problem() + " (demo)", "JO-" + (1000 + r.sentDaysAgo()),
                    r.cost() == null ? "3000.00" : r.cost());
            if (r.outcome() != null) {
                fa.closeRepair(pat, id, daysAgo(d, r.back()), r.outcome(), r.cost(), r.finding() == null ? null : r.finding() + " (demo)");
            }
        }
        for (var i : List.of(1, 3, 4)) {
            fa.report(pat, old.get(i), "UNSERVICEABLE", "Found unserviceable on inspection; Inventory and Inspection Report of Unserviceable Property (demo)");
        }

        // gate passes: three back, two still out (one past its expected return) and one not coming back on the pass
        record Pass(UUID asset, String carrier, String purpose, int outDaysAgo, Integer expectedIn, Integer backDaysAgo) {
        }
        for (var g : List.of(new Pass(minePpe.get(0), null, "Supplier site inspection", 30, 3, 28), new Pass(l2, "Lara Mendoza", "Coverage of a draw event", 25, 2, 24),
                new Pass(minePpe.get(1), null, "Training at the regional office", 20, 5, 15),
                new Pass(mineSemi.get(0), "Rico Dela Paz", "Field audit of a branch", 6, 10, null),
                new Pass(minePpe.get(4), null, "Loaned for an off-site meeting", 12, 4, null),
                new Pass(mineSemi.get(1), "Demo Upholstery Shop", "Reupholstery at the supplier's shop", 3, null, null))) {
            var id = fa.gatePass(pat, g.asset(), daysAgo(d, g.outDaysAgo()), g.carrier(), g.purpose() + " (demo)",
                    g.expectedIn() == null ? null : daysAgo(d, g.outDaysAgo()).plusDays(g.expectedIn()));
            if (g.backDaysAgo() != null) {
                fa.gatePassReturned(pat, id, daysAgo(d, g.backDaysAgo()));
            }
        }

        // transfers and returns: seven approved, two waiting for Ray, one draft
        record Move(UUID from, UUID to, UUID asset, String reason, int status) {
        }
        for (var m : List.of(new Move(rico, lara, r1, "Reassigned to the operations office", 2), new Move(lara, tomas, l1, "Field work in the region", 2),
                new Move(tomas, rico, t1, "Replacement for a defective unit", 2), new Move(rico, null, r4, "No longer needed by the office", 2),
                new Move(lara, null, l3, "Office reorganized", 2), new Move(rico, tomas, r3, "Seat transferred with the staff", 2),
                new Move(lara, rico, r1, "Returned after the audit", 2), new Move(tomas, lara, l1, "Back to the operations office", 1),
                new Move(rico, null, t1, "Retiring from the service", 1), new Move(rico, me, r2, "Printer moved to the finance team lead", 0))) {
            var t = fa.transfer(pat, m.from(), m.to(), daysAgo(d, 3), m.reason() + " (demo)", List.of(m.asset()), m.status() > 0);
            if (m.status() == 2) {
                fa.approveTransfer(t, ray);
            }
        }

        // disposals of the old property: six approved, two waiting for Ray, two drafts
        record Disposal(int asset, String mode, String proceeds, int status) {
        }
        for (var x : List.of(new Disposal(0, "PUBLIC_AUCTION", "3500.00", 2), new Disposal(1, "PUBLIC_AUCTION", "800.00", 2), new Disposal(2, "DESTRUCTION", "0", 2),
                new Disposal(3, "DESTRUCTION", "0", 2), new Disposal(4, "PUBLIC_AUCTION", "500.00", 2), new Disposal(5, "DONATION", "0", 2),
                new Disposal(6, "PUBLIC_AUCTION", "1200.00", 1), new Disposal(7, "DONATION", "0", 1), new Disposal(8, "DESTRUCTION", "0", 0),
                new Disposal(9, "PUBLIC_AUCTION", "6000.00", 0))) {
            var id = fa.disposal(pat, x.mode(), daysAgo(d, 2), "Unserviceable per IIRUP; disposal committee resolution (demo)", List.of(old.get(x.asset())),
                    x.proceeds(), x.status() > 0);
            if (x.status() == 2) {
                fa.approveDisposal(id, ray);
            }
        }

        // impairments, dated the month after the last depreciation: two approved, one waiting for Carla, one rejected
        if (depreciationRuns > 0) {
            long ben = d.user("Ben Accountant");
            var on = last.plusMonths(1).atDay(1);
            record Impairment(UUID asset, String share, String basis, int status) {
            }
            for (var i : List.of(new Impairment(stored.get(0), "0.55", "Obsolete after the data centre migration", 2),
                    new Impairment(stored.get(1), "0.70", "Two port banks failed; vendor quotation for a used unit", 2),
                    new Impairment(t2, "0.80", "Intermittent faults; repair estimate pending", 1),
                    new Impairment(minePpe.get(5), "0.75", "Newer conferencing standard adopted", 0))) {
                var recoverable = fa.bookValue(ben, i.asset()).multiply(new BigDecimal(i.share())).setScale(2, RoundingMode.HALF_UP).toPlainString();
                var id = fa.impairment(ben, i.asset(), on, recoverable, i.basis() + " (demo)");
                if (i.status() == 2) {
                    fa.approveImpairment(id, carla);
                } else if (i.status() == 0) {
                    fa.rejectImpairment(id, carla, "Value in use supports the carrying amount (demo)");
                }
            }
        }

        // physical counts of HO-FIN and HO-OPS (approved; none left waiting for Ray), and one in progress
        var committee = "Inventory committee (demo)";
        for (var c : List.of(new Object[] {"PPE", o.fin(), null}, new Object[] {"SEMI_EXPENDABLE", o.fin(), null},
                new Object[] {"PPE", o.ops(), "Wireless access point"})) {
            var count = fa.count(pat, (String) c[0], FUND, (UUID) c[1], d.today(), committee, (String) c[2], null, true);
            fa.approveCount(count, ray);
        }
        fa.count(pat, "SEMI_EXPENDABLE", FUND, o.ops(), d.today(), committee, null, 1, false);

        // waiting for Ray: two registrations; a draft PAR of the repaired UPS for Tomas
        fa.pendingOpening(pat, "ICT", "Smart television, 65-inch (demo)", null, "TV-D001", "68000.00", d.today().minusMonths(3), FUND, o.ops(),
                "Operations conference room");
        fa.pendingOpening(pat, "FURN", "Executive chair (demo)", null, "EC-D001", "15000.00", d.today().minusMonths(2), FUND, o.fin(), "Finance office");
        fa.accountability(pat, tomas, d.today(), "For the branch visit (demo)", List.of(stored.get(2)), false);

        // more leases: six as lessee in force, and two as lessor that have ended (the report's rental income is unchanged)
        var leases = new FaTestSupport(d.ctx());
        var t = d.today();
        Object[][] list = {
                {"LESSEE", "Parking slots, 20 slots (demo)", "Mandaluyong City", "Demo Parking Services Inc.", "LP-DEMO-01", t.minusMonths(8), t.plusMonths(16), "60000.00"},
                {"LESSEE", "Satellite office, 3rd floor (demo)", "Cebu City", "Demo Properties Cebu", "LS-DEMO-02", t.minusMonths(14), t.plusMonths(10), "95000.00"},
                {"LESSEE", "Records storage, 200 sq m (demo)", "Pasig City", "Demo Storage Co.", "LR-DEMO-03", t.minusMonths(3), t.plusMonths(33), "45000.00"},
                {"LESSEE", "Branch office space, ground floor (demo)", "Quezon City", "Demo Realty Corp.", "LB-DEMO-04", t.minusMonths(26), t.plusDays(60), "70000.00"},
                {"LESSEE", "Training venue (demo)", "Makati City", "Demo Events Hall", "LT-DEMO-05", t.minusMonths(2), t.plusMonths(10), "25000.00"},
                {"LESSEE", "Motor pool lot (demo)", "Taguig City", "Demo Land Holdings", "LM-DEMO-06", t.minusMonths(11), t.plusMonths(13), "38000.00"},
                {"LESSOR", "Kiosk space, lobby (demo)", "Head office", "Demo Snack Kiosk", "LK-DEMO-07", t.minusMonths(20), t.minusMonths(2), "8000.00"},
                {"LESSOR", "ATM space, ground floor (demo)", "Head office", "Demo Bank ATM Services", "LA-DEMO-08", t.minusMonths(30), t.minusMonths(6), "12000.00"}};
        for (var l : list) {
            leases.lease(pat, (String) l[0], (String) l[1], (String) l[2], (String) l[3], (String) l[4], (LocalDate) l[5], (LocalDate) l[6], (String) l[7], o.ho());
        }
    }
}
