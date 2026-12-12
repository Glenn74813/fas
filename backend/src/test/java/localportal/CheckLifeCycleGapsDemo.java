package localportal;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import ph.gov.pcso.fas.accountspayable.internal.ApDemoSupport;
import ph.gov.pcso.fas.accountspayable.internal.ApTestSupport;
import ph.gov.pcso.fas.checkmanagement.internal.CheckLifeCycleDemoSupport;
import ph.gov.pcso.fas.checkmanagement.internal.CheckLifeCycleGapsDemoSupport;
import ph.gov.pcso.fas.checkmanagement.internal.CheckTestSupport;

/**
 * Demo records for increment 110 (TOR 15.5, 15.10): a released check returned uncashed and voided with the treasurer's
 * approval (its reversing JEV posted, the voucher awaiting payment again, its paid tag lifted); another returned and
 * waiting for the treasurer; a voucher paid by ADA tagged by hand and approved; a bank statement of the disbursing account
 * with an auto-debit confirmed against its voucher and approved, and a second debit still to be matched to the voucher
 * FAS suggests. The printed stale list and report of checks disbursed use the sample templates loaded with the others.
 * Drawn on HO-DSB-01; no amount repeats another area's.
 *
 * <p>Increment 131: the default way of handling a released check returned uncashed and the link window approved as
 * placeholder settings; the hand-tagged ADA linked automatically to its debit when the statement arrived; two auto-debits
 * of the same amount tagged by hand and one bank debit that fits both, left for a person to confirm; and a US dollar
 * voucher paid by a peso ADA at the bank's rate, with the realized exchange loss posted.
 */
final class CheckLifeCycleGapsDemo implements DemoArea {

    private static final String OLGA = "Olga AP Clerk";
    private static final String CARLA = "Carla Chief Accountant";
    private static final String PIA = "Pia Check Preparer";
    private static final String QUIN = "Quin Countersignatory";
    private static final String ROSA = "Rosa Principal Signatory";
    private static final String SAM = "Sam Disbursing Officer";
    private static final String NOEL = "Noel Treasurer";
    private static final String TESS = "Tess Bank Reconciler";

