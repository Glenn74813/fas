package ph.gov.pcso.fas.shared.reporting;

import java.math.BigDecimal;
import java.util.List;

/**
 * A module's own records of what one or more general ledger accounts should hold (GAM Vol. I: subsidiary ledgers
 * reconcile with their control accounts), e.g. the open receivables of the agents or the cost of the property on
 * hand. The reconciliation report compares each with the ledger and shows the differences.
 */
public interface SubsidiaryLedger {

    /** What the records say an account of a fund holds on a date, signed debit-positive (a payable is negative). */
    record Balance(String fundCode, String accountCode, BigDecimal amount) {
    }

    /** A stable code, e.g. {@code AGENT_RECEIVABLES}. */
    String code();

    /** What is reconciled, e.g. "Agents' receivables (open sales)". */
    String name();

    /** The permission to see it. */
    String permission();

    /**
     * The balances per fund and account at the end of {@code asOf} (any date up to today, e.g. a month end), from the
     * documents dated on or before it and what happened to them after (TOR 1.5: reconciliation as of any period end).
     */
    List<Balance> balances(java.time.LocalDate asOf);

    /** How a past date is worked out, when the records keep only part of the history (shown under the section). */
    default String basis() {
        return null;
    }
}
