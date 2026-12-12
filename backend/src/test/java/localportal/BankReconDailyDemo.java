package localportal;

import java.util.List;
import java.util.Map;
import ph.gov.pcso.fas.bankreconciliation.internal.BankReconPlaceholdersAccess;
import ph.gov.pcso.fas.bankreconciliation.internal.DailyReconTestSupport;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;

/**
 * Demo records for increment 120 (TOR 18.1–18.4), all marked (demo) until PCSO and its banks give their own: statement
 * schedules for six accounts (daily, weekly, monthly; cash and investment files), approved by the treasurer, and one
 * waiting; PCSO's download format (the placeholder) approved; an investment statement of HO-OPR-01 with a placement that
 * agrees, one whose rate differs, one on file the bank left out and one the bank lists that FAS does not have; a
 * statement of NCR-OPR-01 that reconciles to the centavo; daily reconciliations of the last three days over every
 * account, the oldest reviewed by the treasurer.
 */
final class BankReconDailyDemo implements DemoArea {

    private static final String TESS = "Tess Bank Reconciler";
    private static final String NOEL = "Noel Treasurer";
    private static final String CARLA = "Carla Chief Accountant";

    @Override
    public void load(DemoContext d) {
        var s = new DailyReconTestSupport(d.ctx());
        long tess = d.user(TESS);
        long noel = d.user(NOEL);
        var today = d.today();
        var yesterday = today.minusDays(1);
        var from = today.minusMonths(1).withDayOfMonth(1);
        // 18.2 schedules: when each bank sends its files (demo undertakings; PCSO's banks confirm theirs)
        s.schedule(tess, noel, "HO-DSB-01", "BANK_STATEMENT", "DAILY", null, null, 1, from, "Disbursing account: the bank sends the statement every working day (demo)");
        s.schedule(tess, noel, "HO-OPR-01", "BANK_STATEMENT", "DAILY", null, null, 1, from, "Operating account: daily statement by host-to-host file (demo)");
        s.schedule(tess, noel, "NCR-OPR-01", "BANK_STATEMENT", "DAILY", null, null, 1, from, "Branch operating account: daily statement (demo)");
        s.schedule(tess, noel, "HO-COL-01", "BANK_STATEMENT", "WEEKLY", List.of("MON", "WED", "FRI"), null, 1, from,
                "Collections account: statement three times a week (demo)");
        s.schedule(tess, noel, "HO-SAV-01", "BANK_STATEMENT", "MONTHLY", null, 31, 5, from, "Savings account: monthly statement at month-end (demo)");
        s.schedule(tess, noel, "HO-OPR-01", "INVESTMENT_STATEMENT", "MONTHLY", null, 31, 5, from,
                "Placements held through the operating account: custodian's monthly holdings report (demo)");
        s.schedule(tess, null, "HO-PRZ-01", "BANK_STATEMENT", "DAILY", null, null, 2, today, "Prize fund account: daily statement from this month (demo, waiting for the treasurer)");
        // 18.3 PCSO's download format: the placeholder, approved as the demo value
        new ConfigTestSupport(d.ctx()).approved(d.user("Ivan Config Maker"), d.user("Joy Config Approver"), "brec.download-format",
                BankReconPlaceholdersAccess.pcsoFormat(), ph.gov.pcso.fas.accounting.internal.AccountingFixtures.EPOCH);
        // 18.2 investment statement of HO-OPR-01, loaded after Noel approves Tess's upload
        d.upload(TESS, NOEL, "INVESTMENT_STATEMENT", "IMPORT_INVESTMENT_STATEMENT", "demo-investments-ho-opr-01.csv",
                s.investmentStatement("HO-OPR-01", yesterday, "INV-DEMO"));
        // 18.4 a statement of NCR-OPR-01 that reconciles: a check cleared, or a bank charge booked by journal
        if (!s.hasOutstandingChecks("NCR-OPR-01", yesterday)) {
            d.post(CARLA, "DEMO-NCR-SC-120", yesterday, "Bank service charge, NCR-OPR-01 (demo)", "50301040", "10102060", "85.00");
        }
        d.upload(TESS, NOEL, "BANK_STATEMENT", "IMPORT_BANK_STATEMENT", "demo-statement-ncr-opr-01.csv",
                s.reconcilingStatement("NCR-OPR-01", yesterday, "NCR-DEMO", "85.00"));
        {
            d.jdbc().sql("SELECT bank_ref FROM brec.statement_line l JOIN cash.bank_account b ON b.id = l.bank_account_id WHERE b.code = 'NCR-OPR-01' AND l.status = 'UNMATCHED'")
                    .query(String.class).list().forEach(ref -> s.booked(tess, "NCR-OPR-01", ref, "Journal DEMO-NCR-SC-120 (demo)"));
        }
        // 18.1, 18.4 daily runs of the last three days; the oldest reviewed by the treasurer
        s.runDaysAndReviewFirst(tess, noel, "Accounts without a statement are the demo's; their banks' files are being arranged (demo)",
                today.minusDays(3), today.minusDays(2), yesterday);
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("brec.statement_schedule", 7, "brec.daily_run", 3, "brec.investment_statement_line", 2);
    }
}
