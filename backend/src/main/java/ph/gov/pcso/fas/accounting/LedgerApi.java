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

    /** As {@link #balances(int, int, String)} for what was posted to the offices {@code orgUnitIds} (null = all; TOR 1.2). */
    List<AccountBalance> balances(int yearNo, int throughPeriodNo, String fundCode, java.util.Collection<Long> orgUnitIds);

    /**
     * Cash flows of the fiscal year, periods 1 to {@code throughPeriodNo}, by counterpart account (direct method): for
     * each posted journal that touches a cash account, its other lines with the cash they brought in, positive for
     * inflows. Both amounts of each result hold that figure. Movements between cash accounts net to nothing.
     */
    List<AccountBalance> cashFlows(int yearNo, int throughPeriodNo, String fundCode, java.util.Collection<Long> cashAccountIds);

    /** As above for the cash lines and counterparts posted to the offices {@code orgUnitIds} (null = all; TOR 1.2). */
    List<AccountBalance> cashFlows(int yearNo, int throughPeriodNo, String fundCode, java.util.Collection<Long> cashAccountIds,
            java.util.Collection<Long> orgUnitIds);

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
     * Posted corrections of prior-period errors and retrospective changes in accounting policy (PAS 8 ¶19-22, 42): those
     * posted in {@code postedInYear} (any year restated, when
     * {@code restatesYear} is null), or those restating {@code restatesYear} (posted in any later year, when
     * {@code postedInYear} is null).
     */
    default List<Restatement> restatements(Integer postedInYear, Integer restatesYear, String fundCode) {
        return List.of();
    }

    /** As above for the lines posted to the offices {@code orgUnitIds} (null = all; TOR 1.2). */
    default List<Restatement> restatements(Integer postedInYear, Integer restatesYear, String fundCode, java.util.Collection<Long> orgUnitIds) {
        return restatements(postedInYear, restatesYear, fundCode);
    }

    /**
     * Posted amounts of one account, fund and office around a date range (TOR 6.1, date-driven reporting), from the
     * posting dates of the journals, signed debit-positive: {@code before} everything posted before {@code from} (all
     * years), {@code beforeInYear} what of it was posted since the start of the fiscal year holding {@code from}, and the
     * debits and credits posted from {@code from} to {@code to}.
     */
    record DatedBalance(long accountId, String code, String type, String fundCode, long orgUnitId, BigDecimal before,
            BigDecimal beforeInYear, BigDecimal debit, BigDecimal credit) {
    }

    /**
     * Balances per account, fund and office up to {@code to}; {@code fundCode} null = all funds, {@code orgUnitIds} null
     * = all offices. With {@code excludeClosing}, the closing journals of the fiscal year holding {@code to} are left
     * out (the pre-closing trial balance, TOR 6.4(1)).
     */
    default List<DatedBalance> balancesBetween(java.time.LocalDate from, java.time.LocalDate to, String fundCode,
            java.util.Collection<Long> orgUnitIds, boolean excludeClosing) {
        throw new UnsupportedOperationException("balancesBetween");
    }

    /** As {@link #cashFlows(int, int, String, java.util.Collection, java.util.Collection)} for the journals posted from {@code from} to {@code to}. */
    default List<AccountBalance> cashFlowsBetween(java.time.LocalDate from, java.time.LocalDate to, String fundCode,
            java.util.Collection<Long> cashAccountIds, java.util.Collection<Long> orgUnitIds) {
        throw new UnsupportedOperationException("cashFlowsBetween");
    }

    /** A dated balance carrying the value of one chart segment its lines hold ({@code valueCode} null: lines without one). */
    record SegmentedBalance(DatedBalance balance, String valueCode) {
    }

    /**
     * As {@link #balancesBetween} split by the value of chart segment {@code segmentCode} on the journal lines (TOR 3.1,
     * 6.7); lines without a value of the segment are together under a null value.
     */
    default List<SegmentedBalance> balancesBetweenBySegment(java.time.LocalDate from, java.time.LocalDate to, String fundCode,
            java.util.Collection<Long> orgUnitIds, boolean excludeClosing, String segmentCode) {
        throw new UnsupportedOperationException("balancesBetweenBySegment");
    }

    /** A chart segment's name and the names of its values (value code to name), if the segment exists. */
    record SegmentNames(String code, String name, java.util.Map<String, String> values) {
    }

    default java.util.Optional<SegmentNames> segmentNames(String segmentCode) {
        throw new UnsupportedOperationException("segmentNames");
    }
}
