package localportal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Testcontainers;
import ph.gov.pcso.fas.FasApplication;
import ph.gov.pcso.fas.documents.internal.DocumentPrinting;
import ph.gov.pcso.fas.support.Actors;

/** The demo portal starts with its data loaded, and every area has the records it promises. */
@SpringBootTest(classes = FasApplication.class)
@Import(LocalPortalConfig.class)
@Testcontainers(disabledWithoutDocker = true)
@Tag("db")
class DemoDataIT {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ApplicationContext ctx;

    @Test
    void everyAreaHasItsRecords() {
        var shortfalls = new TreeMap<String, String>();
        for (var area : DemoData.AREAS) {
            area.expected().forEach((table, min) -> {
                var n = jdbc.sql("SELECT COUNT(*) FROM " + table).query(Integer.class).single();
                if (n < min) {
                    shortfalls.put(table, area.getClass().getSimpleName() + ": " + n + " of " + min);
                }
            });
        }
        assertThat(shortfalls).isEmpty();
    }

    @Test
    void theCoaFinancialStatementsAgreeWithEachOther() {
        var user = jdbc.sql("SELECT id FROM iam.fas_user WHERE display_name = :n").param("n", DemoContext.ALL_ROLES_USER).query(Long.class).single();
        var coa = new ph.gov.pcso.fas.financialreporting.internal.CoaStatementsSupport(ctx);
        int year = LocalDate.now().getYear();
        int period = LocalDate.now().getMonthValue();
        var sfp = Actors.as(user, () -> coa.run("COA_SFP", year, period));
        var sci = Actors.as(user, () -> coa.run("COA_SCI", year, period));
        var sce = Actors.as(user, () -> coa.run("COA_SCE", year, period));
        var scf = Actors.as(user, () -> coa.run("COA_SCF", year, period));
        assertThat(sfp.get("TOTAL ASSETS")).as("the statement of financial position balances").isEqualByComparingTo(sfp.get("TOTAL LIABILITIES AND EQUITY"));
        assertThat(sfp.get("TOTAL ASSETS")).isPositive();
        assertThat(sce.get("Balance at the end of the period")).as("equity agrees").isEqualByComparingTo(sfp.get("TOTAL EQUITY"));
        assertThat(sce.get("Net income/(loss) for the period")).as("net income agrees").isEqualByComparingTo(sci.get("NET INCOME/(LOSS)"));
        assertThat(scf.get("CASH AND CASH EQUIVALENTS, END OF THE PERIOD")).as("cash agrees").isEqualByComparingTo(sfp.get("Cash and cash equivalents"));
        assertThat(sfp.get("#unmapped")).as("every account is on a line").isZero();
        assertThat(sci.get("#unmapped")).isZero();
        assertThat(scf.get("#unmapped")).isZero();
        // PFRS demo: income tax shown on its own line; the minimum corporate income tax is due in a loss year; grant income and leave are booked
        assertThat(sci.get("Income tax expense/(benefit)")).as("minimum corporate income tax of a loss year").isPositive();
        assertThat(sci.get("NET INCOME/(LOSS)")).isEqualByComparingTo(sci.get("INCOME/(LOSS) BEFORE INCOME TAX").subtract(sci.get("Income tax expense/(benefit)")));
        assertThat(sfp.get("Deferred tax assets")).as("not recognised while recovery is not probable (PAS 12 ¶24)").isNull();
        assertThat(sfp.get("Provisions")).as("accrued leave").isPositive();
        assertThat(sfp.get("Deferred credits/unearned income")).as("the unearned part of the grant").isGreaterThanOrEqualTo(new java.math.BigDecimal("900000"));
    }

