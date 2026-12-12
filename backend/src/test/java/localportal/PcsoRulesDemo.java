package localportal;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.accountspayable.internal.ApDemoSupport;
import ph.gov.pcso.fas.accountspayable.internal.PcsoRulesDemoSupport;
import ph.gov.pcso.fas.documents.internal.SupportingDocumentsTestSupport;
import ph.gov.pcso.fas.documents.internal.TemplateDemoSupport;
import ph.gov.pcso.fas.inventory.internal.InvTestSupport;
import ph.gov.pcso.fas.procurement.PurchaseOrderApi;
import ph.gov.pcso.fas.procurement.internal.PayablesPoDemoSupport;
import ph.gov.pcso.fas.procurement.internal.ProcTestSupport;
import ph.gov.pcso.fas.suppliers.internal.SupplierFixtures;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Increment 101: PCSO's rules that were waiting on PCSO, as approved demo versions (each proposed by Ivan Config Maker
 * and approved by Joy Config Approver, posting rules by Carla and Dante), so the screens run on approved rules and not
 * on defaults. PCSO may replace any of them with its own version under Settings.
 * <ul>
 * <li>Late-delivery penalty (TOR 13.13, CL-018/CL-086): the IRR of RA 12009 Sec. 71.1.4 rule, approved, posting to
 * 40202230 Fines and Penalties - Business Income (Revised Chart of Accounts for Government Corporations). A PO of
 * thermal paper delivered 25 days late: the penalty computed, set by Olga and approved by Dina, deducted on the
 * voucher and posted when Carla approves it.</li>
 * <li>Withholding tax table with BIR ATCs (TOR 11.3, CL-025/CL-061), its posting rules, the remittance agencies (TOR
 * 11.8, CL-051) and the fund prefixes (TOR 11.2).</li>
 * <li>Transmittal slip (TOR 13.15, CL-096): a PCSO-style layout approved in place of the default.</li>
 * <li>After every other area ({@link #afterAllAreas}): the kinds of claim and their documents (COA Circular 2012-001,
 * TOR 13.1, CL-017/CL-086), and DST and LGU-share tables covering every game in the demo (TOR 11.4-11.5,
 * CL-048/CL-050). These come last because an approved list of kinds of claim makes every voucher name its kind.</li>
 * </ul>
 */
final class PcsoRulesDemo implements DemoArea {

    static final String MAKER = "Ivan Config Maker";
    static final String CHECKER = "Joy Config Approver";
    static final String SUPPLIER = "SUP-TP101";
    static final String INVOICE = "TP-INV-10101";

    /** PCSO's withholding table (demo): RR 2-98 as amended by RR 11-2018, NIRC Sec. 114(C) and 116, with the BIR ATCs of Forms 1601-EQ and 2307. */
    static final String WITHHOLDING = """
            [{"code":"WC158","name":"EWT 1% on goods, juridical payee (demo)","rate":0.01,"base":"EXCL_VAT","vatRate":0.12,"rounding":"HALF_UP","categories":["GOODS"],"atc":"WC158","section":"EXPANDED"},
             {"code":"WI158","name":"EWT 1% on goods, individual payee (demo)","rate":0.01,"base":"EXCL_VAT","vatRate":0.12,"rounding":"HALF_UP","categories":["GOODS_IND"],"atc":"WI158","section":"EXPANDED"},
             {"code":"WC160","name":"EWT 2% on services, juridical payee (demo)","rate":0.02,"base":"EXCL_VAT","vatRate":0.12,"rounding":"HALF_UP","categories":["SERVICES"],"atc":"WC160","section":"EXPANDED"},
             {"code":"WI160","name":"EWT 2% on services, individual payee (demo)","rate":0.02,"base":"EXCL_VAT","vatRate":0.12,"rounding":"HALF_UP","categories":["SERVICES_IND"],"atc":"WI160","section":"EXPANDED"},
             {"code":"WC100","name":"EWT 5% on rentals, juridical lessor (demo)","rate":0.05,"base":"EXCL_VAT","vatRate":0.12,"rounding":"HALF_UP","categories":["RENTAL"],"atc":"WC100","section":"EXPANDED"},
             {"code":"WI100","name":"EWT 5% on rentals, individual lessor (demo)","rate":0.05,"base":"EXCL_VAT","vatRate":0.12,"rounding":"HALF_UP","categories":["RENTAL_IND"],"atc":"WI100","section":"EXPANDED"},
             {"code":"WI010","name":"EWT 5% on professional fees, individual, up to P3M a year (demo)","rate":0.05,"base":"EXCL_VAT","vatRate":0.12,"rounding":"HALF_UP","categories":["PROF_IND"],"atc":"WI010","section":"EXPANDED"},
             {"code":"WI011","name":"EWT 10% on professional fees, individual, over P3M a year (demo)","rate":0.10,"base":"EXCL_VAT","vatRate":0.12,"rounding":"HALF_UP","categories":["PROF_IND_HIGH"],"atc":"WI011","section":"EXPANDED"},
             {"code":"WC010","name":"EWT 10% on professional fees, juridical, up to P720,000 a year (demo)","rate":0.10,"base":"EXCL_VAT","vatRate":0.12,"rounding":"HALF_UP","categories":["PROF_JUR"],"atc":"WC010","section":"EXPANDED"},
             {"code":"WC011","name":"EWT 15% on professional fees, juridical, over P720,000 a year (demo)","rate":0.15,"base":"EXCL_VAT","vatRate":0.12,"rounding":"HALF_UP","categories":["PROF_JUR_HIGH"],"atc":"WC011","section":"EXPANDED"},
             {"code":"WV010","name":"VAT withheld 5% on goods by a government agency (demo)","rate":0.05,"base":"NET_OF_VAT","vatRate":0.12,"rounding":"HALF_UP","categories":["GOODS","GOODS_IND"],"atc":"WV010","section":"BUSINESS","vatStatuses":["VAT"]},
             {"code":"WV020","name":"VAT withheld 5% on services by a government agency (demo)","rate":0.05,"base":"NET_OF_VAT","vatRate":0.12,"rounding":"HALF_UP","categories":["SERVICES","SERVICES_IND","RENTAL","RENTAL_IND","PROF_IND","PROF_IND_HIGH","PROF_JUR","PROF_JUR_HIGH"],"atc":"WV020","section":"BUSINESS","vatStatuses":["VAT"]},
             {"code":"WB080","name":"Percentage tax withheld 3% from non-VAT payees (demo)","rate":0.03,"base":"GROSS","rounding":"HALF_UP","categories":["GOODS","GOODS_IND","SERVICES","SERVICES_IND","RENTAL","RENTAL_IND","PROF_IND","PROF_IND_HIGH","PROF_JUR","PROF_JUR_HIGH"],"atc":"WB080","section":"BUSINESS","vatStatuses":["NON_VAT"]},
             {"code":"DEMO_WT1","name":"EWT 1% on goods, suppliers of the demo's goods category (demo)","rate":0.01,"base":"NET_OF_VAT","vatRate":0.12,"rounding":"HALF_UP","categories":["DEMO_GOODS"],"atc":"WC158"},
             {"code":"DEMO_FT1","name":"Final tax on rentals, the demo's BIR Form 2306 example (demo)","rate":0.20,"base":"GROSS","vatRate":0.12,"rounding":"HALF_UP","categories":["DEMO_FINAL"],"atc":"WF-DEMO","section":"FINAL"}]""";

    /** The agencies of the remittance reports (demo): the liability accounts of the Revised Chart of Accounts for GOCCs. */
    static final String AGENCIES = """
            [{"code":"BIR","name":"Bureau of Internal Revenue","accounts":["20201010"],"columns":["tin","payee","dvNo","date","description","amount"],"dueDay":10,"basis":"NIRC Sec. 58; RR 2-98 Sec. 2.58 (demo)"},
             {"code":"GSIS","name":"Government Service Insurance System","accounts":["20201020"],"columns":["idNo","payee","dvNo","date","description","amount"],"dueDay":10,"basis":"RA 8291 Sec. 6 (demo)"},
             {"code":"PAGIBIG","name":"Home Development Mutual Fund (Pag-IBIG)","accounts":["20201030"],"columns":["idNo","payee","dvNo","date","description","amount"],"dueDay":15,"basis":"RA 9679 Sec. 7 (demo)"},
             {"code":"PHILHEALTH","name":"Philippine Health Insurance Corporation","accounts":["20201040"],"columns":["idNo","payee","dvNo","date","description","amount"],"dueDay":15,"basis":"RA 11223 Sec. 10 (demo)"},
             {"code":"SSS","name":"Social Security System","accounts":["20201110"],"columns":["idNo","payee","dvNo","date","description","amount"],"dueDay":15,"basis":"RA 11199 (demo)"},
             {"code":"LGU","name":"Local government units","accounts":["20201070"],"columns":["payee","dvNo","date","description","amount"],"dueDay":20,"basis":"RA 7160 (demo)"},
             {"code":"NGA","name":"Other national government agencies","accounts":["20201050"],"columns":["payee","dvNo","date","description","amount"],"dueDay":10,"basis":"COA Circular 2020-002 (demo)"},
             {"code":"OTHERS","name":"Cooperatives and employee loans","accounts":["29999990"],"columns":["payee","dvNo","date","description","amount"],"dueDay":15,"basis":"Payroll deduction authorities (demo)"}]""";

    private static final String BURS = "Budget Utilization Request and Status (BURS), certified for availability of allotment";

    /** The documents of goods (the same names as COA Circular 2012-001's built-in list, so either list finds them). */
    static final List<String> GOODS_DOCUMENTS = List.of(BURS, "Purchase order or contract", "Sales or charge invoice", "Delivery receipt",
            "Inspection and Acceptance Report");

    @Override
    public void load(DemoContext d) {
        long ivan = d.user(MAKER);
        long joy = d.user(CHECKER);
        long carla = d.user("Carla Chief Accountant");
        long dante = d.user("Dante Controller");
        var cfg = new ConfigTestSupport(d.ctx());
        var acct = new AccountingFixtures(d.ctx());

        // posting rules: the penalty income and the BIR liability of each ATC
        rule(d, acct, carla, dante, "PENALTY", null, "40202230");
        for (var code : List.of("WC158", "WI158", "WC160", "WI160", "WC100", "WI100", "WI010", "WI011", "WC010", "WC011", "WV010", "WV020", "WB080")) {
            rule(d, acct, carla, dante, "WITHHOLDING", code, "20201010");
        }
        // the settings, each approved by a second person
        cfg.approved(ivan, joy, "ap.late-delivery-penalty", "{\"ratePerDay\":0.001,\"graceDays\":0,\"maxRatio\":0.10,\"rescissionRatio\":0.10}",
                after(d, "ap.late-delivery-penalty"));
        cfg.approved(ivan, joy, "ap.withholding-taxes", WITHHOLDING, after(d, "ap.withholding-taxes"));
        cfg.approved(ivan, joy, "ap.remittance-agencies", AGENCIES, after(d, "ap.remittance-agencies"));
        cfg.approved(ivan, joy, "ap.dv-fund-prefixes", "{\"CHARITY\":\"CF\",\"PRIZE\":\"PF\",\"OPERATING\":\"OF\"}", after(d, "ap.dv-fund-prefixes"));

        transmittalSlip(d, ivan, joy);
        lateDelivery(d);
    }

    /** The PCSO-style transmittal slip replaces the one in force; a restore waiting for approval is decided first (one at a time). */
    private static void transmittalSlip(DemoContext d, long ivan, long joy) {
        d.jdbc().sql("SELECT public_id FROM doc.template_version WHERE document_type = 'TRANSMITTAL_SLIP' AND status = 'PENDING'").query(UUID.class).list()
                .forEach(id -> new WorkflowFixtures(d.ctx()).reject("DOC_TEMPLATE", id, joy, "Replaced by the PCSO-style layout (demo)"));
        String body;
        try (var in = PcsoRulesDemo.class.getResourceAsStream("/localportal/pcso-transmittal-slip-demo.html")) {
            body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        new TemplateDemoSupport(d.ctx()).approvedVersion(ivan, joy, "TRANSMITTAL_SLIP", old -> body,
                "PCSO-style layout: agency header, form number, noted-by signature and copy distribution (demo)", null);
    }

    /**
     * Thermal paper rolls ordered 45 days ago for delivery 20 days later, delivered and accepted today: 25 days late. At
     * one tenth of one percent a day of P30,000 the penalty is P750.00 (cap: ten percent of the PO, P3,000.00).
     */
    private static void lateDelivery(DemoContext d) {
        long gio = d.user("Gio Supplier Admin");
        long hana = d.user("Hana Supplier Approver");
        long olga = d.user("Olga AP Clerk");
        long dina = d.user("Dina Department Manager");
        long carla = d.user("Carla Chief Accountant");
        var today = d.today();
        var supplier = new SupplierFixtures(d.ctx()).supplier(gio, hana, SUPPLIER, "Demo Thermal Paper Trading Corp. (demo)", "000910101-00000", "GOODS",
                "20101010");
        var po = new PayablesPoDemoSupport(d.ctx()).approvedPo(d.user("Ria Requisitioner"), d.user("Ken Procurement Officer"),
                d.user("Lou Procurement Approver"), "OPERATING", d.ho(), "Thermal paper rolls for the lotto terminals (demo)",
                List.of(new ProcTestSupport.Item(d.ho(), "50203010", null, "Thermal paper roll, 80 mm x 70 m", "roll", "400", "75.00")), supplier,
                List.of("75.00"), today, "Head office supply room");
        var room = d.jdbc().sql("SELECT public_id FROM inv.warehouse WHERE code = 'HO-WH1'").query(UUID.class).single();
        long line = d.bean(PurchaseOrderApi.class).find(po).orElseThrow().lines().getFirst().id();
        new InvTestSupport(d.ctx()).acceptedIar(d.user("Sol Supply Officer"), d.user("Ike Inspection Officer"), po, room, today, "DR-TP-10101",
                List.of(new InvTestSupport.Delivered(line, "400", null)));
        // synthetic dates: the PO screens refuse a delivery date already past, so the order's dates are set back as if issued 45 days ago
        d.jdbc().sql("UPDATE procurement.purchase_order SET po_date = :p, expected_delivery = :e WHERE public_id = :id").param("p", today.minusDays(45))
                .param("e", today.minusDays(25)).param("id", po).update();

        var ap = new ApDemoSupport(d.ctx());
        var invoice = ap.invoice(olga, po, INVOICE, today, "30000.00", null, List.of(new ApDemoSupport.InvoiceLine(line, "400", "75.00")));
        ap.submitInvoice(olga, invoice);
        ap.approveInvoice(dina, invoice);
        new PcsoRulesDemoSupport(d.ctx()).penalize(olga, dina, invoice);
        var dv = ap.voucherFromInvoice(olga, invoice, today, "Thermal paper rolls for the lotto terminals, less liquidated damages for 25 days' delay (demo)");
        ap.claimType(olga, dv, "GOODS");
        var docs = new SupportingDocumentsTestSupport(d.ctx());
        GOODS_DOCUMENTS.forEach(k -> docs.attach(olga, "DISBURSEMENT_VOUCHER", dv.toString(), k));
        ap.approveVoucher(carla, dv);
    }

    /**
     * Run by {@link DemoData} once every area is loaded: the kinds of claim (an approved list makes every voucher and
     * request name its kind and carry its documents, which the other areas' vouchers were not written for), and the DST
     * and LGU-share tables built over every game the areas created.
     */
    static void afterAllAreas(DemoContext d) {
        long ivan = d.user(MAKER);
        long joy = d.user(CHECKER);
        var cfg = new ConfigTestSupport(d.ctx());
        cfg.approved(ivan, joy, "ap.claim-types", CLAIM_TYPES, after(d, "ap.claim-types"));

        // every game: its product line's ticket price, and its LGU share rule
        var games = d.jdbc().sql("SELECT code, product_line FROM rev.game ORDER BY code").query((rs, n) -> new String[] {rs.getString(1), rs.getString(2)}).list();
        var prices = new LinkedHashMap<String, String>(Map.of("LOTTO", "20", "DIGIT", "12", "KENO", "12", "STL", "10", "INSTANT", "20"));
        var lotto = new LinkedHashSet<>(List.of("LOTTO"));
        var stl = new LinkedHashSet<>(List.of("STL"));
        var others = new LinkedHashSet<>(List.of("DIGIT", "KENO", "INSTANT"));
        for (var g : games) {
            var line = g[1] == null ? "" : g[1].trim().toUpperCase();
            prices.put(g[0], prices.getOrDefault(line, "20"));
            (line.equals("STL") ? stl : line.equals("LOTTO") || line.isEmpty() ? lotto : others).add(line.isEmpty() ? g[0] : line);
        }
        var p = new StringBuilder();
        prices.forEach((k, v) -> p.append(p.isEmpty() ? "" : ",").append('"').append(k).append("\":").append(v));
        cfg.approved(ivan, joy, "ap.dst", "{\"rate\":0.20,\"perPeso\":1.00,\"ticketPrices\":{" + p + "},\"dueDays\":5,\"fund\":\"OPERATING\","
                + "\"expenseAccount\":\"50215010\",\"payeeSupplierCode\":\"BIR\"}", after(d, "ap.dst"));
        cfg.approved(ivan, joy, "ap.lgu-shares", "{\"base\":\"NET_SHARE\",\"fund\":\"CHARITY\",\"expenseAccount\":\"50214030\",\"rules\":["
                + "{\"productLines\":" + json(lotto) + ",\"city\":0.05,\"municipality\":0.03,\"provinceOfMunicipality\":0.02,\"provinceOfCity\":0,"
                + "\"source\":\"EO 357 s. 1996 (demo)\"},"
                + "{\"productLines\":" + json(stl) + ",\"city\":0.10,\"municipality\":0.10,\"provinceOfMunicipality\":0.05,\"provinceOfCity\":0.05,"
                + "\"source\":\"2020 STL Revised IRR Sec. 39 (demo)\"},"
                + "{\"productLines\":" + json(others) + ",\"city\":0.05,\"municipality\":0.03,\"provinceOfMunicipality\":0.02,\"provinceOfCity\":0,"
                + "\"source\":\"PCSO board resolution applying EO 357 to the other games (demo)\"}]}", after(d, "ap.lgu-shares"));
    }

    private static String json(java.util.Collection<String> values) {
        var out = new ArrayList<String>();
        values.forEach(v -> out.add("\"" + v + "\""));
        return "[" + String.join(",", out) + "]";
    }

    /** The kinds of claim PCSO pays (demo), with the documents COA Circular 2012-001 lists for each. */
    static final String CLAIM_TYPES = """
            [{"code":"GOODS","name":"Supplies, materials and goods (demo)","documents":["%1$s","Purchase order or contract","Sales or charge invoice","Delivery receipt","Inspection and Acceptance Report"]},
             {"code":"REPAIRS","name":"Repairs and maintenance (demo)","documents":["%1$s","Job order or contract","Pre-repair inspection report","Statement of account or billing","Sales or charge invoice","Post-repair inspection report","Certificate of acceptance"]},
             {"code":"INFRASTRUCTURE","name":"Infrastructure projects, progress or final billing (demo)","documents":["%1$s","Contract and notice to proceed","Statement of work accomplished","Inspection report","Certificate of completion (final billing)"]},
             {"code":"CONSULTANCY","name":"Consulting services (demo)","documents":["%1$s","Contract and notice to proceed","Statement of account or billing","Accomplishment or progress report accepted by the end-user"]},
             {"code":"PROFESSIONAL","name":"Professional services and contracts of service (demo)","documents":["%1$s","Contract of service or job order","Certificate of services rendered or accomplishment report","Daily time record or attendance sheet"]},
             {"code":"SERVICES","name":"General services: janitorial, security, messengerial (demo)","documents":["%1$s","Contract or job order","Statement of account or billing","Certificate of services rendered or accomplishment report"]},
             {"code":"SALARIES","name":"Salaries, wages and allowances (demo)","documents":["%1$s","Approved payroll","Daily time records approved by the supervisor","Approved leave applications, if any"]},
             {"code":"TRAVEL","name":"Local travel expenses, reimbursement (demo)","documents":["%1$s","Approved travel order","Itinerary of travel","Certificate of travel completed","Certificate of appearance or attendance","Receipts or certification of expenses not requiring receipts"]},
             {"code":"PRIZES","name":"Payment of prizes to winners (demo)","documents":["Prize claim form","Validated winning ticket","Valid government-issued ID of the winner","Draw results certified by the draw committee"]},
             {"code":"CHARITY","name":"Charity and medical assistance (demo)","documents":["%1$s","Application for assistance","Medical abstract or clinical summary","Statement of account or quotation of the hospital or supplier","Guarantee letter","Social case study report or certificate of indigency","Valid ID of the patient or representative"]},
             {"code":"UTILITIES","name":"Utilities: power, water, telephone, internet (demo)","documents":["%1$s","Statement of account or bill"]},
             {"code":"RENT","name":"Rental of space or equipment (demo)","documents":["%1$s","Lease contract","Statement of account or billing"]},
             {"code":"CASH_ADVANCE","name":"Cash advances for special purposes or travel (demo)","documents":["%1$s","Approved cash advance request","Authority of the accountable officer, bonded","Approved travel order or program of activities","Certification that earlier cash advances are liquidated"]},
             {"code":"PETTY_CASH","name":"Replenishment of the petty cash fund (demo)","documents":["Report of Paid Petty Cash Vouchers","Paid petty cash vouchers with their receipts"]},
             {"code":"REMITTANCE","name":"Remittance of taxes, contributions and LGU shares (demo)","documents":["Return or remittance form","Schedule or list of payees"]}]"""
            .formatted(BURS);

    /** An approved version takes effect after the latest one (history is not rewritten): the day after it, or 2 January 2000. */
    static LocalDate after(DemoContext d, String key) {
        return d.jdbc().sql("SELECT TOP 1 effective_from FROM cfg.config_version WHERE config_key = :k AND scope_ref = '' AND status = 'APPROVED' "
                + "ORDER BY effective_from DESC").param("k", key).query(LocalDate.class).optional().map(x -> x.plusDays(1))
                .orElse(AccountingFixtures.EPOCH.plusDays(1));
    }

    /** An AP_VOUCHER posting rule, unless one is already approved for the role and subtype. */
    private static void rule(DemoContext d, AccountingFixtures acct, long maker, long approver, String role, String subtype, String account) {
        var n = d.jdbc().sql("SELECT COUNT(*) FROM acct.posting_rule WHERE event_type = 'AP_VOUCHER' AND account_role = :r AND fund_code IS NULL "
                + "AND ISNULL(subtype, '') = :s AND status = 'APPROVED'").param("r", role).param("s", subtype == null ? "" : subtype).query(Integer.class).single();
        if (n == 0) {
            acct.rule(maker, approver, "AP_VOUCHER", role, null, subtype, account);
        }
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("ap.delivery_penalty", 1);
    }
}
