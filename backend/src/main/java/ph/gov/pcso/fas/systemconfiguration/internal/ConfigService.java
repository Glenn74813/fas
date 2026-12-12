package ph.gov.pcso.fas.systemconfiguration.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.AccountCodes;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.ConfigPlaceholders;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Versioned, effective-dated configuration under maker-checker (G §7, SOD-06; MP §2.1: PCSO rules are never
 * hardcoded). A proposal starts the {@value #WORKFLOW} approval workflow; the proposer, as initiator, cannot
 * approve it, and the database enforces the same. On approval the timeline rules are re-checked here.
 */
@Service
class ConfigService implements ConfigLookup {

    static final String READ = "cfg:config:read";
    static final String DEFINE = "cfg:config:define";
    static final String PROPOSE = "cfg:config:propose";
    static final String APPROVE = "cfg:config:approve";
    static final String WORKFLOW = "CFG_CHANGE";
    private static final Pattern KEY = Pattern.compile("[a-z][a-z0-9]*(\\.[a-zA-Z0-9_-]+){1,6}");

    private final ConfigKeyRepository keys;
    private final ConfigVersionRepository versions;
    private final List<ConfigValueValidator> validators;
    private final OrgDirectory orgs;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final ObjectMapper json;
    private final WorkflowApi workflow;
    private final org.springframework.beans.factory.ObjectProvider<AccountCodes> accountCodes;
    private List<ConfigPlaceholders> placeholders = List.of();

    /** The modules' placeholders for settings PCSO has not decided (set after construction, so no module bean is needed to build this one). */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setPlaceholders(List<ConfigPlaceholders> placeholders) {
        this.placeholders = placeholders;
    }

    ConfigService(ConfigKeyRepository keys, ConfigVersionRepository versions, List<ConfigValueValidator> validators,
            OrgDirectory orgs, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit,
            ObjectMapper json, WorkflowApi workflow, org.springframework.beans.factory.ObjectProvider<AccountCodes> accountCodes) {
        this.accountCodes = accountCodes;
        this.keys = keys;
        this.versions = versions;
        this.validators = validators;
        this.orgs = orgs;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
        this.json = json;
        this.workflow = workflow;
    }

    /**
     * A part of a setting's value that holds account codes (TOR 1.10): {@code field} is the JSON property ("" for the
     * whole value); {@code kind} is ACCOUNT, ACCOUNTS, SUMMARY_ACCOUNTS or PREFIXES.
     */
    record AccountField(String field, String kind) {
    }

    /**
     * @param placeholder     a suggested value for a setting PCSO has not decided ({@link ConfigPlaceholders}); never in force by itself
     * @param placeholderNote what PCSO has to confirm about it
     * @param hasApproved     whether any value has been approved for the setting
     */
    record KeyView(String key, String description, String valueType, String scopeType, List<AccountField> accountFields, String placeholder,
            String placeholderNote, boolean hasApproved, boolean placeholderInForce) {
        static KeyView of(ConfigKey k) {
            return new KeyView(k.getKey(), k.getDescription(), k.getValueType().name(), k.getScopeType().name(), ConfigService.accountFields(k), null, null,
                    false, false);
        }
    }

    static List<AccountField> accountFields(ConfigKey k) {
        if (k.getAccountFields() == null || k.getAccountFields().isBlank()) {
            return List.of();
        }
        var out = new ArrayList<AccountField>();
        for (var part : k.getAccountFields().split(";")) {
            var i = part.indexOf('=');
            if (i >= 0) {
                out.add(new AccountField(part.substring(0, i).trim(), part.substring(i + 1).trim()));
            }
        }
        return out;
    }

    /** TOR 1.9, 1.10: every account code a setting holds exists and is active (and is a detail account unless the setting takes summaries). */
    private List<String> accountProblems(ConfigKey k, String value) {
        var fields = accountFields(k);
        var check = fields.isEmpty() ? null : accountCodes.getIfAvailable();
        if (check == null) {
            return List.of();
        }
        com.fasterxml.jackson.databind.JsonNode root;
        try {
            root = value.trim().startsWith("[") || value.trim().startsWith("{") ? json.readTree(value) : json.getNodeFactory().textNode(value.trim());
        } catch (Exception e) {
            return List.of(); // reported as not valid JSON
        }
        var problems = new ArrayList<String>();
        for (var f : fields) {
            if (f.kind().equals("PREFIXES")) {
                continue; // prefixes group the chart; they need not be accounts themselves
            }
            var node = f.field().isEmpty() ? root : root.path(f.field());
            var codes = new ArrayList<String>();
            if (node.isArray()) {
                node.forEach(n -> codes.add(n.asText()));
            } else if (node.isTextual()) {
                codes.add(node.asText());
            }
            for (var code : codes) {
                check.problem(code, f.kind().equals("SUMMARY_ACCOUNTS"), clock.today()).ifPresent(problems::add);
            }
        }
        return problems;
    }

    record VersionView(UUID id, String key, String scopeRef, String value, LocalDate effectiveFrom,
            LocalDate effectiveTo, String status, long proposedBy, String proposalReason, Long decidedBy,
            String decisionReason) {
        static VersionView of(ConfigVersion v) {
            return new VersionView(v.getPublicId(), v.getKey(), v.getScopeRef(), v.getValue(), v.getEffectiveFrom(),
                    v.getEffectiveTo(), v.getStatus().name(), v.getProposedBy(), v.getProposalReason(),
                    v.getDecidedBy(), v.getDecisionReason());
        }
    }

    // --- key definitions ---

    @Transactional
    public KeyView define(String key, String description, String valueType, String scopeType) {
        access.require(DEFINE);
        return defineInternal(key, description, ConfigKey.ValueType.valueOf(valueType),
                ConfigKey.ScopeType.valueOf(scopeType));
    }

    /** For modules that own a key family (e.g. numbering formats); the caller has already checked permissions. */
    @Transactional
    KeyView defineInternal(String key, String description, ConfigKey.ValueType type, ConfigKey.ScopeType scope) {
        return defineInternal(key, description, type, scope, currentUser.requireId());
    }

    /** As above, recording who defined it; {@code null} when the system defines it (e.g. a series created on first use). */
    @Transactional
    KeyView defineInternal(String key, String description, ConfigKey.ValueType type, ConfigKey.ScopeType scope, Long createdBy) {
        if (key == null || !KEY.matcher(key).matches() || key.length() > 150) {
            throw new Errors.RuleViolation("INVALID_KEY", "Keys are dotted lower-case names, e.g. tax.ewt.rate");
        }
        if (keys.existsById(key)) {
            throw new Errors.Conflict("KEY_EXISTS", "Configuration key " + key + " already exists");
        }
        if (description == null || description.isBlank()) {
            throw new Errors.RuleViolation("DESCRIPTION_REQUIRED", "Describe what the setting controls");
        }
        var k = keys.save(new ConfigKey(key, description.trim(), type, scope, clock.now(), createdBy));
        audit.record(AuditEntry.of("systemconfiguration", "keys", "CONFIG_KEY_DEFINED").object("ConfigKey", key)
                .after(KeyView.of(k)).build());
        return KeyView.of(k);
    }

    boolean hasKey(String key) {
        return keys.existsById(key);
    }

    @Transactional(readOnly = true)
    public List<KeyView> keys() {
        access.require(READ);
        var suggested = new java.util.HashMap<String, ConfigPlaceholders.Placeholder>();
        var inForce = new java.util.HashSet<String>();
        placeholders.forEach(p -> {
            suggested.putAll(p.placeholders());
            if (p.inForceUntilApproved()) {
                inForce.addAll(p.placeholders().keySet());
            }
        });
        var approved = new java.util.HashSet<>(versions.findByStatusOrderByProposedAtAsc(ConfigVersion.Status.APPROVED).stream().map(ConfigVersion::getKey).toList());
        return keys.findAllByOrderByKeyAsc().stream().map(k -> {
            var p = suggested.get(k.getKey());
            return new KeyView(k.getKey(), k.getDescription(), k.getValueType().name(), k.getScopeType().name(), ConfigService.accountFields(k),
                    p == null ? null : p.value(), p == null ? null : p.note(), approved.contains(k.getKey()),
                    p != null && inForce.contains(k.getKey()) && !approved.contains(k.getKey()));
        }).toList();
    }

    // --- versions ---

    @Transactional
    public VersionView propose(String key, String scopeRef, String value, LocalDate effectiveFrom, String reason) {
        return propose(key, scopeRef, value, effectiveFrom, reason, null);
    }

    /** As {@link #propose(String, String, String, LocalDate, String)}, with {@code summary} naming the change on its approval task. */
    @Transactional
    VersionView propose(String key, String scopeRef, String value, LocalDate effectiveFrom, String reason, String summary) {
        access.require(PROPOSE);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "State the reason and the authority for the change");
        }
        var k = keys.findById(key).orElseThrow(() -> new Errors.NotFound("Configuration key " + key));
        var scope = scopeRef == null ? "" : scopeRef.trim();
        var from = effectiveFrom == null ? clock.today() : effectiveFrom;
        validateScope(k, scope, from);
        var problems = validateValue(k, value);
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_VALUE", "The value is not valid for " + key,
                    problems.stream().map(p -> new DomainException.Violation("value", "INVALID", p)).toList());
        }
        var v = versions.save(new ConfigVersion(key, scope, value, from, currentUser.requireId(), clock.now(),
                reason.trim()));
        audit.record(AuditEntry.of("systemconfiguration", "versions", "CONFIG_PROPOSED").object("ConfigVersion", v.getPublicId())
                .reason(reason).after(VersionView.of(v)).build());
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, v.getPublicId().toString(),
                summary != null ? summary + " from " + from
                        : key + (scope.isEmpty() ? "" : " [" + scope + "]") + " = " + abbreviate(value) + " from " + from,
                null, null, null, null, java.util.Set.of()));
        return VersionView.of(v);
    }

    /** Applies the workflow outcome. Runs inside the final approver's transaction; a refusal rolls it back. */
    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var versionId = UUID.fromString(e.documentRef());
        switch (e.outcome()) {
            case APPROVED -> approve(versionId, e.actorUserId(), e.reason());
            case REJECTED, RETURNED -> {
                var v = versions.findByPublicId(versionId).orElseThrow();
                v.reject(e.actorUserId(), clock.now(),
                        (e.outcome() == WorkflowEvents.Outcome.RETURNED ? "Returned for correction: " : "") + e.reason());
                audit.record(AuditEntry.of("systemconfiguration", "versions", "CONFIG_REJECTED").object("ConfigVersion", versionId)
                        .reason(e.reason()).after(VersionView.of(v)).build());
            }
            case CANCELLED -> {
                var v = versions.findByPublicId(versionId).orElseThrow();
                v.withdraw(clock.now(), e.reason());
                audit.record(AuditEntry.of("systemconfiguration", "versions", "CONFIG_WITHDRAWN").object("ConfigVersion", versionId)
                        .reason(e.reason()).after(VersionView.of(v)).build());
            }
        }
    }

    private static String abbreviate(String value) {
        return value.length() <= 80 ? value : value.substring(0, 77) + "...";
    }

    private VersionView approve(UUID versionId, long approver, String comment) {
        var v = versions.findByPublicId(versionId).orElseThrow(() -> new Errors.NotFound("Configuration version"));
        var k = keys.lockByKey(v.getKey()).orElseThrow();
        if (approver == v.getProposedBy()) {
            throw new Errors.SodViolation("SOD-06", "The proposer of a configuration change cannot approve it");
        }
        var problems = validateValue(k, v.getValue()); // validators may have changed since the proposal
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_VALUE", String.join("; ", problems));
        }
        var approved = versions.findByKeyAndScopeRefAndStatusOrderByEffectiveFromAsc(v.getKey(), v.getScopeRef(),
                ConfigVersion.Status.APPROVED);
        var latest = approved.isEmpty() ? null : approved.get(approved.size() - 1);
        if (latest != null && !v.getEffectiveFrom().isAfter(latest.getEffectiveFrom())) {
            throw new Errors.Conflict("EFFECTIVE_DATE_NOT_AFTER_CURRENT", "This change would take effect on "
                    + v.getEffectiveFrom() + ", not after the current version (" + latest.getEffectiveFrom()
                    + "). Approved history is not rewritten; propose a later effective date.");
        }
        var before = latest == null ? null : VersionView.of(latest);
        // An open-ended current version ends the day before the new one starts. A bounded one is left as is; any gap
        // between them simply means the setting has no value on those days.
        if (latest != null && latest.getEffectiveTo() == null) {
            latest.supersedeFrom(v.getEffectiveFrom());
        }
        v.approve(approver, clock.now(), comment);
        audit.record(AuditEntry.of("systemconfiguration", "versions", "CONFIG_APPROVED").object("ConfigVersion", versionId)
                .severity(AuditEntry.Severity.MEDIUM).reason(comment).before(before).after(VersionView.of(v)).build());
        return VersionView.of(v);
    }

    @Transactional(readOnly = true)
    public List<VersionView> history(String key) {
        access.require(READ);
        return versions.findByKeyOrderByEffectiveFromDescProposedAtDesc(key).stream().map(VersionView::of).toList();
    }

    @Transactional(readOnly = true)
    public List<VersionView> pending() {
        access.require(READ);
        return versions.findByStatusOrderByProposedAtAsc(ConfigVersion.Status.PENDING_APPROVAL).stream()
                .map(VersionView::of).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Value> effective(String key, String scopeRef, LocalDate date) {
        var matches = versions.findEffective(key, scopeRef == null ? "" : scopeRef, date);
        if (matches.size() > 1) {
            throw new IllegalStateException("Overlapping approved versions for " + key + " on " + date);
        }
        var approved = matches.stream().findFirst()
                .map(v -> new Value(v.getKey(), v.getScopeRef(), v.getValue(), v.getEffectiveFrom(), v.getPublicId()));
        if (approved.isPresent()) {
            return approved;
        }
        // nothing approved: a placeholder in force applies (no version ID), so the feature works until PCSO's value is approved
        return inForce(key).map(p -> new Value(key, scopeRef == null ? "" : scopeRef, p.value(), PLACEHOLDER_FROM, null));
    }

    /** The effectivity a placeholder in force is reported with: it has applied for as long as nothing was approved. */
    public static final LocalDate PLACEHOLDER_FROM = LocalDate.of(2000, 1, 1);

    private java.util.Optional<ConfigPlaceholders.Placeholder> inForce(String key) {
        for (var p : placeholders) {
            if (p.inForceUntilApproved()) {
                var v = p.placeholders().get(key);
                if (v != null) {
                    return java.util.Optional.of(v);
                }
            }
        }
        return java.util.Optional.empty();
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.List<Approved> approvedHistory(String key, String scopeRef) {
        return versions.findByKeyAndScopeRefAndStatusOrderByEffectiveFromAsc(key, scopeRef == null ? "" : scopeRef, ConfigVersion.Status.APPROVED)
                .stream().map(v -> new Approved(v.getValue(), v.getEffectiveFrom(), v.getEffectiveTo(), v.getPublicId(), v.getProposedBy(),
                        v.getProposalReason(), v.getDecidedBy(), v.getDecidedAt())).toList();
    }

    private void validateScope(ConfigKey k, String scope, LocalDate date) {
        switch (k.getScopeType()) {
            case GLOBAL -> {
                if (!scope.isEmpty()) {
                    throw new Errors.RuleViolation("INVALID_SCOPE", k.getKey() + " is a global setting");
                }
            }
            case ORG_UNIT -> {
                UUID id;
                try {
                    id = UUID.fromString(scope);
                } catch (IllegalArgumentException ex) {
                    throw new Errors.RuleViolation("INVALID_SCOPE", "Scope must be an org unit ID");
                }
                if (!orgs.unitExistsOn(id, date)) {
                    throw new Errors.RuleViolation("INVALID_SCOPE", "Org unit does not exist on " + date);
                }
            }
            case FUND -> {
                if (!orgs.fundIsActive(scope)) {
                    throw new Errors.RuleViolation("INVALID_SCOPE", "Unknown or inactive fund " + scope);
                }
            }
        }
    }

    /** Increment 161: the problems the setting's checks find in a value, without proposing it (the form editor's "Check"). */
    @Transactional(readOnly = true)
    List<String> check(String key, String value) {
        access.require(READ);
        var k = keys.findById(key).orElseThrow(() -> new Errors.NotFound("Configuration key " + key));
        return validateValue(k, value);
    }

    List<String> validateValue(ConfigKey k, String value) {
        var problems = new ArrayList<String>();
        if (value == null || value.isBlank()) {
            problems.add("A value is required");
            return problems;
        }
        try {
            switch (k.getValueType()) {
                case INTEGER -> Long.parseLong(value.trim());
                case DECIMAL -> new BigDecimal(value.trim());
                case BOOLEAN -> {
                    if (!value.equals("true") && !value.equals("false")) problems.add("Use true or false");
                }
                case DATE -> LocalDate.parse(value.trim());
                case JSON -> json.readTree(value);
                case STRING -> {
                    if (value.length() > 4000) problems.add("At most 4000 characters");
                }
            }
        } catch (Exception ex) {
            problems.add("Not a valid " + k.getValueType().name().toLowerCase() + " value");
        }
        if (problems.isEmpty()) {
            problems.addAll(accountProblems(k, value));
        }
        for (var validator : validators) {
            if (validator.supports(k.getKey())) {
                validator.validate(k.getKey(), value).stream().filter(p -> !problems.contains(p)).forEach(problems::add);
            }
        }
        return problems;
    }
}
