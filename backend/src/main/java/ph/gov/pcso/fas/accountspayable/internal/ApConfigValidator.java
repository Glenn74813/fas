package ph.gov.pcso.fas.accountspayable.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.accounting.ChartApi;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/** Checks the list of budget-exempt accounts when proposed and at approval: known, postable, non-control accounts. */
@Component
class ApConfigValidator implements ConfigValueValidator {

    private final ObjectMapper mapper;
    private final ChartApi chart;
    private final BusinessClock clock;

    ApConfigValidator(ObjectMapper mapper, ChartApi chart, BusinessClock clock) {
        this.mapper = mapper;
        this.chart = chart;
        this.clock = clock;
    }

    @Override
    public boolean supports(String key) {
        return VoucherService.BUDGET_EXEMPT_KEY.equals(key) || ClaimTypes.KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        if (ClaimTypes.KEY.equals(key)) {
            try {
                ClaimTypes.parse(value, mapper);
                return List.of();
            } catch (IllegalArgumentException e) {
                return List.of(e.getMessage());
            }
        }
        var problems = new ArrayList<String>();
        List<String> codes;
        try {
            codes = mapper.readValue(value, new TypeReference<List<String>>() {
            });
        } catch (Exception e) {
            return List.of("Give a JSON list of account codes, e.g. [\"1-99\"]");
        }
        for (var c : codes) {
            var a = chart.account(c, clock.today());
            if (a.isEmpty() || !a.get().postable() || a.get().controlAccount()) {
                problems.add(c + " is not a postable, non-control account");
            }
        }
        return problems;
    }
}
