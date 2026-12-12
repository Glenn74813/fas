package localportal;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import ph.gov.pcso.fas.accountspayable.internal.ApDemoSupport;
import ph.gov.pcso.fas.accountspayable.internal.ApTestSupport;
import ph.gov.pcso.fas.checkmanagement.internal.CheckDemoSupport;
import ph.gov.pcso.fas.checkmanagement.internal.CheckLifeCycleDemoSupport;
import ph.gov.pcso.fas.checkmanagement.internal.CheckTestSupport;

/**
 * Demo records for the check's life cycle (increment 92, TOR 15.5, 15.7, 15.8, 15.10, 15.12): two checks dated more than
 * six months back, released and never presented, one tagged stale and approved (its JEV posted) and one tagged and
 * waiting for the treasurer (its JEV held); a check voided after issue (reversing JEV posted); a signed check on hand in
 * the vault; a released check with the receiver's ID and the payee's receipt, reported as disbursed and received by
 * accounting; and a spoiled blank form voided. Drawn on HO-DSB-01; no amount repeats another area's.
 */
final class CheckLifeCycleDemo implements DemoArea {

    private static final String OLGA = "Olga AP Clerk";
    private static final String CARLA = "Carla Chief Accountant";
    private static final String BEN = "Ben Accountant";
    private static final String PIA = "Pia Check Preparer";
    private static final String QUIN = "Quin Countersignatory";
    private static final String ROSA = "Rosa Principal Signatory";
    private static final String SAM = "Sam Disbursing Officer";
    private static final String NOEL = "Noel Treasurer";

    @Override
    public void load(DemoContext d) {
        var ap = new ApTestSupport(d.ctx());
        var decide = new ApDemoSupport(d.ctx());
        var checks = new CheckTestSupport(d.ctx());
        var cancel = new CheckDemoSupport(d.ctx());
        var life = new CheckLifeCycleDemoSupport(d.ctx());
        var bank = d.jdbc().sql("SELECT public_id FROM cash.bank_account WHERE code = 'HO-DSB-01'").query(UUID.class).single();
        var today = d.today();
        var old = today.minusDays(200);
        var staleDemo = old.getYear() == today.getYear(); // early in the year a check cannot be dated six months back in the open year
        record V(String supplier, String particulars, String invoice, String account, String amount, String what) {
        }
        for (var v : List.of(
                new V("SUP-0005", "Janitorial supplies, records section (demo, inc 92)", "JS-2026-092", "50213050", "4192.92", "STALE_APPROVED"),
                new V("SUP-0007", "Courier of notices to agents (demo, inc 92)", "IC-0592", "50205010", "2392.40", "STALE_PENDING"),
                new V("SUP-0010", "Printer ribbons, cash division (demo, inc 92)", "KS-0592", "50213050", "1792.80", "VOID"),
                new V("SUP-0005", "Pest control, vault room (demo, inc 92)", "JS-2026-192", "50212020", "3592.20", "ON_HAND"),
                new V("SUP-0007", "Messengerial services, November (demo, inc 92)", "IC-1192", "50205010", "2992.60", "REPORTED"))) {
            var stale = v.what().startsWith("STALE");
            if (stale && !staleDemo) {
                continue;
            }
            var date = stale ? old : today;
            var supplier = d.jdbc().sql("SELECT public_id FROM sup.supplier WHERE code = :c").param("c", v.supplier()).query(UUID.class).single();
            var dv = ap.draft(d.user(OLGA), "OPERATING", d.ho(), supplier, date, v.particulars(), v.invoice(), v.account(), v.amount());
            ap.submit(d.user(OLGA), dv, null);
            decide.approveVoucher(d.user(CARLA), dv);
            var check = checks.prepare(d.user(PIA), dv, bank, date);
            if ("VOID".equals(v.what())) {
                cancel.cancel(d.user(PIA), d.user(NOEL), check, "Amount in words typed wrongly; check voided (demo)", "SPOILED");
                continue;
            }
            checks.sign(d.user(QUIN), check, 1);
            checks.sign(d.user(ROSA), check, 2);
            if ("ON_HAND".equals(v.what())) {
                life.onHand(d.user(SAM), List.of(check), "Sam Disbursing Officer", "Cash division vault (demo)");
                continue;
            }
            life.release(d.user(SAM), check, stale ? "Supplier's messenger (demo)" : "Supplier's authorized representative (demo)", "UMID",
                    "0000-1234567-9 (demo)", "REPORTED".equals(v.what()) ? "OR-DEMO-0092" : null, today);
            if (stale) {
                life.stale(d.user(PIA), "STALE_APPROVED".equals(v.what()) ? d.user(NOEL) : null, check,
                        "Not presented to the bank within six months of its date (demo)");
            }
        }
        life.report(d.user(SAM), d.user(BEN), bank, today, today);
        life.voidForm(d.user(PIA), d.user(NOEL), bank, "Blank form smudged by the printer before use (demo)");
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("chk.check_jev", 1, "chk.check_jev_line", 2, "chk.check_on_hand", 1, "chk.check_release_detail", 1, "chk.disbursement_report", 1,
                "chk.disbursement_report_check", 1, "chk.check_form_void", 1, "chk.paid_tag", 1);
    }
}
