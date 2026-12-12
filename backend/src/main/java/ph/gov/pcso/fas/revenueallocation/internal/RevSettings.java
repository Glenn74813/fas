package ph.gov.pcso.fas.revenueallocation.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

/**
 * The approved, effective-dated allocation ratios ({@value #RULES}). Each change is a new configuration version
 * proposed by one person and approved by another, so historical ratios and their effectivity dates stay on record
 * with the audit log (TOR 19.10, 19.13; CL-002).
 */
@Component
class RevSettings {

    static final String RULES = "rev.allocation-rules";

    record VersionedRule(AllocationRules.Rule rule, UUID versionId, LocalDate effectiveFrom) {
    }

    private final ConfigLookup config;
    private final ObjectMapper mapper;
    RevSettings(ConfigLookup config, ObjectMapper mapper) {
        this.config = config;
        this.mapper = mapper;
    }

    /** The rule in force for the game on the date, if PCSO has approved one. */
    Optional<VersionedRule> rule(String game, LocalDate date) {
        return config.effective(RULES, date).flatMap(v -> {
            var problems = new ArrayList<String>();
            var rules = AllocationRules.parse(v.value(), mapper, problems);
            if (!problems.isEmpty()) {
                throw new Errors.RuleViolation("ALLOCATION_RULES_INVALID", "The approved " + RULES + " setting is invalid: " + String.join("; ", problems));
            }
            return ruleFor(rules, game).map(r -> new VersionedRule(r, v.versionId(), v.effectiveFrom()));
        });
    }

    /**
     * The game's own entry, or else the entry for every other game ({@value AllocationRules#ANY_GAME}): a game added
     * later is allocated by it at once, until ratios of its own are approved (TOR 19.4, 19.8).
     */
    static Optional<AllocationRules.Rule> ruleFor(List<AllocationRules.Rule> rules, String game) {
        var own = rules.stream().filter(r -> r.game() != null && r.game().trim().equalsIgnoreCase(game)).findFirst();
        return own.isPresent() ? own : rules.stream().filter(r -> AllocationRules.ANY_GAME.equals(r.game() == null ? null : r.game().trim())).findFirst();
    }

    /** Every game's rule in force on the date, for display. */
    List<AllocationRules.Rule> rules(LocalDate date) {
        return config.effective(RULES, date).map(v -> AllocationRules.parse(v.value(), mapper, new ArrayList<>())).orElse(List.of());
    }
}
