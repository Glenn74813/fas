package ph.gov.pcso.fas.systemconfiguration.internal;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.DataValidation;
import ph.gov.pcso.fas.systemconfiguration.ValidationTarget;

/**
 * User-defined validation rules (TOR 1.12). The rules of a target are one configuration value,
 * {@code validation.<target>}, so they are proposed, approved by someone else ({@value ConfigService#WORKFLOW}),
 * effective-dated and kept in history like any setting (G §7). Modules apply them through {@link DataValidation}.
 */
@Service
class ValidationRuleService implements DataValidation {

    private final ConfigService config;
    private final ValidationRuleValidator rules;
    private final AccessGuard access;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final ObjectMapper json;
    private final Map<UUID, ValidationRules.RuleSet> parsed = new ConcurrentHashMap<>();

    ValidationRuleService(ConfigService config, ValidationRuleValidator rules, AccessGuard access, UserDirectory users,
            BusinessClock clock, ObjectMapper json) {
        this.config = config;
        this.rules = rules;
        this.access = access;
        this.users = users;
        this.clock = clock;
        this.json = json;
    }

    record FieldView(String key, String label, String kind, boolean line) {
    }

    record TargetView(String code, String name, String appliedWhen, List<FieldView> fields, int rulesInForce, boolean pending) {
    }

    record VersionView(UUID id, LocalDate effectiveFrom, LocalDate effectiveTo, String status, String proposedBy,
            String proposalReason, String decidedBy, String decisionReason, List<ValidationRules.Rule> rules) {
    }

    record RulesView(TargetView target, List<ValidationRules.Rule> inForce, LocalDate inForceFrom, List<VersionView> versions) {
    }

    @Transactional(readOnly = true)
    public List<TargetView> targets() {
        access.require(ConfigService.READ);
        return rules.targets().stream().map(this::targetView)
                .sorted(java.util.Comparator.comparing(TargetView::name)).toList();
    }

    @Transactional(readOnly = true)
    public RulesView rules(String code) {
        access.require(ConfigService.READ);
        var target = target(code);
        var key = ValidationRuleValidator.key(target.code());
        var current = config.effective(key, "", clock.today());
        var versions = config.hasKey(key) ? config.history(key).stream().map(v -> new VersionView(v.id(), v.effectiveFrom(),
                v.effectiveTo(), v.status(), name(v.proposedBy()), v.proposalReason(), v.decidedBy() == null ? null : name(v.decidedBy()),
                v.decisionReason(), readable(v.value()).rules())).toList() : List.<VersionView>of();
        return new RulesView(targetView(target), current.map(v -> set(v.versionId(), v.value()).rules()).orElse(List.of()),
                current.map(c -> c.effectiveFrom()).orElse(null), versions);
    }

