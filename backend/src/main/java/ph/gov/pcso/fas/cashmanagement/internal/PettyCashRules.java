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
    /** Advances and replenishment (TOR 17; V13_2): none is seeded, a placeholder is shown on the Settings screen (CL-115). */
    static final String LIQUIDATION_KEY = "cash.petty-cash-liquidation";

    record Rules(BigDecimal maxPerVoucher, Integer splitWindowDays, List<String> excludedAccounts) {
    }

    /**
     * {@code advancesAllowed}: vouchers may be paid as advances liquidated later; {@code liquidateWithinDays}: an advance
     * not liquidated within these days is overdue; {@code replenishAtPercent}: the fund is due for replenishment when its
     * cash on hand is at or below this percentage of the imprest; {@code countTolerance}: a cash count difference up to
     * this needs no explanation. Without an approved setting: advances allowed, no deadline, no replenishment point, and
     * any difference is explained.
     */
    record Liquidation(Boolean advancesAllowed, Integer liquidateWithinDays, BigDecimal replenishAtPercent, BigDecimal countTolerance,
            BigDecimal certificationMax) {

        /** COA Circular 2017-001: a certification stands in for a receipt only for an expense of 300.00 or less. */
        static final BigDecimal COA_CERTIFICATION_MAX = new BigDecimal("300.00");

        static final Liquidation NONE = new Liquidation(true, null, null, BigDecimal.ZERO, null);

        BigDecimal certificationLimit() {
            return certificationMax == null ? COA_CERTIFICATION_MAX : certificationMax;
        }

        boolean allowsAdvances() {
            return advancesAllowed == null || advancesAllowed;
        }

        BigDecimal tolerance() {
            return countTolerance == null ? BigDecimal.ZERO : countTolerance;
        }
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

    Liquidation liquidation(LocalDate date) {
        return config.effective(LIQUIDATION_KEY, date).map(v -> parseLiquidation(v.value(), json)).orElse(Liquidation.NONE);
    }

    static Liquidation parseLiquidation(String value, ObjectMapper json) {
        Liquidation l;
        try {
            l = json.readValue(value, Liquidation.class);
        } catch (Exception e) {
            throw new IllegalArgumentException(
                    "Give {\"advancesAllowed\": true, \"liquidateWithinDays\": 5, \"replenishAtPercent\": 25, \"countTolerance\": 0.00, \"certificationMax\": 300.00}");
        }
        if (l.liquidateWithinDays() != null && (l.liquidateWithinDays() < 1 || l.liquidateWithinDays() > 365)) {
            throw new IllegalArgumentException("The days to liquidate an advance are 1 to 365");
        }
        if (l.replenishAtPercent() != null && (l.replenishAtPercent().signum() < 0 || l.replenishAtPercent().compareTo(BigDecimal.valueOf(100)) > 0)) {
            throw new IllegalArgumentException("The replenishment point is 0 to 100 percent of the imprest");
        }
        if (l.certificationMax() != null && l.certificationMax().signum() < 0) {
            throw new IllegalArgumentException("The most a certification in lieu of a receipt may cover cannot be negative");
        }
        if (l.countTolerance() != null && l.countTolerance().signum() < 0) {
            throw new IllegalArgumentException("The cash count tolerance cannot be negative");
        }
        return l;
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
        return PettyCashRules.KEY.equals(key) || PettyCashRules.LIQUIDATION_KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        try {
            if (PettyCashRules.LIQUIDATION_KEY.equals(key)) {
                PettyCashRules.parseLiquidation(value, json);
                return List.of();
            }
            PettyCashRules.parse(value, json);
            return List.of();
        } catch (IllegalArgumentException e) {
            return List.of(e.getMessage());
        }
    }
}
