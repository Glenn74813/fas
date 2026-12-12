package ph.gov.pcso.fas.fixedassets.internal;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.accounting.PeriodCloseCheck;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/** Closing checklist (TOR 5.2): the month's depreciation has been run, approved and posted. */
@Component
class DepreciationCloseCheck implements PeriodCloseCheck {

    private static final String NAME = "Depreciation of the month is run, approved and posted";

    private final DepreciationService depreciation;
    private final JdbcClient jdbc;
    private final BusinessClock clock;

    DepreciationCloseCheck(DepreciationService depreciation, JdbcClient jdbc, BusinessClock clock) {
        this.depreciation = depreciation;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public List<Item> check(Period p) {
        if (p.adjustment()) {
            return List.of();
        }
        if (!p.endDate().isBefore(clock.today())) {
            return List.of(new Item("DEPRECIATION_RUN", NAME, Status.NOT_APPLICABLE, "The period has not ended"));
        }
        long open = jdbc.sql("SELECT COUNT(*) FROM fa.depreciation_run WHERE period_end = :e AND status IN ('DRAFT', 'PENDING')")
                .param("e", p.endDate()).query(Long.class).single();
        if (open > 0) {
            return List.of(new Item("DEPRECIATION_RUN", NAME, Status.FAIL, "The depreciation run of the month awaits approval"));
        }
        var due = depreciation.notDepreciatedThrough(p.endDate());
        if (due.isEmpty()) {
            return List.of(new Item("DEPRECIATION_RUN", NAME, Status.PASS, null));
        }
        var shown = String.join(", ", due.stream().limit(10).toList()) + (due.size() > 10 ? " and " + (due.size() - 10) + " more" : "");
        return List.of(new Item("DEPRECIATION_RUN", NAME, Status.FAIL, due.size() + " asset(s) not depreciated through " + p.endDate() + ": " + shown));
    }
}
