package ph.gov.pcso.fas.accounting;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/** Read access to the chart of accounts and fiscal calendar for other modules (budget, subledgers, reporting). */
public interface ChartApi {

    /**
     * An account as it stood on a date. {@code selfAndAncestorIds} runs from the account up to its top-level
     * parent, so callers can roll up (e.g. a budget held at a summary account covers its detail accounts).
     */
    record AccountRef(long id, String code, String name, String type, boolean postable, boolean active,
            boolean controlAccount, List<Long> selfAndAncestorIds) {
    }

    record FiscalYearRef(int yearNo, LocalDate startDate, LocalDate endDate) {
    }

    record PeriodRef(int yearNo, int periodNo, String name, String kind, LocalDate startDate, LocalDate endDate, String status) {
    }

    Optional<AccountRef> account(String code, LocalDate date);

    Optional<AccountRef> account(long id, LocalDate date);

    /** The permanent code of an account, whatever its versions. */
    Optional<String> codeOf(long id);

    /** The fiscal year containing {@code date}, if it has been created. */
    Optional<FiscalYearRef> fiscalYearOf(LocalDate date);

    Optional<FiscalYearRef> fiscalYear(int yearNo);

    Optional<PeriodRef> period(int yearNo, int periodNo);

    /** Every account effective on {@code date}, with its ancestors (one call for reports that roll accounts up). */
    List<AccountRef> chartOn(LocalDate date);
}