    @Override
    public void load(DemoContext d) {
        var ap = new ApTestSupport(d.ctx());
        var decide = new ApDemoSupport(d.ctx());
        var checks = new CheckTestSupport(d.ctx());
        var life = new CheckLifeCycleDemoSupport(d.ctx());
        var gaps = new CheckLifeCycleGapsDemoSupport(d.ctx());
        // increment 131: placeholder settings, approved by two people, replaceable the same way
        var cfg = new ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport(d.ctx());
        cfg.approved(d.user("Ivan Config Maker"), d.user("Joy Config Approver"), "checks.returned-uncashed-handling", "VOID_AFTER_RELEASE",
                ph.gov.pcso.fas.accounting.internal.AccountingFixtures.EPOCH);
        cfg.approved(d.user("Ivan Config Maker"), d.user("Joy Config Approver"), "checks.outside-payment-link-days", "5",
                ph.gov.pcso.fas.accounting.internal.AccountingFixtures.EPOCH);
        var bank = d.jdbc().sql("SELECT public_id FROM cash.bank_account WHERE code = 'HO-DSB-01'").query(UUID.class).single();
        var today = d.today();
        record V(String supplier, String particulars, String invoice, String account, String amount) {
        }
        // a voucher approved and its id
        java.util.function.Function<V, UUID> voucher = v -> {
            var supplier = d.jdbc().sql("SELECT public_id FROM sup.supplier WHERE code = :c").param("c", v.supplier()).query(UUID.class).single();
            var dv = ap.draft(d.user(OLGA), "OPERATING", d.ho(), supplier, today, v.particulars(), v.invoice(), v.account(), v.amount());
            ap.submit(d.user(OLGA), dv, null);
            decide.approveVoucher(d.user(CARLA), dv);
            return dv;
        };
        // 1. released checks returned uncashed: one voided (approved), one waiting for the treasurer
        for (var v : List.of(new V("SUP-0010", "Toner cartridges, treasury (demo, inc 110)", "KS-1101", "50213050", "2577.60"),
                new V("SUP-0005", "Records boxes, archive (demo, inc 110)", "JS-2026-110", "50213050", "1971.20"))) {
            var dv = voucher.apply(v);
            var check = checks.prepare(d.user(PIA), dv, bank, today);
            checks.sign(d.user(QUIN), check, 1);
            checks.sign(d.user(ROSA), check, 2);
            life.release(d.user(SAM), check, "Supplier's messenger (demo)", "Company ID", "EMP-0110 (demo)", null, today);
            var approved = v.invoice().startsWith("KS");
            gaps.voidAfterRelease(d.user(SAM), approved ? d.user(NOEL) : null, check, today, approved
                    ? "Payee returned the check uncashed: the payee's name is misspelled (demo)"
                    : "Returned uncashed: the supplier asks to be paid by ADA instead (demo)");
        }
        // 2. payments made outside FAS: an ADA tagged by hand, an auto-debit from the bank statement, and a debit still to match
        var ada = voucher.apply(new V("SUP-0007", "Courier contract, December (demo, inc 110)", "IC-1210", "50205010", "6406.40"));
        gaps.paidByHand(d.user(SAM), d.user(NOEL), ada, bank, "ADA", "LDDAP-ADA-0110 (demo)", today, "LDDAP-ADA released by the bank (demo)");
        var autoDebit = voucher.apply(new V("SUP-0010", "Leased printer, monthly charge (demo, inc 110)", "KS-1102", "50213050", "3427.20"));
        var toMatch = voucher.apply(new V("SUP-0005", "Water delivery, cash division (demo, inc 110)", "JS-2026-111", "50213050", "1220.80"));
        var net = (java.util.function.Function<UUID, String>) id -> d.jdbc().sql("SELECT net_amount FROM ap.disbursement_voucher WHERE public_id = :id")
                .param("id", id).query(java.math.BigDecimal.class).single().setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
        var name = (java.util.function.Function<UUID, String>) id -> d.jdbc().sql("SELECT payee_name FROM ap.disbursement_voucher WHERE public_id = :id")
                .param("id", id).query(String.class).single().toUpperCase(java.util.Locale.ROOT).replace(",", "");
        // increment 131: two auto-debits of the same amount tagged by hand, approved before the statement arrives
        var twinA = voucher.apply(new V("SUP-0007", "Pest control, head office (demo, inc 131)", "IC-1311", "50213050", "1388.80"));
        var twinB = voucher.apply(new V("SUP-0005", "Pest control, branch office (demo, inc 131)", "JS-2026-131", "50213050", "1388.80"));
        gaps.paidByHand(d.user(SAM), d.user(NOEL), twinA, bank, "AUTO_DEBIT", "AD-PEST-HO (demo)", today, "Auto-debit arrangement (demo)");
        gaps.paidByHand(d.user(SAM), d.user(NOEL), twinB, bank, "AUTO_DEBIT", "AD-PEST-BR (demo)", today, "Auto-debit arrangement (demo)");
        gaps.statement(d.user(TESS), d.user(NOEL), "HO-DSB-01", today, List.of(
                new String[] {"DEMO-AD-0110", "AUTO DEBIT " + name.apply(autoDebit), "AD-0110", net.apply(autoDebit)},
                new String[] {"DEMO-AD-0111", "AUTO DEBIT " + name.apply(toMatch), "AD-0111", net.apply(toMatch)},
                // the hand-tagged ADA: linked automatically by amount, date and reference
                new String[] {"DEMO-ADA-0110", "LDDAP-ADA DEBIT", "LDDAP-ADA-0110", net.apply(ada)},
                // fits both auto-debits by amount and date, with no reference: a person confirms which
                new String[] {"DEMO-BD-0131", "BANK DEBIT PEST CONTROL", "BD-77310", net.apply(twinA)}));
        gaps.paidFromStatement(d.user(SAM), d.user(NOEL), autoDebit, "HO-DSB-01", "DEMO-AD-0110", "AUTO_DEBIT");
        // increment 131: a US dollar voucher paid by a peso ADA at the bank's rate; the exchange loss is realized
        var kalinga = d.jdbc().sql("SELECT public_id FROM sup.supplier WHERE code = 'SUP-0010'").query(UUID.class).single();
        var usdVoucher = new ph.gov.pcso.fas.accountspayable.internal.ForeignVoucherSupport(d.ctx()).draft(d.user(OLGA), "OPERATING", d.ho(), kalinga,
                today, "Online training seats, billed in US dollars (demo, inc 131)", "KS-USD-0131", "50205030", "USD", "180.00", null, null);
        decide.submitVoucher(d.user(OLGA), usdVoucher);
        decide.approveVoucher(d.user(CARLA), usdVoucher);
        gaps.paidByHandAtRate(d.user(SAM), d.user(NOEL), usdVoucher, bank, "ADA", "LDDAP-ADA-0131 (demo)", today, "57.10",
                "Bank's conversion rate on the debit advice (demo)");
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("chk.released_check_void", 2, "chk.outside_payment", 5, "chk.outside_payment WHERE line_linked_how = 'AUTO'", 1,
                "chk.outside_payment WHERE currency_code IS NOT NULL AND realized_fx IS NOT NULL", 1,
                "cfg.config_version WHERE config_key = 'checks.returned-uncashed-handling' AND status = 'APPROVED'", 1);
    }
}
