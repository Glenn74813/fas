package ph.gov.pcso.fas.accounting;

import java.time.LocalDate;
import java.util.List;

/**
 * One module's items of the closing checklist (TOR 5.2): before a period is soft- or hard-closed the period screen
 * shows what each module reports, e.g. the bank reconciliations are approved, depreciation has run, the subledgers agree
 * with the ledger. A failed item stops the close unless someone allowed to override it states why; the results and the
 * overrides are kept with the period.
 *
 * <p>Modules contribute a bean implementing this interface; checks read their own tables and must not need the
 * current user's permissions.
 */
public interface PeriodCloseCheck {

    /** The period being closed: a month (adjustment = false) or an adjustment period dated the last month of the year. */
    record Period(int yearNo, int periodNo, boolean adjustment, LocalDate startDate, LocalDate endDate) {
    }

    enum Status { PASS, FAIL, NOT_APPLICABLE }

    /**
     * @param code   stable, e.g. {@code BANK_RECONCILED}
     * @param name   what is checked, in words, e.g. "Bank accounts reconciled to the period end"
     * @param detail what was found (the failing documents or accounts), or null
     */
    record Item(String code, String name, Status status, String detail) {
    }

    List<Item> check(Period period);
}