    /**
     * Proposes the whole rule set of {@code code}, in force from {@code effectiveFrom} once approved. Rules without an
     * identifier are numbered after the highest one used before, so a rule keeps its identifier across versions.
     */
    @Transactional
    public RulesView propose(String code, List<ValidationRules.Rule> proposed, LocalDate effectiveFrom, String reason) {
        access.require(ConfigService.PROPOSE);
        var target = target(code);
        var key = ValidationRuleValidator.key(target.code());
        var numbered = number(key, proposed == null ? List.of() : proposed);
        var problems = ValidationRules.problems(target, new ValidationRules.RuleSet(numbered));
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_RULES", "The rules are not valid",
                    problems.stream().map(p -> new DomainException.Violation("rules", "INVALID", p)).toList());
        }
        if (!config.hasKey(key)) {
            config.defineInternal(key, "Validation rules for " + target.name() + " (TOR 1.12)", ConfigKey.ValueType.JSON,
                    ConfigKey.ScopeType.GLOBAL);
        }
        String value;
        try {
            value = json.writeValueAsString(new ValidationRules.RuleSet(numbered));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        config.propose(key, "", value, effectiveFrom, reason, "Validation rules for " + target.name().toLowerCase(java.util.Locale.ROOT)
                + ": " + numbered.size() + (numbered.size() == 1 ? " rule" : " rules"));
        return rules(code);
    }

    /** Applies {@code proposed} rules to sample values without saving anything, to try a rule before proposing it. */
    @Transactional(readOnly = true)
    public List<DomainException.Violation> trial(String code, List<ValidationRules.Rule> proposed, Subject subject) {
        access.require(ConfigService.READ);
        var target = target(code);
        var set = new ValidationRules.RuleSet(number(null, proposed == null ? List.of() : proposed));
        var problems = ValidationRules.problems(target, set);
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_RULES", "The rules are not valid",
                    problems.stream().map(p -> new DomainException.Violation("rules", "INVALID", p)).toList());
        }
        return ValidationRules.evaluate(target, set, clock.today(), subject);
    }

    @Override
    public List<DomainException.Violation> check(String code, LocalDate date, Subject subject) {
        var target = rules.target(code).orElseThrow(() -> new IllegalArgumentException("No validation target " + code));
        return config.effective(ValidationRuleValidator.key(code), "", date == null ? clock.today() : date)
                .map(v -> ValidationRules.evaluate(target, set(v.versionId(), v.value()), clock.today(), subject))
                .orElse(List.of());
    }

    @Override
    public void enforce(String code, LocalDate date, Subject subject, String what) {
        var target = rules.target(code).orElseThrow(() -> new IllegalArgumentException("No validation target " + code));
        var broken = config.effective(ValidationRuleValidator.key(code), "", date == null ? clock.today() : date)
                .map(v -> ValidationRules.broken(target, set(v.versionId(), v.value()), clock.today(), subject))
                .orElse(List.of());
        if (broken.isEmpty()) {
            return;
        }
        var names = broken.stream().map(b -> b.rule().name() == null || b.rule().name().isBlank() ? b.rule().id() : b.rule().name().trim())
                .distinct().map(n -> "\u201c" + n + "\u201d").toList();
        throw new Errors.RuleViolation("VALIDATION_RULES", "The " + what + " does not meet the validation rule" + (names.size() == 1 ? " " : "s ")
                + String.join(", ", names) + ": " + broken.get(0).violation().message()
                + (broken.size() > 1 ? " (and " + (broken.size() - 1) + " more)" : ""),
                broken.stream().map(ValidationRules.Broken::violation).toList());
    }

    private ValidationTarget target(String code) {
        return rules.target(code).orElseThrow(() -> new Errors.NotFound("Kind of record " + code));
    }

    private TargetView targetView(ValidationTarget t) {
        var key = ValidationRuleValidator.key(t.code());
        var known = config.hasKey(key);
        var inForce = known ? config.effective(key, "", clock.today()).map(v -> set(v.versionId(), v.value()).rules().size()).orElse(0) : 0;
        var pending = known && config.history(key).stream().anyMatch(v -> "PENDING_APPROVAL".equals(v.status()));
        return new TargetView(t.code(), t.name(), t.appliedWhen(), t.fields().stream()
                .map(f -> new FieldView(f.key(), f.label(), f.kind().name(), f.line())).toList(), inForce, pending);
    }

    private List<ValidationRules.Rule> number(String key, List<ValidationRules.Rule> proposed) {
        int next = 0;
        var used = new HashSet<String>();
        if (key != null && config.hasKey(key)) {
            for (var v : config.history(key)) {
                for (var r : readable(v.value()).rules()) {
                    used.add(r.id());
                }
            }
        }
        proposed.stream().filter(r -> r != null && r.id() != null).forEach(r -> used.add(r.id()));
        for (var id : used) {
            if (id != null && id.matches("R\\d{1,6}")) {
                next = Math.max(next, Integer.parseInt(id.substring(1)));
            }
        }
        var out = new ArrayList<ValidationRules.Rule>();
        for (var r : proposed) {
            if (r != null && (r.id() == null || r.id().isBlank())) {
                r = r.withId("R" + (++next));
            }
            out.add(r);
        }
        return out;
    }

    private ValidationRules.RuleSet set(UUID versionId, String value) {
        return parsed.computeIfAbsent(versionId, id -> rules.parse(value));
    }

    private ValidationRules.RuleSet readable(String value) {
        try {
            return rules.parse(value);
        } catch (IllegalArgumentException e) {
            return new ValidationRules.RuleSet(List.of());
        }
    }

    private String name(long userId) {
        return users.find(userId).map(UserDirectory.UserRef::displayName).orElse("User " + userId);
    }
}