    @Test
    void reportsRunBySectorRegionAndBranch() {
        // TOR 1.2: the agents of the NCR branch are under the Branch Operations Sector by placement, and under the NCR region by structure
        var dims = ctx.getBean(ph.gov.pcso.fas.organization.ReportingDimensions.class);
        java.util.function.Function<String, java.util.UUID> unit = code -> jdbc.sql("SELECT public_id FROM org.org_unit WHERE code = :c").param("c", code)
                .query(java.util.UUID.class).single();
        long branch = jdbc.sql("SELECT id FROM org.org_unit WHERE code = 'NCR-01'").query(Long.class).single();
        assertThat(dims.filter(unit.apply("SEC-BO")).unitIds()).contains(branch);
        assertThat(dims.filter(unit.apply("NCR")).unitIds()).contains(branch);
        assertThat(dims.filter(unit.apply("SEC-CS")).unitIds()).doesNotContain(branch);
        assertThat(dims.filter(unit.apply("SEC-CS")).unitIds()).as("the head office's own records").contains(
                jdbc.sql("SELECT id FROM org.org_unit WHERE code = 'HO'").query(Long.class).single());
        // the ad hoc builder's office view carries each dimension's name
        assertThat(jdbc.sql("SELECT sector_name FROM org.v_unit WHERE code = 'NCR-01'").query(String.class).single()).isEqualTo("Branch Operations Sector (demo)");
        assertThat(jdbc.sql("SELECT sector_name FROM org.v_unit WHERE code = 'HO-FIN'").query(String.class).single()).isEqualTo("Corporate Services Sector (demo)");
    }

