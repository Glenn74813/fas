package ph.gov.pcso.fas.checkmanagement;

/**
 * Called by bank reconciliation once a bank statement's lines are loaded and matched to checks (TOR 15.5): payments tagged
 * paid by hand outside FAS (ADA, auto-debit, bank debit) are linked to their debit lines, without a second posting.
 */
public interface StatementDebitLinks {

    /** Links the hand-tagged payments to the unmatched debit lines of the statement upload {@code importJob}. */
    void statementLoaded(String importJob);
}
