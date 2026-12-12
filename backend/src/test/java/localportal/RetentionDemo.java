package localportal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import ph.gov.pcso.fas.operations.internal.RetentionTestSupport;

/**
 * Increment 69, records retention (TOR 1.13; RA 9470; NAP General Records Disposition Schedule, General Circular No. 5,
 * s. 2023). The schedule's demo rules cite the GRDS as the bid reads it: disbursement vouchers and collection records
 * ten years after post-audit and final settlement, the books of accounts and the general ledger permanently, property
 * records ten years after the property is disposed of; the disbursement voucher rule has an earlier version, so the
 * schedule shows its history, and a petty cash rule waits for approval. GRDS item references are written as "(demo)":
 * PCSO's records officer confirms them against the GRDS.
 *
 * <p>Orders of payment of 2013 and 2014 converted from the legacy collection system (demo), post-audited by COA (its
 * Annual Audit Reports for those years recorded), are past their two active years and archived in one batch with their
 * checksums. Two are disposed of under a NAP authority (approved by the records disposal approver, the COA auditor
 * told), two more wait in a disposal request, one is under a legal hold and one was restored for a case.
 */
final class RetentionDemo implements DemoArea {

    static final String GRDS = "NAP General Records Disposition Schedule, General Circular No. 5, s. 2023";

    @Override
    public void load(DemoContext d) {
        long rhea = d.user("Rhea Records Officer");
        long rex = d.user("Rex Records Approver");
        var r = new RetentionTestSupport(d.ctx());
        var from2010 = LocalDate.of(2010, 1, 1);
        var from2024 = LocalDate.of(2024, 1, 1);
        var settled = "ten years after post-audit and final settlement";

        // the disbursement voucher rule: an earlier version, then the one after the 2023 GRDS
        r.approvedRule(rhea, rex, "VOUCHERS", "Disbursement vouchers with supporting documents", "GRDS, Accounting records: disbursement vouchers (demo)", 10,
                false, 5, true, "RA 9470; NAP GRDS (earlier edition); PD 1445 Sec. 4 (demo)", settled, from2010);
        r.approvedRule(rhea, rex, "VOUCHERS", "Disbursement vouchers with supporting documents", "GRDS 2023, Accounting records: disbursement vouchers (demo)",
                10, false, 2, true, "RA 9470; " + GRDS + " (demo)", settled, from2024);
        r.approvedRule(rhea, rex, "GENERAL_LEDGER", "Books of accounts and general ledger", "GRDS 2023, Accounting records: books of accounts (demo)", null,
                true, 10, false, "RA 9470; " + GRDS + "; COA GAM for GOCCs (demo)", "kept permanently", from2024);
        r.approvedRule(rhea, rex, "STATEMENTS", "Financial statements", "GRDS 2023, Accounting records: financial statements (demo)", null, true, 10, false,
                "RA 9470; " + GRDS + " (demo)", "kept permanently", from2024);
        for (var f : List.of(new String[] {"JOURNALS", "Journal entry vouchers", "journal entry vouchers"},
                new String[] {"RECEIPTS", "Official receipts", "official receipts and collection records"},
                new String[] {"ORDERS_OF_PAYMENT", "Orders of payment", "orders of payment and collection records"},
                new String[] {"DEPOSITS", "Deposit slips", "deposit slips"}, new String[] {"CHECKS", "Checks and check registers", "checks"},
                new String[] {"PAYMENT_REQUESTS", "Requests for payment", "requests for payment"})) {
            r.approvedRule(rhea, rex, f[0], f[1], "GRDS 2023, Accounting records: " + f[2] + " (demo)", 10, false, 2, true, "RA 9470; " + GRDS + " (demo)",
                    settled, from2024);
        }
        r.approvedRule(rhea, rex, "ASSETS", "Property cards and records of property", "GRDS 2023, Property records (demo)", 10, false, 2, true,
                "RA 9470; " + GRDS + "; COA Circular 2022-004 (demo)", "ten years after the property is disposed of and the disposal post-audited", from2024);
        r.approvedRule(rhea, rex, "AUDIT", "System audit trail", "Agency retention for electronic records (demo)", 10, false, 10, false,
                "TOR 1.13; MP 19-06 (demo)", "ten years after the entry", from2024);
        r.proposedRule(rhea, "PETTY_CASH", "Petty cash vouchers", "GRDS 2023, Accounting records: petty cash vouchers (demo)", 10, false, 2, true,
                "RA 9470; " + GRDS + " (demo)", settled, d.today().plusDays(1));

        // COA's Annual Audit Reports for 2013 and 2014: those years are post-audited
        r.postAudited(rhea, 2013, "COA Annual Audit Report on PCSO for CY 2013 (demo)", LocalDate.of(2014, 6, 30));
        r.postAudited(rhea, 2014, "COA Annual Audit Report on PCSO for CY 2014 (demo)", LocalDate.of(2015, 6, 30));

        // orders of payment of 2013-2014 converted from the legacy collection system, paid
        long kim = d.user("Kim Collecting Officer");
        long ho = d.jdbc().sql("SELECT id FROM org.org_unit WHERE public_id = :u").param("u", d.ho()).query(Long.class).single();
        var numbers = new ArrayList<String>();
        for (int i = 1; i <= 8; i++) {
            var no = "OP-LEGACY-" + (i <= 4 ? 2013 : 2014) + "-" + String.format("%04d", i);
            var date = LocalDate.of(i <= 4 ? 2013 : 2014, 2 + i, 10);
            var amount = new BigDecimal(15000 + i * 2500).setScale(2);
            insertOrder(d, no, date, "RENTAL", amount, ho, kim);
            numbers.add(no);
        }
        var archived = r.archive(rhea, "ORDERS_OF_PAYMENT");
        java.util.function.Function<String, UUID> id = no -> {
            var x = archived.get(no);
            if (x == null) {
                throw new IllegalStateException("Not archived: " + no);
            }
            return x;
        };

        // one restored for a case, one held, two disposed of, two in a request waiting for approval
        r.restore(rhea, id.apply(numbers.get(7)), "Requested by the Legal Department for a pending collection case (demo)");
        r.hold(rhea, "ORDERS_OF_PAYMENT", numbers.get(2), "Subject of a COA audit observation memorandum (demo)", "AOM no. 2026-015 (demo)");
        var approved = r.requestDisposal(rhea, "ORDERS_OF_PAYMENT", List.of(id.apply(numbers.get(0)), id.apply(numbers.get(1))),
                "NAP Authority to Dispose of Records no. 2026-0142 (demo)", d.today().minusDays(20), "SHREDDING",
                "Past the ten-year retention period, post-audited and finally settled (demo)");
        r.approveDisposal(rex, approved, "Disposal witnessed by the NAP and COA representatives (demo)");
        r.requestDisposal(rhea, "ORDERS_OF_PAYMENT", List.of(id.apply(numbers.get(3)), id.apply(numbers.get(4))),
                "NAP Authority to Dispose of Records no. 2026-0187 (demo)", d.today().minusDays(3), "PULPING",
                "Past the ten-year retention period, post-audited and finally settled (demo)");
    }

