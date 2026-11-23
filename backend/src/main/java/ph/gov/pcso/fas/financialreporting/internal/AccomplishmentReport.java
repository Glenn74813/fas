package ph.gov.pcso.fas.financialreporting.internal;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.reporting.MonthlyActivity;
import ph.gov.pcso.fas.shared.security.AccessGuard;

/**
 * The Accomplishment Report (TOR 10.1.14(1)): what every module did in a period, gathered from each module's
 * {@link MonthlyActivity} — journal entries and ledgers, financial statements, cash management, checks, payables,
 * procurement, inventory, property, billing, receivables and budget. Usually a month; any period can be asked for
 * (TOR 10.1.14: daily, monthly, quarterly, semi-annual, annual).
 */
@Service
class AccomplishmentReport {

    static final String READ = "rpt:accomplishment:read";

    private final List<MonthlyActivity> modules;
    private final AccessGuard access;

    AccomplishmentReport(List<MonthlyActivity> modules, AccessGuard access) {
        this.modules = modules.stream().sorted(Comparator.comparingInt(MonthlyActivity::order)).toList();
        this.access = access;
    }

    record Section(String area, List<MonthlyActivity.Line> lines) {
    }

    record Report(LocalDate from, LocalDate to, String fundCode, List<Section> sections) {
    }

    @Transactional(readOnly = true)
    public Report run(LocalDate from, LocalDate to, String fundCode) {
        access.require(READ);
        if (from == null || to == null || to.isBefore(from)) {
            throw new Errors.RuleViolation("INVALID_RANGE", "Give a from and to date, from not after to");
        }
        if (from.plusYears(1).isBefore(to)) {
            throw new Errors.RuleViolation("RANGE_TOO_LONG", "Ask for at most a year at a time");
        }
        var fund = fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase(Locale.ROOT);
        return new Report(from, to, fund, modules.stream().map(m -> new Section(m.area(), m.activity(from, to, fund).stream()
                .map(l -> l.amount() == null ? l : new MonthlyActivity.Line(l.item(), l.count(), l.amount().setScale(2, java.math.RoundingMode.HALF_UP)))
                .toList())).toList());
    }
}
