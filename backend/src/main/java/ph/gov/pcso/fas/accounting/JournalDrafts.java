package ph.gov.pcso.fas.accounting;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Journals another module prepares for the accountant's normal approval (G §2: a manual journal goes through
 * {@code ACCT_JOURNAL}, approved by someone other than its preparer), e.g. the adjusting journal for bank charges and
 * interest found in a bank reconciliation. Unlike {@link PostingApi} nothing posts until the journal is approved.
 */
public interface JournalDrafts {

    /**
     * A line; in a foreign currency (TOR 1.14) give {@code currency} with {@code foreignDebit} or {@code foreignCredit}
     * instead of the peso amounts: the journal books it at the approved rate in effect on its date.
     */
    record DraftLine(String accountCode, String fundCode, UUID orgUnitId, BigDecimal debit, BigDecimal credit, String description, String currency,
            BigDecimal foreignDebit, BigDecimal foreignCredit) {

        public DraftLine(String accountCode, String fundCode, UUID orgUnitId, BigDecimal debit, BigDecimal credit, String description) {
            this(accountCode, fundCode, orgUnitId, debit, credit, description, null, null, null);
        }
    }

    /** The journal as it stands: DRAFT, PENDING_APPROVAL, POSTED, REJECTED, CANCELLED or REVERSED, with its number once posted. */
    record DraftStatus(UUID journalId, String status, String journalNo, LocalDate postingDate) {
    }

    /**
     * Prepares the journal as the current user (who needs {@code acct:journal:create}) and submits it for approval; the
     * journal's rules (balanced, active postable accounts, open period) apply as for any journal.
     */
    DraftStatus prepareAndSubmit(LocalDate date, String description, List<DraftLine> lines);

    Optional<DraftStatus> status(UUID journalId);
}
