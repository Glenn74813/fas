package localportal;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.accounting.internal.PostingIntegritySupport;
import ph.gov.pcso.fas.bankreconciliation.internal.ReconDemoSupport;

/**
 * Increment 66, posting integrity and the approval trail (TOR 1.5, 1.7, 1.8):
 * <ul>
 * <li>the posting rules of the bank reconciliation's adjusting journal (bank charges, interest income);</li>
 * <li>the last reconciled month's service charge and interest on HO-SAV-01, not yet in the books, booked by an
 * adjusting journal prepared from the reconciliation and approved by the chief accountant;</li>
 * <li>two postings the ledger refused, kept in the posting exceptions log: a receipt charged to an account not in the
 * chart (resolved with a note) and a module event without a posting rule (still open).</li>
 * </ul>
 * Journals posted from the modules by the other areas carry their source document's preparer and approver.
 */
final class IntegrityDemo implements DemoArea {

    private static final String CARLA = "Carla Chief Accountant";
    static final String REFUSED_RECEIPT = "OR-DEMO-REFUSED-01";

    @Override
    public void load(DemoContext d) {
        long chief = d.user(CARLA);
        long controller = d.user("Dante Controller");
        var acct = new AccountingFixtures(d.ctx());
        acct.rule(chief, controller, "BANK_RECON", "BANK_CHARGES", null, null, "50301040");
        acct.rule(chief, controller, "BANK_RECON", "INTEREST_INCOME", null, null, "40202210");

        // the bank's items of the last reconciled month (see TreasuryPayablesDemo), booked by an adjusting journal
        var items = d.jdbc().sql("""
                SELECT l.bank_ref FROM brec.statement_line l JOIN cash.bank_account b ON b.id = l.bank_account_id
                WHERE b.code = 'HO-SAV-01' AND l.status = 'UNMATCHED' AND (l.bank_ref LIKE 'SAV-SC-%' OR l.bank_ref LIKE 'SAV-INT-%')""")
                .query(String.class).list();
        if (!items.isEmpty()) {
            var kinds = new LinkedHashMap<String, String>();
            items.forEach(ref -> kinds.put(ref, ref.startsWith("SAV-SC-") ? "BANK_CHARGE" : "INTEREST"));
            var bank = d.jdbc().sql("SELECT public_id FROM cash.bank_account WHERE code = 'HO-SAV-01'").query(java.util.UUID.class).single();
            new ReconDemoSupport(d.ctx()).adjusting(d.user(DemoContext.ALL_ROLES_USER), chief, bank, kinds);
        }

        // a receipt whose posting the ledger refused: the nature of collection was charged to an account not in the chart
        var text = "Miscellaneous income, receipt " + REFUSED_RECEIPT + " (demo)";
        var amount = new BigDecimal("1250.00");
        refused(d, () -> d.bean(PostingApi.class).post(new PostingApi.PostingRequest("cashmanagement", "CASH_RECEIPT", REFUSED_RECEIPT, "ISSUED",
                "demo:" + REFUSED_RECEIPT, d.today(), d.today(), false, text, List.of(
                        new PostingApi.Line("10101010", "OPERATING", d.ho(), amount, null, text, null, null),
                        new PostingApi.Line("40299999", "OPERATING", d.ho(), null, amount, text, null, null)))));
        var log = new PostingIntegritySupport(d.ctx());
        log.open(chief, REFUSED_RECEIPT).forEach(id -> log.resolve(chief, id,
                "Nature of collection corrected to Miscellaneous Income; the receipt posted again (demo)"));
        // a module event with no posting rule for its account role (still open)
        refused(d, () -> d.bean(AccountDetermination.class).account("DEMO_UNMAPPED", "DEMO_ROLE", "OPERATING", null, d.today()));
    }

    private static void refused(DemoContext d, Runnable work) {
        try {
            d.as("Ben Accountant", () -> {
                d.tx().executeWithoutResult(s -> work.run());
            });
        } catch (RuntimeException expected) {
            // the ledger refused it, as intended; the exception is kept in the log
        }
    }

    @Override
    public Map<String, Integer> expected() {
        var reconciled = java.time.LocalDate.now().getMonthValue() > 1 ? 1 : 0;
        return Map.of("acct.posting_exception", 2, "acct.posting_exception WHERE resolved = 1", 1,
                "brec.statement_line WHERE adjusting_journal_id IS NOT NULL", 2 * reconciled,
                "acct.journal WHERE source_approved_by IS NOT NULL", 10, "acct.posting_rule WHERE event_type = 'BANK_RECON' AND status = 'APPROVED'", 2);
    }
}