    @Test
    void everyCoaSupplyAndPropertyReportPrintsFromTheDemoData() {
        var period = LocalDate.now().withDayOfYear(1) + ":" + LocalDate.now().plusDays(1);
        var asOf = LocalDate.now().toString();
        var semiClass = one("SELECT TOP 1 code FROM fa.asset_class WHERE kind = 'SEMI_EXPENDABLE' AND status = 'ACTIVE' ORDER BY code");
        var reports = new LinkedHashMap<String, Object[]>();
        reports.put("INSPECTION_ACCEPTANCE_REPORT", new Object[] {one("SELECT TOP 1 public_id FROM inv.iar WHERE status = 'ACCEPTED'"), Map.of()});
        reports.put("REQUISITION_ISSUE_SLIP", new Object[] {one("SELECT TOP 1 public_id FROM inv.ris WHERE status = 'ISSUED'"), Map.of()});
        reports.put("RSMI", new Object[] {period, Map.of()});
        var item = one("SELECT TOP 1 i.item_code FROM inv.item i WHERE EXISTS (SELECT 1 FROM inv.stock_movement m WHERE m.item_id = i.id) ORDER BY i.item_code");
        reports.put("STOCK_CARD", new Object[] {item, Map.of()});
        reports.put("SUPPLIES_LEDGER_CARD", new Object[] {item, Map.of()});
        reports.put("RPCI", new Object[] {one("SELECT TOP 1 public_id FROM inv.physical_count ORDER BY id"), Map.of()});
        for (var t : new String[] {"ITEM_MASTER_LIST", "REORDERING_POINT", "ASSET_MASTER_LIST", "LAPSING_SCHEDULE", "SUPPLIER_MASTER_LIST"}) {
            reports.put(t, new Object[] {asOf, Map.of()});
        }
        reports.put("IIRUP", new Object[] {asOf, Map.of("kind", "PPE")});
        reports.put("IIRUSP", new Object[] {asOf, Map.of()});
        for (var t : new String[] {"AVAILABLE_SUPPLIES", "STOCK_MOVEMENTS", "IAR_MONITORING", "RIS_MONITORING", "INVENTORY_COUNTS", "WASTE_MATERIALS_REPORT", "RLSDDP", "RLSDDSP",
            "RSPI", "REGSPI", "PAR_REGISTER", "ICS_REGISTER", "PROPERTY_TRANSACTIONS", "RTA_REGISTER", "DISPOSAL_REGISTER", "RLSDDP_REGISTER", "PROPERTY_COUNTS",
            "PO_SUMMARY", "GATE_PASS_REGISTER"}) {
            reports.put(t, new Object[] {period, Map.of()});
        }
        reports.put("SEMI_EXPENDABLE_PROPERTY_CARD", new Object[] {period, Map.of("classCode", semiClass)});
        reports.put("SEMI_EXPENDABLE_LEDGER_CARD", new Object[] {period, Map.of("classCode", semiClass)});
        reports.put("PROPERTY_ACKNOWLEDGMENT_RECEIPT", new Object[] {one("SELECT TOP 1 public_id FROM fa.accountability WHERE doc_type = 'PAR' AND status = 'ISSUED'"), Map.of()});
        reports.put("INVENTORY_CUSTODIAN_SLIP", new Object[] {one("SELECT TOP 1 public_id FROM fa.accountability WHERE doc_type = 'ICS' AND status = 'ISSUED'"), Map.of()});
        reports.put("PROPERTY_TRANSFER_REPORT", new Object[] {one("SELECT TOP 1 public_id FROM fa.property_transfer WHERE status = 'APPROVED'"), Map.of()});
        reports.put("INVENTORY_TRANSFER_REPORT", new Object[] {one("""
                SELECT TOP 1 t.public_id FROM fa.property_transfer t WHERE t.status = 'APPROVED' AND EXISTS (SELECT 1 FROM fa.property_transfer_line l
                JOIN fa.asset a ON a.id = l.asset_id JOIN fa.asset_class c ON c.id = a.class_id WHERE l.transfer_id = t.id AND c.kind = 'SEMI_EXPENDABLE')
                ORDER BY t.id"""), Map.of()});
        var asset = one("SELECT TOP 1 a.public_id FROM fa.asset a JOIN fa.asset_class c ON c.id = a.class_id WHERE c.kind = 'PPE' AND a.status = 'ISSUED' ORDER BY a.id");
        reports.put("PROPERTY_CARD", new Object[] {asset, Map.of()});
        reports.put("PPE_LEDGER_CARD", new Object[] {asset, Map.of()});
        reports.put("RPCPPE", new Object[] {one("SELECT TOP 1 public_id FROM fa.physical_count WHERE kind = 'PPE'"), Map.of()});
        reports.put("RPCSP", new Object[] {one("SELECT TOP 1 public_id FROM fa.physical_count WHERE kind = 'SEMI_EXPENDABLE'"), Map.of()});
        var today = LocalDate.now().toString();
        for (var t : new String[] {"BOOK_GENERAL_JOURNAL", "BOOK_GENERAL_LEDGER", "BOOK_SALES_JOURNAL", "BOOK_PURCHASE_JOURNAL"}) {
            reports.put(t, new Object[] {period, Map.of()});
        }
        reports.put("BOOK_INVENTORY", new Object[] {asOf, Map.of()});
        // the COA books (TOR 1.16): the cash journals and the subsidiary ledger of the agents' receivable
        for (var t : new String[] {"BOOK_CASH_RECEIPTS_JOURNAL", "BOOK_CASH_DISBURSEMENTS_JOURNAL", "BOOK_CHECK_DISBURSEMENTS_JOURNAL"}) {
            reports.put(t, new Object[] {period, Map.of()});
        }
        reports.put("BOOK_SUBSIDIARY_LEDGER", new Object[] {period, Map.of("type", "SUPPLIER")});
        reports.put("AUDIT_TRAIL", new Object[] {today + ":" + today, Map.of("module", "billing")});
        reports.put("BIR_INVOICE", new Object[] {one("SELECT TOP 1 public_id FROM bill.e_document WHERE kind = 'E_INVOICE' AND status = 'ISSUED' ORDER BY id"),
            Map.of()});
        reports.put("BILL_ADJUSTMENT_NOTE", new Object[] {one("SELECT TOP 1 public_id FROM bill.adjustment_note WHERE status = 'APPROVED' AND kind = 'CREDIT'"),
            Map.of()});
        var quarter = "-Q" + ((LocalDate.now().getMonthValue() - 1) / 3 + 1);
        reports.put("BIR_2306", new Object[] {one("SELECT TOP 1 public_id FROM sup.supplier WHERE code = 'SUP-FT01'") + ":" + LocalDate.now().getYear() + quarter,
            Map.of()});
        reports.put("BIR_2307", new Object[] {one("SELECT TOP 1 public_id FROM sup.supplier WHERE code = 'SUP-0001'") + ":" + LocalDate.now().getYear() + quarter,
            Map.of()});
        reports.put("COS_UNDERTAKING", new Object[] {one("SELECT TOP 1 public_id FROM ar.employee WHERE employment_type = 'CONTRACT_OF_SERVICE' ORDER BY id"),
            Map.of("asOf", asOf)});
        reports.put("USER_MASTER_LIST", new Object[] {asOf, Map.of()});
        reports.put("CNAS", new Object[] {one("SELECT TOP 1 public_id FROM procurement.cnas ORDER BY id"), Map.of()});
        reports.put("PROPERTY_INVENTORY_FORM", new Object[] {one("SELECT TOP 1 public_id FROM ar.employee WHERE employee_no = 'EMP-1001'"), Map.of("asOf", asOf)});
        // COA cash and check forms (GAM Vol. II, increment 55)
        var yearToDate = LocalDate.now().withDayOfYear(1) + ":" + LocalDate.now();
        reports.put("REPORT_OF_CHECKS_ISSUED", new Object[] {yearToDate, Map.of("bank", one(
                "SELECT TOP 1 b.code FROM cash.bank_account b WHERE EXISTS (SELECT 1 FROM chk.[check] c WHERE c.bank_account_id = b.id) ORDER BY b.code"))});
        reports.put("ACCOUNTABLE_FORMS", new Object[] {yearToDate, Map.of()});
        reports.put("REPORT_OF_COLLECTIONS", new Object[] {yearToDate, Map.of()});
        reports.put("PETTY_CASH_VOUCHER", new Object[] {one("SELECT TOP 1 public_id FROM cash.petty_cash_voucher ORDER BY id"), Map.of()});
        reports.put("PAID_PETTY_CASH_VOUCHERS", new Object[] {yearToDate, Map.of("fund", one(
                "SELECT TOP 1 f.code FROM cash.petty_cash_fund f WHERE EXISTS (SELECT 1 FROM cash.petty_cash_voucher v WHERE v.fund_id = f.id) ORDER BY f.id"))});
        // a cashier's receipt as an e-invoice, in the BIR format (increment 60)
        reports.put("CASH_RECEIPT_BIR", new Object[] {one("SELECT TOP 1 r.public_id FROM cash.receipt r JOIN bill.e_delivery d ON d.doc_public_id = r.public_id "
                + "WHERE r.status = 'ISSUED' ORDER BY r.id"), Map.of()});
        // the deposit slip with its bills and coins and the bank's validation, and a cashier's closing count (increment 86)
        reports.put("DEPOSIT_SLIP", new Object[] {one("SELECT TOP 1 d.public_id FROM cash.deposit d WHERE EXISTS (SELECT 1 FROM cash.deposit_denomination x "
                + "WHERE x.deposit_id = d.id) ORDER BY d.id"), Map.of()});
        reports.put("CASHIER_CASH_COUNT", new Object[] {one("SELECT TOP 1 public_id FROM cash.cashier_session WHERE status = 'CLOSED' ORDER BY id"), Map.of()});
        reports.put("LIQUIDATION_REPORT", new Object[] {one("SELECT TOP 1 public_id FROM ar.liquidation WHERE status = 'POSTED' ORDER BY id"), Map.of()});
        // the COA cash records and the printed check with its signatories (increment 85, TOR 10.1.6, 10.1.14)
        var pcf = one("SELECT TOP 1 f.code FROM cash.petty_cash_fund f WHERE EXISTS (SELECT 1 FROM cash.petty_cash_voucher v WHERE v.fund_id = f.id) ORDER BY f.id");
        reports.put("CASH_RECEIPTS_RECORD", new Object[] {yearToDate, Map.of()});
        reports.put("CASH_DISBURSEMENTS_RECORD", new Object[] {yearToDate, Map.of("book", pcf)});
        reports.put("REPORT_OF_CASH_DISBURSEMENTS", new Object[] {yearToDate, Map.of()});
        reports.put("PETTY_CASH_FUND_RECORD", new Object[] {yearToDate, Map.of("fund", pcf)});
        reports.put("CHECK_DISBURSEMENTS_RECORD", new Object[] {yearToDate, Map.of("bank", "HO-DSB-01")});
        // increment 110 (TOR 15.7, 15.12): the printed stale list and a report of checks disbursed
        reports.put("STALE_CHECKS_LIST", new Object[] {"today", Map.of("bank", "HO-DSB-01")});
        reports.put("CHECKS_DISBURSED_REPORT", new Object[] {one("SELECT TOP 1 public_id FROM chk.disbursement_report ORDER BY id"), Map.of()});
        reports.put("CHECK", new Object[] {one("SELECT TOP 1 c.public_id FROM chk.[check] c JOIN iam.fas_user u ON u.id = c.signed2_by "
                + "WHERE u.display_name = 'Rosa Principal Signatory' ORDER BY c.id"), Map.of()});

        var user = jdbc.sql("SELECT id FROM iam.fas_user WHERE display_name = :n").param("n", DemoContext.ALL_ROLES_USER).query(Long.class).single();
        var failures = new TreeMap<String, String>();
        var printed = new java.util.HashMap<String, String>();
        reports.forEach((type, a) -> {
            try {
                @SuppressWarnings("unchecked")
                var params = (Map<String, String>) a[1];
                var html = Actors.as(user, () -> DocumentPrinting.print(ctx, type, a[0].toString(), params));
                writeForReview(type, html);
                printed.put(type, html);
                if (html.contains("{{") || html.length() < 500) {
                    failures.put(type, "incomplete output");
                }
            } catch (RuntimeException e) {
                failures.put(type, e.getClass().getSimpleName() + ": " + e.getMessage());
            }
        });
        assertThat(failures).isEmpty();
        // At least the reports present when last checked; every printable type above is also checked to print without error.
        assertThat(reports).hasSizeGreaterThanOrEqualTo(75);
        assertThat(printed.get("DEPOSIT_SLIP")).contains("DEPOSIT SLIP").contains("VAL-DEMO-8601").contains("Demo Kiosk Lessee C").contains("12,350.50");
        assertThat(printed.get("CASHIER_CASH_COUNT")).contains("CASH COUNT").contains("Shortage").contains("Leo Cashier").contains("Charged to the cashier as a receivable");
        assertThat(printed.get("CASH_RECEIPT_BIR")).contains("INVOICE").contains("PTI-DEMO-0000").contains("data:image/png;base64,").contains("/e-invoice/");
        assertThat(printed.get("BIR_INVOICE")).contains("Permit to Issue Electronic Invoices").contains("data:image/png;base64,");
        // the three reports of PCSO's set added in increment 59
        assertThat(printed.get("GATE_PASS_REGISTER")).contains("GATE PASSES ISSUED").contains("GP-").contains("Overdue");
        assertThat(printed.get("COS_UNDERTAKING")).contains("LETTER OF UNDERTAKING").contains("Nina Castillo").contains("Office chair, mesh back (demo)");
        assertThat(printed.get("CNAS")).contains("CERTIFICATE OF NON-AVAILABILITY OF STOCK").contains("CNAS-").contains("APR-");
        assertThat(printed.get("USER_MASTER_LIST")).contains("USER MASTER LIST").contains("Pat Property Officer").contains("Property Officer").doesNotContain("{{");
        // BIR: every book shows the taxpayer, TIN and software; invoices carry the Acknowledgment Certificate; 2306 has the final tax
        for (var t : new String[] {"BOOK_GENERAL_JOURNAL", "BOOK_SALES_JOURNAL", "BOOK_PURCHASE_JOURNAL", "BOOK_INVENTORY", "AUDIT_TRAIL"}) {
            assertThat(printed.get(t)).as(t).contains("Philippine Charity Sweepstakes Office").contains("VAT REG TIN 000-000-000-00000 (demo)")
                    .contains("PCSO Financial Accounting System (FAS)");
        }
        assertThat(printed.get("BIR_INVOICE")).contains("AC-DEMO-0000-000000").contains("VALID FOR FIVE (5) YEARS");
        assertThat(printed.get("BILL_ADJUSTMENT_NOTE")).contains("CREDIT NOTE").contains("NOT VALID FOR CLAIM OF INPUT TAX");
        assertThat(printed.get("BIR_2306")).contains("Demo Realty Lessor Inc.").contains("4,000.00").contains("WF-DEMO");
        assertThat(printed.get("BIR_2307")).doesNotContain("WF-DEMO").contains("data:image/png;base64,");
        assertThat(printed.get("BOOK_SALES_JOURNAL")).contains("Credit note on bill");
        // the cash journals hold the demo's receipts and deposits, cash and bank payments, and checks, with the recapitulation
        for (var t : new String[][] {{"BOOK_CASH_RECEIPTS_JOURNAL", "CASH  RECEIPTS  JOURNAL"}, {"BOOK_CASH_DISBURSEMENTS_JOURNAL", "CASH  DISBURSEMENTS  JOURNAL"},
            {"BOOK_CHECK_DISBURSEMENTS_JOURNAL", "CHECK DISBURSEMENTS JOURNAL"}}) {
            assertThat(printed.get(t[0])).as(t[0]).contains(t[1]).contains("JEV-").contains("Recapitulation").contains("Philippine Charity Sweepstakes Office")
                    .doesNotContain("{{");
        }
        assertThat(printed.get("BOOK_CHECK_DISBURSEMENTS_JOURNAL")).contains("DV-");
        assertThat(printed.get("BOOK_SUBSIDIARY_LEDGER")).contains("SUBSIDIARY LEDGER").contains("Balance brought forward").contains("SUP-").doesNotContain("{{");
        assertThat(printed.get("REPORT_OF_CHECKS_ISSUED")).contains("REPORT OF CHECKS ISSUED").contains("DV-");
        assertThat(printed.get("REPORT_OF_COLLECTIONS")).contains("REPORT OF COLLECTIONS AND DEPOSITS").contains("AR-");
        assertThat(printed.get("CHECK_DISBURSEMENTS_RECORD")).contains("Balance brought forward").contains("DV-").contains("HO-DSB-01");
        assertThat(printed.get("STALE_CHECKS_LIST")).contains("LIST OF STALE CHECKS").contains("Placeholder layout").contains("Form FAS-CHK-S01");
        assertThat(printed.get("CHECKS_DISBURSED_REPORT")).contains("REPORT OF CHECKS DISBURSED").contains("RCDISB-").contains("Ben Accountant");
        assertThat(printed.get("CHECK")).contains("Quin Countersignatory").contains("Rosa Principal Signatory");
        assertThat(printed.get("LIQUIDATION_REPORT")).contains("TOTAL AMOUNT SPENT").contains("CA-");
        var csv = Actors.as(user, () -> ph.gov.pcso.fas.documents.internal.DocumentExports.csv(ctx, "BOOK_GENERAL_JOURNAL", period, Map.of()));
        assertThat(csv).contains("TIN,VAT REG TIN 000-000-000-00000 (demo)").contains("date,reference,explanation,accountTitle,accountCode,debit,credit");
        // whoever approved the paper is written on it, from its approval history
        for (var t : new String[][] {{"REQUISITION_ISSUE_SLIP", "INV_RIS"}, {"INSPECTION_ACCEPTANCE_REPORT", "INV_IAR"}, {"PROPERTY_TRANSFER_REPORT", "FA_TRANSFER"}}) {
            var approver = jdbc.sql("""
                    SELECT TOP 1 u.display_name FROM wf.workflow_instance i JOIN wf.approval_task t ON t.instance_id = i.id JOIN iam.fas_user u ON u.id = t.acted_by
                    WHERE i.document_type = :type AND i.document_ref = :ref AND t.status = 'APPROVED' ORDER BY t.step_no DESC""")
                    .param("type", t[1]).param("ref", reports.get(t[0])[0].toString().toLowerCase(java.util.Locale.ROOT)).query(String.class).single();
            assertThat(printed.get(t[0])).as(t[0] + " names its approver").contains(approver);
        }
        assertThat(printed.get("PAR_REGISTER")).as("a register is prepared by whoever prints it").contains(DemoContext.ALL_ROLES_USER);
        // Excel: each report with a layout comes out as PCSO's own workbook, filled, with no placeholder left
        var layouts = java.nio.file.Path.of("..", "docs", "samples", "coa-excel");
        var excelFailures = new TreeMap<String, String>();
        var excel = new java.util.HashMap<String, java.util.List<String>>();
        reports.forEach((type, a) -> {
            if (!java.nio.file.Files.exists(layouts.resolve(type + ".xlsx"))) {
                return;
            }
            try {
                @SuppressWarnings("unchecked")
                var params = (Map<String, String>) a[1];
                var bytes = Actors.as(user, () -> ph.gov.pcso.fas.documents.internal.DocumentExports.excel(ctx, type, a[0].toString(), params));
                writeForReview(type, bytes);
                var texts = ph.gov.pcso.fas.documents.internal.DocumentExports.texts(bytes);
                excel.put(type, texts);
                if (texts.stream().anyMatch(t -> t.contains("{{"))) {
                    excelFailures.put(type, "placeholder left");
                }
            } catch (RuntimeException e) {
                excelFailures.put(type, e.getClass().getSimpleName() + ": " + e.getMessage());
            }
        });
        assertThat(excelFailures).isEmpty();
        assertThat(excel).hasSize(61);
        assertThat(excel.get("REPORT_OF_CHECKS_ISSUED")).contains("REPORT OF CHECKS ISSUED ").anyMatch(t -> t.startsWith("Bank Name/Account No. : ") && t.length() > 26);
        assertThat(excel.get("RPCPPE")).contains("REPORT ON THE PHYSICAL COUNT OF PROPERTY, PLANT AND EQUIPMENT").anyMatch(t -> t.trim().equals("Appendix 73"))
                .anyMatch(t -> t.startsWith("For which ") && t.contains("is accountable, having assumed such accountability on"));
        assertThat(excel.get("RPCSP")).contains("Annex A.8", "Witnessed by:");
        assertThat(excel.get("RLSDDP")).contains("Notary Public").anyMatch(t -> t.startsWith("Government Issued ID"));
        assertThat(excel.get("INVENTORY_CUSTODIAN_SLIP")).contains("Annex A.3", "Position/Office");
        assertThat(excel.get("SEMI_EXPENDABLE_LEDGER_CARD")).contains("Annex A.2", "Adjusted \nCost");
        assertThat(excel.get("PAR_REGISTER")).contains(DemoContext.ALL_ROLES_USER).anyMatch(t -> t.startsWith("Entity Name: Philippine Charity Sweepstakes Office"));
        assertThat(excel.get("PROPERTY_TRANSFER_REPORT")).anyMatch(t -> t.startsWith("PTR No. :") && !t.endsWith(":  "));
    }

    /** Keeps each Excel report under target/coa-excel for a look in a spreadsheet. */
    private static void writeForReview(String type, byte[] xlsx) {
        try {
            var dir = java.nio.file.Path.of("target", "coa-excel");
            java.nio.file.Files.createDirectories(dir);
            java.nio.file.Files.write(dir.resolve(type + ".xlsx"), xlsx);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** Keeps each printed report under target/coa-prints for a look in a browser. */
    private static void writeForReview(String type, String html) {
        try {
            var dir = java.nio.file.Path.of("target", "coa-prints");
            java.nio.file.Files.createDirectories(dir);
            java.nio.file.Files.writeString(dir.resolve(type + ".html"), "<!doctype html><html><head><meta charset=\"utf-8\"><title>" + type
                    + "</title></head><body style=\"margin:12px;background:#fff\">" + html + "</body></html>");
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private String one(String sql) {
        return jdbc.sql(sql).query(String.class).optional().orElseThrow(() -> new AssertionError("No demo record for " + sql));
    }
}
