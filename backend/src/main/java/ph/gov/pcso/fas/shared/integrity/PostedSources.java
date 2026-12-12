package ph.gov.pcso.fas.shared.integrity;

import java.util.List;
import java.util.UUID;

/**
 * A module's finalised source documents that must have posted to the general ledger (TOR 1.5: recovery validation).
 * Each module lists, from its own tables, the documents whose status says they posted (an approved voucher, an issued
 * receipt, a posted fund transfer…) with the journal each holds; accounting's {@code ACCT_SOURCE_POSTED} check then
 * finds those without a journal and those whose journal is not posted in the ledger, without reading other modules'
 * tables.
 */
public interface PostedSources {

    /** One document and the journal it holds ({@code journalId} null when it holds none). */
    record Source(String document, UUID journalId) {
    }

    /** The module, e.g. "Accounts payable". */
    String area();

    /** The finalised documents that must carry a posted journal. */
    List<Source> finalised();

    /** A source from a query returning (label, journal ID). */
    static Source of(String label, Object journalId) {
        return new Source(label, journalId == null ? null : journalId instanceof UUID u ? u : UUID.fromString(journalId.toString()));
    }
}
