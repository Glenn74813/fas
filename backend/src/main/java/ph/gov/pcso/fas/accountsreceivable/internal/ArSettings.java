package ph.gov.pcso.fas.accountsreceivable.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

/** PCSO's approved AR settings (CL-068), read for the business date. */
@Component
class ArSettings {

    static final String REMITTANCE_RULE = "ar.remittance-allocation";
    static final String WRITE_OFF_THRESHOLD = "ar.writeoff-threshold";
    static final String PENALTY_RULES = "ar.penalty-rules";
    static final String LETTER_TEMPLATES = "ar.letter-templates";
    /** Increment 160: the write-off policy (eligibility, documents, bands, accounting); see {@link WriteOffPolicy}. */
    static final String WRITE_OFF_POLICY = "ar.writeoff-policy";

    record VersionedList<T>(List<T> items, UUID versionId) {
    }

    record VersionedRule(RemittanceSplit.Rule rule, UUID versionId, LocalDate effectiveFrom) {
    }

    private final ConfigLookup config;
    private final ObjectMapper mapper;
    ArSettings(ConfigLookup config, ObjectMapper mapper) {
        this.config = config;
        this.mapper = mapper;
    }

    /** The approved rule for short and excess remittances on {@code date}, if PCSO has approved one. */
    Optional<VersionedRule> remittanceRule(LocalDate date) {
        return config.effective(REMITTANCE_RULE, date).map(v -> {
            var problems = new ArrayList<String>();
            var rule = RemittanceSplit.parse(v.value(), mapper, problems);
            if (!problems.isEmpty()) {
                throw new Errors.RuleViolation("REMITTANCE_RULE_INVALID", "The approved " + REMITTANCE_RULE + " setting is invalid: "
                        + String.join("; ", problems));
            }
            return new VersionedRule(rule, v.versionId(), v.effectiveFrom());
        });
    }

    /** One approved version of the rule for short and excess remittances, e.g. the one a remittance was applied by. */
    Optional<VersionedRule> remittanceRuleVersion(UUID versionId) {
        return config.approvedHistory(REMITTANCE_RULE, "").stream().filter(a -> versionId.equals(a.versionId())).findFirst().map(a -> {
            var rule = RemittanceSplit.parse(a.value(), mapper, new ArrayList<>());
            return new VersionedRule(rule, a.versionId(), a.effectiveFrom());
        });
    }

    /**
     * The largest residual agent balance written off as a rounding difference (TOR 25.1.20): the write-off policy's
     * residual limit when the approved policy sets one, otherwise the older setting {@value #WRITE_OFF_THRESHOLD}.
     */
    Optional<BigDecimal> writeOffThreshold(LocalDate date) {
        var fromPolicy = writeOffPolicy(date).map(p -> p.policy().residualLimit());
        if (fromPolicy.isPresent()) {
            return fromPolicy;
        }
        return config.effective(WRITE_OFF_THRESHOLD, date).map(v -> new BigDecimal(v.value().trim()));
    }

    record VersionedPolicy(WriteOffPolicy.Policy policy, UUID versionId, LocalDate effectiveFrom) {
    }

    /** The approved write-off policy on {@code date} (Increment 160), if any. */
    Optional<VersionedPolicy> writeOffPolicy(LocalDate date) {
        return config.effective(WRITE_OFF_POLICY, date).map(v -> {
            var problems = new ArrayList<String>();
            var policy = WriteOffPolicy.parse(v.value(), mapper, problems);
            invalidIf(problems, WRITE_OFF_POLICY);
            return new VersionedPolicy(policy, v.versionId(), v.effectiveFrom());
        });
    }

    /** The approved penalty and fee rules on {@code date} (TOR 25.1.11), if any. */
    Optional<VersionedList<PenaltyRules.Rule>> penaltyRules(LocalDate date) {
        return config.effective(PENALTY_RULES, date).map(v -> {
            var problems = new ArrayList<String>();
            var rules = PenaltyRules.parse(v.value(), mapper, problems);
            invalidIf(problems, PENALTY_RULES);
            return new VersionedList<>(rules, v.versionId());
        });
    }

    /** The approved letter templates on {@code date} (TOR 25.1.18), if any. */
    Optional<VersionedList<LetterTemplates.Template>> letterTemplates(LocalDate date) {
        return config.effective(LETTER_TEMPLATES, date).map(v -> {
            var problems = new ArrayList<String>();
            var list = LetterTemplates.parse(v.value(), mapper, problems);
            invalidIf(problems, LETTER_TEMPLATES);
            return new VersionedList<>(list, v.versionId());
        });
    }

    private static void invalidIf(List<String> problems, String key) {
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("SETTING_INVALID", "The approved " + key + " setting is invalid: " + String.join("; ", problems));
        }
    }
}
