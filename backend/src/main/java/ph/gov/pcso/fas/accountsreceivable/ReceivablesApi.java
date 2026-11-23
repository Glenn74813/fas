package ph.gov.pcso.fas.accountsreceivable;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Agents' receivables, opened by revenue allocation when sales are uploaded (TOR 19.12: AR-Operating, Charity, Prize
 * and Printing Cost per agent). Called inside the caller's transaction, together with the journal that records them.
 */
public interface ReceivablesApi {

    /** Posting-rule key of the agents' receivable accounts (event, role; subtype = category), shared with revenue allocation. */
    String RECEIVABLE_EVENT = "SALES";
    String RECEIVABLE_ROLE = "RECEIVABLE";
    /** Subledger type of agent lines on control accounts. */
    String SUBLEDGER = "AGENT";

    /** One fund/category's part of what the agent owes for a sales line. */
    record Share(String fundCode, String category, BigDecimal amount) {
    }

    /**
     * Opens the agent's receivables for one source line (e.g. {@code SALES}, sales line public ID), one per share with
     * a positive amount. A source is recognized once; a second call for it is refused.
     */
    void recognize(long agentId, String sourceType, String sourceRef, LocalDate businessDate, String gameCode, List<Share> shares);

    /** Whether every receivable of the source is still wholly unpaid (none paid in part, settled or written off). */
    boolean unpaid(String sourceType, String sourceRef);

    /**
     * Splits an unpaid source's receivables anew over funds and categories (an approved revenue reallocation); the
     * total must stay the same. Refused with {@code RECEIVABLE_SETTLED} once anything was collected or written off.
     */
    void resplit(String sourceType, String sourceRef, List<Share> shares);
}
