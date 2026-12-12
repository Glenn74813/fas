package ph.gov.pcso.fas.cashmanagement;

import java.math.BigDecimal;
import java.time.LocalDate;
import ph.gov.pcso.fas.shared.error.DomainException;

/**
 * Configurable controls on transfers out of PCSO's bank accounts (TOR 1.20): the approved limits per transaction and
 * per day, the accounts allowed to receive and the cut-off time, and the exception log of every refused attempt.
 * Used by fund transfers (cash management) and transfers of allocated collections (accounts receivable).
 */
public interface TransferControls {

    enum Kind { FUND_TRANSFER, ALLOCATED_TRANSFER }

    /** A transfer being requested; accounts are internal IDs (null when not known yet). */
    record Attempt(Kind kind, Long fromAccountId, Long toAccountId, BigDecimal amount, LocalDate transferDate) {
    }

    /**
     * Checks the limits in force for the source account on the transfer date. A breach is written to the exception log
     * (in its own transaction, so it survives the refusal) and thrown as a rule violation.
     */
    void enforce(Attempt attempt);

    /** The codes of the limit breaches {@link #enforce} raises (already in the exception log when thrown). */
    java.util.Set<String> LIMIT_CODES = java.util.Set.of("TRANSFER_OVER_TRANSACTION_LIMIT", "TRANSFER_OVER_DAILY_LIMIT",
            "TRANSFER_COUNTERPARTY_NOT_ALLOWED", "TRANSFER_AFTER_CUTOFF");

    /** Whether a refusal is already in the exception log (a limit breach raised by {@link #enforce}). */
    static boolean logged(DomainException e) {
        return LIMIT_CODES.contains(e.code());
    }

    /** Writes another refusal of a transfer request (a closed or same account, a validation rule) to the exception log. */
    void refused(Attempt attempt, DomainException refusal);
}
