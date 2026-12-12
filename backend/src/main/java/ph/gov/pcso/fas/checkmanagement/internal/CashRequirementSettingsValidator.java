package ph.gov.pcso.fas.checkmanagement.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.accounting.ChartApi;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/**
 * Checks a proposed value (and again at approval) of the cash position settings of TOR 15.1 and 15.2: the due-date rule,
 * the due buckets (contiguous, not overlapping), the switch for obligations not yet vouchered, and the accounts counted
 * as cash in the sources and application statement (each must be, or head, an account of the chart).
 */
@Component
class CashRequirementSettingsValidator implements ConfigValueValidator {

    private static final List<String> KEYS = List.of(CashRequirementSettings.DUE_RULE_KEY, CashRequirementSettings.BUCKETS_KEY,
            CashRequirementSettings.OBLIGATIONS_KEY, FundSourcesCashAccounts.KEY);

    private final ObjectMapper json;
    private final ChartApi chart;
    private final BusinessClock clock;

    CashRequirementSettingsValidator(ObjectMapper json, ChartApi chart, BusinessClock clock) {
        this.json = json;
        this.chart = chart;
        this.clock = clock;
    }

    @Override
    public boolean supports(String key) {
        return KEYS.contains(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        try {
            switch (key) {
                case CashRequirementSettings.DUE_RULE_KEY -> CashRequirementSettings.parseDueRule(value, json);
                case CashRequirementSettings.BUCKETS_KEY -> CashRequirementSettings.parseBuckets(value, json);
                case CashRequirementSettings.OBLIGATIONS_KEY -> CashRequirementSettings.parseBoolean(value);
                case FundSourcesCashAccounts.KEY -> {
                    var unknown = FundSourcesCashAccounts.unknown(FundSourcesCashAccounts.parse(value, json), chart.chartOn(clock.today()));
                    return unknown.stream().map(c -> "No account of the chart is or falls under " + c).toList();
                }
                default -> {
                    return List.of();
                }
            }
            return List.of();
        } catch (IllegalArgumentException e) {
            return List.of(e.getMessage());
        }
    }
}
