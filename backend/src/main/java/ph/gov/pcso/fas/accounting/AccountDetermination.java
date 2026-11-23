package ph.gov.pcso.fas.accounting;

import java.time.LocalDate;
import java.util.List;

/**
 * Account-determination rules (G §4): the account an event's line goes to, from approved, effective-dated rules
 * keyed by event type, account role, fund and subtype. The most specific approved rule wins (fund and subtype, then
 * fund, then subtype, then neither). Subledgers never name account codes themselves.
 */
public interface AccountDetermination {

    /** The account code, or a RuleViolation {@code NO_POSTING_RULE} naming exactly which rule is missing. */
    String account(String eventType, String accountRole, String fundCode, String subtype, LocalDate date);

    /** Subtypes with an approved rule for this event and role on {@code date} (e.g. the natures of collection). */
    List<String> subtypes(String eventType, String accountRole, LocalDate date);
}
