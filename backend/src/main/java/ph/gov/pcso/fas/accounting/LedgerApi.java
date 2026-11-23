package ph.gov.pcso.fas.accounting;

import java.math.BigDecimal;
import java.util.List;

/** Posted balances for reporting modules (financial statements, budget-vs-actual). Signed debit-positive. */
public interface LedgerApi {

    /**
     * @param ytdActivity     movement in fiscal year {@code yearNo}, periods 1 to {@code throughPeriodNo} (adjustment
     *                        periods are numbered after the months, so period 15 includes all adjustments)
     * @param closingBalance  everything posted up to and including that period, all years
     */
    record AccountBalance(long accountId, String code, String type, BigDecimal ytdActivity, BigDecimal closingBalance) {
    }

    /** Balances per detail account with any posting; {@code fundCode} null = all funds. */
    List<AccountBalance> balances(int yearNo, int throughPeriodNo, String fundCode);

    /**
     * Cash flows of the fiscal year, periods 1 to {@code throughPeriodNo}, by counterpart account (direct method): for
     * each posted journal that touches a cash account, its other lines with the cash they brought in, positive for
     * inflows. Both amounts of each result hold that figure. Movements between cash accounts net to nothing.
     */
    List<AccountBalance> cashFlows(int yearNo, int throughPeriodNo, String fundCode, java.util.Collection<Long> cashAccountIds);

    /** Everything posted to one account for one fund, all periods: e.g. a bank account's book balance. */
    BigDecimal bookBalance(String accountCode, String fundCode);

    /** As {@link #bookBalance} counting only journals posted with a posting date on or before {@code asOf}. */
    BigDecimal bookBalanceAsOf(String accountCode, String fundCode, java.time.LocalDate asOf);

    /** Posted movement of one account, fund and office in one month of a fiscal year (periods 1-12). */
    record Activity(long accountId, String accountCode, String fundCode, long orgUnitId, int periodNo, BigDecimal debit, BigDecimal credit) {
    }

    /** Monthly movements of the fiscal year's periods {@code fromPeriod}-{@code toPeriod} on accounts of {@code accountType} (e.g. INCOME). */
    List<Activity> activity(int yearNo, int fromPeriod, int toPeriod, String fundCode, String accountType);

    /** What journals correcting prior-period errors moved on one account (debit-positive), from their tags. */
    record Restatement(long accountId, String code, BigDecimal amount) {
    }

    /**
     * Posted corrections of prior-period errors: those posted in {@code postedInYear} (any year restated, when
     * {@code restatesYear} is null), or those restating {@code restatesYear} (posted in any later year, when
     * {@code postedInYear} is null).
     */
    default List<Restatement> restatements(Integer postedInYear, Integer restatesYear, String fundCode) {
        return List.of();
    }
}
