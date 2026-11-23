package ph.gov.pcso.fas.budget;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Budget control for documents that consume budget (PR, PO, AP invoice, DV …; TOR 21; G §6).
 *
 * <p>A {@link Movement} adds an amount to a stage, releases it from one, or both at once (a stage transfer).
 * Consumption grows only when an amount enters without leaving another stage, and only then is availability
 * checked against the fund's control mode ({@code budget.control-mode}):
 * <ul>
 *   <li>HARD: refused unless an approved override exists for the same source document;</li>
 *   <li>SOFT: refused until the caller passes the user's acknowledgement reason, which is recorded.</li>
 * </ul>
 * Movements run in the caller's transaction and are idempotent on {@code idempotencyKey}.
 */
public interface BudgetApi {

    enum Stage { PRE_COMMITMENT, COMMITMENT, ACTUAL, DISBURSED }

    /**
     * @param from    stage the amount leaves (null = new consumption)
     * @param to      stage the amount enters (null = released back to available)
     * @param orgUnitId public ID of the org unit charged
     * @param acknowledgement the user's reason for proceeding past a SOFT-control warning; null otherwise
     * @param budgetLineId the line an earlier movement of this document was charged to (from its {@link Result});
     *                     pass it for transfers and releases so they hit the same line. Null = resolve.
     */
    record Movement(String sourceModule, String sourceType, String sourceRef, String event, String idempotencyKey,
            LocalDate date, String fundCode, UUID orgUnitId, String accountCode, Stage from, Stage to, BigDecimal amount,
            String acknowledgement, UUID budgetLineId) {
    }

    record Availability(UUID budgetLineId, int yearNo, String fundCode, String orgUnitCode, String budgetAccountCode,
            BigDecimal budget, BigDecimal preCommitment, BigDecimal commitment, BigDecimal actual, BigDecimal disbursed,
            BigDecimal available, String controlMode) {
    }

    /** @param exceeded true if this movement went beyond the available amount (via override or acknowledgement) */
    record Result(Availability after, boolean exceeded, boolean alreadyApplied) {
    }

    /** The budget line that covers an account for a fund and org unit on a date (nearest account and unit up the tree). */
    Availability availability(String fundCode, UUID orgUnitId, String accountCode, LocalDate date);

    Result move(Movement movement);

    /**
     * Asks to exceed a HARD budget for one document by {@code amount}; approval goes through the
     * {@code BUDGET_OVERRIDE} workflow. Returns the override request's ID.
     */
    UUID requestOverride(String sourceType, String sourceRef, String fundCode, UUID orgUnitId, String accountCode,
            LocalDate date, BigDecimal amount, String reason);
}
