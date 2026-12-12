package ph.gov.pcso.fas.accounting.internal;

import java.time.LocalDate;
import java.util.Optional;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.AccountCodes;

/** Whether an account code may be named in a setting (TOR 1.9, 1.10): it exists, is active, and is a detail account where one is needed. */
@Component
class SettingAccountCodes implements AccountCodes {

    private final ChartService chart;

    SettingAccountCodes(ChartService chart) {
        this.chart = chart;
    }

    @Override
    public Optional<String> problem(String code, boolean summaryAllowed, LocalDate date) {
        if (code == null || code.isBlank()) {
            return Optional.of("An account code is blank");
        }
        var found = chart.resolve(ChartService.normalizeCode(code), date);
        if (found.isEmpty()) {
            return Optional.of("Account " + code.trim() + " does not exist in the chart of accounts");
        }
        var v = found.get().version();
        var name = code.trim() + " · " + v.getName();
        if (!v.isActive()) {
            return Optional.of("Account " + name + " is inactive");
        }
        if (!summaryAllowed && !v.isPostable()) {
            return Optional.of("Account " + name + " is a summary account; choose a detail account");
        }
        return Optional.empty();
    }
}