    private static void insertOrder(DemoContext d, String no, LocalDate date, String nature, BigDecimal amount, long unit, long issuer) {
        var id = UUID.randomUUID();
        d.jdbc().sql("""
                INSERT INTO cash.order_of_payment (public_id, op_no, fund_code, org_unit_id, payor_name, payor_address, op_date, reference, total_amount, status,
                    issued_by, issued_at, row_version)
                VALUES (:id, :no, 'OPERATING', :u, N'Legacy payor (demo)', N'Mandaluyong City', :d, N'Legacy collection system (demo)', :amt, 'PAID', :by,
                    DATEADD(HOUR, 1, CAST(:d AS DATETIME2(3))), 0)""").param("id", id).param("no", no).param("u", unit).param("d", date).param("amt", amount)
                .param("by", issuer).update();
        d.jdbc().sql("""
                INSERT INTO cash.order_of_payment_line (op_id, line_no, nature, description, amount)
                SELECT id, 1, :n, N'Canteen space rental, converted from the legacy system (demo)', :amt FROM cash.order_of_payment WHERE public_id = :id""").param("n", nature)
                .param("amt", amount).param("id", id).update();
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("ops.retention_series", 13, "ops.post_audited_year", 2, "ops.archive_batch", 1, "ops.archive_record", 8, "ops.disposal_request", 2,
                "ops.disposal_item", 4, "ops.legal_hold", 1);
    }
}
