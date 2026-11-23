package ph.gov.pcso.fas.financialreporting.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.accounting.ChartApi;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/** Checks {@code fr.cash-accounts}: a list of existing account codes; each includes the accounts below it. */
@Component
class CashAccountsValidator implements ConfigValueValidator {

    private final ObjectMapper json;
    private final ChartApi chart;
    private final BusinessClock clock;

    CashAccountsValidator(ObjectMapper json, ChartApi chart, BusinessClock clock) {
        this.json = json;
        this.chart = chart;
        this.clock = clock;
    }

    static List<String> parse(String value, ObjectMapper json) {
        List<String> codes;
        try {
            codes = json.readValue(value, new TypeReference<List<String>>() {
            });
        } catch (Exception e) {
            throw new IllegalArgumentException("Give a JSON list of account codes, e.g. [\"1-01\"]");
        }
        if (codes == null || codes.isEmpty() || codes.stream().anyMatch(c -> c == null || c.isBlank())) {
            throw new IllegalArgumentException("List at least one cash account");
        }
        var out = codes.stream().map(c -> c.trim().toUpperCase(Locale.ROOT)).toList();
        if (new HashSet<>(out).size() != out.size()) {
            throw new IllegalArgumentException("An account is listed twice");
        }
        return out;
    }

    @Override
    public boolean supports(String key) {
        return StatementService.CASH_ACCOUNTS_KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        var problems = new ArrayList<String>();
        try {
            for (var code : parse(value, json)) {
                if (chart.account(code, clock.today()).isEmpty()) {
                    problems.add("Account " + code + " does not exist");
                }
            }
        } catch (IllegalArgumentException e) {
            problems.add(e.getMessage());
        }
        return problems;
    }
}
