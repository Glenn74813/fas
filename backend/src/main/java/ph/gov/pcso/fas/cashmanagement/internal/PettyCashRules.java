package ph.gov.pcso.fas.cashmanagement.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/**
 * PCSO's petty cash limits (setting {@value #KEY}; GAM Vol. I ch. 6): the most one voucher may pay, the window in
 * which vouchers to the same payee for the same account count together so a payment is not split to stay under the
 * limit, and the accounts petty cash may not be charged to. No limit applies until PCSO approves the setting.
 */
@Component
class PettyCashRules {

    static final String KEY = "cash.petty-cash-rules";

    record Rules(BigDecimal maxPerVoucher, Integer splitWindowDays, List<String> excludedAccounts) {
    }

    private final ConfigLookup config;
    private final ObjectMapper json;

    PettyCashRules(ConfigLookup config, ObjectMapper json) {
        this.config = config;
        this.json = json;
    }

    Optional<Rules> on(LocalDate date) {
        return config.effective(KEY, date).map(v -> parse(v.value(), json));
    }

    static Rules parse(String value, ObjectMapper json) {
        Rules r;
        try {
            r = json.readValue(value, Rules.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("Give {\"maxPerVoucher\": 15000.00, \"splitWindowDays\": 1, \"excludedAccounts\": [\"…\"]}");
        }
        if (r.maxPerVoucher() != null && r.maxPerVoucher().signum() <= 0) {
            throw new IllegalArgumentException("The most one voucher may pay must be positive");
        }
        if (r.splitWindowDays() != null && (r.splitWindowDays() < 0 || r.splitWindowDays() > 31)) {
            throw new IllegalArgumentException("The splitting window is 0 to 31 days");
        }
        return r;
    }
}

/** Checks the setting when proposed and at approval (kept apart from {@link PettyCashRules}, which reads settings). */
@Component
class PettyCashRulesValidator implements ConfigValueValidator {

    private final ObjectMapper json;

    PettyCashRulesValidator(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public boolean supports(String key) {
        return PettyCashRules.KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        try {
            PettyCashRules.parse(value, json);
            return List.of();
        } catch (IllegalArgumentException e) {
            return List.of(e.getMessage());
        }
    }
}
