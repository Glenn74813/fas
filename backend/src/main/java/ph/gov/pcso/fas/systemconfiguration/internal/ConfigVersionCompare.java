package ph.gov.pcso.fas.systemconfiguration.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.text.VersionComparison;

/**
 * Comparison and restore of setting versions (TOR 1.22): settings that hold templates, such as the AR dunning and demand
 * letter templates ({@code ar.letter-templates}), are approved and effective-dated like every setting; two versions are
 * compared line by line (JSON values one field per line), and an earlier value comes back as a new proposal with a new
 * effective date, through the same approval.
 */
@Service
class ConfigVersionCompare {

    private final ConfigVersionRepository versions;
    private final ConfigService config;
    private final AccessGuard access;
    private final UserDirectory users;
    private final ObjectMapper json;

    ConfigVersionCompare(ConfigVersionRepository versions, ConfigService config, AccessGuard access, UserDirectory users, ObjectMapper json) {
        this.versions = versions;
        this.config = config;
        this.access = access;
        this.users = users;
        this.json = json;
    }

    record RestoreInput(LocalDate effectiveFrom, String reason) {
    }

    @Transactional(readOnly = true)
    public VersionComparison compare(UUID leftId, UUID rightId) {
        access.require(ConfigService.READ);
        var a = versions.findByPublicId(leftId).orElseThrow(() -> new Errors.NotFound("Configuration version"));
        var b = versions.findByPublicId(rightId).orElseThrow(() -> new Errors.NotFound("Configuration version"));
        if (!a.getKey().equals(b.getKey()) || !a.getScopeRef().equals(b.getScopeRef())) {
            throw new Errors.RuleViolation("DIFFERENT_SETTINGS", "Compare two versions of the same setting");
        }
        var fields = new ArrayList<String[]>();
        fields.add(new String[] {"Effective from", String.valueOf(a.getEffectiveFrom()), String.valueOf(b.getEffectiveFrom())});
        fields.add(new String[] {"Effective to", a.getEffectiveTo() == null ? "" : a.getEffectiveTo().toString(),
                b.getEffectiveTo() == null ? "" : b.getEffectiveTo().toString()});
        fields.add(new String[] {"Status", a.getStatus().name(), b.getStatus().name()});
        fields.add(new String[] {"Reason", a.getProposalReason(), b.getProposalReason()});
        fields.add(new String[] {"Proposed by", name(a.getProposedBy()), name(b.getProposedBy())});
        fields.add(new String[] {"Approved or rejected by", name(a.getDecidedBy()), name(b.getDecidedBy())});
        return VersionComparison.of("From " + a.getEffectiveFrom(), "From " + b.getEffectiveFrom(), fields, pretty(a.getValue()), pretty(b.getValue()));
    }

    /** Proposes an earlier version's value again, from a new effective date; approved by another person like any change. */
    @Transactional
    public ConfigService.VersionView restore(UUID id, RestoreInput in) {
        var v = versions.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Configuration version"));
        if (v.getStatus() != ConfigVersion.Status.APPROVED) {
            throw new Errors.RuleViolation("NOT_RESTORABLE", "Only an approved version can be restored");
        }
        if (in == null || in.reason() == null || in.reason().isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Say why the earlier value is brought back, and on whose authority");
        }
        var reason = "Restores the version effective " + v.getEffectiveFrom() + ": " + in.reason().trim();
        return config.propose(v.getKey(), v.getScopeRef(), v.getValue(), in.effectiveFrom(), reason.length() > 1000 ? reason.substring(0, 1000) : reason,
                v.getKey() + " restored to the version effective " + v.getEffectiveFrom());
    }

    private String pretty(String value) {
        if (value == null) {
            return "";
        }
        var t = value.trim();
        if (!t.startsWith("{") && !t.startsWith("[")) {
            return value;
        }
        try {
            return json.copy().enable(SerializationFeature.INDENT_OUTPUT).writeValueAsString(json.readTree(t));
        } catch (Exception e) {
            return value;
        }
    }

    private String name(Long userId) {
        return userId == null ? null : users.find(userId).map(UserDirectory.UserRef::displayName).orElse("#" + userId);
    }
}

/** Comparison and restore of setting versions (TOR 1.22). */
@RestController
@RequestMapping("/api/v1/config/versions")
class ConfigVersionCompareController {

    private final ConfigVersionCompare compare;

    ConfigVersionCompareController(ConfigVersionCompare compare) {
        this.compare = compare;
    }

    @GetMapping("/compare")
    public VersionComparison compare(@RequestParam UUID left, @RequestParam UUID right) {
        return compare.compare(left, right);
    }

    @PostMapping("/{id}/restore")
    public ConfigService.VersionView restore(@PathVariable UUID id, @RequestBody ConfigVersionCompare.RestoreInput body) {
        return compare.restore(id, body);
    }
}
