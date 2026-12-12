package ph.gov.pcso.fas.systemconfiguration.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

@RestController
@RequestMapping("/api/v1")
class ConfigController {

    private final ConfigService config;
    private final NumberingService numbering;
    private final AccessGuard access;

    ConfigController(ConfigService config, NumberingService numbering, AccessGuard access) {
        this.config = config;
        this.numbering = numbering;
        this.access = access;
    }

    @GetMapping("/config/keys")
    public List<ConfigService.KeyView> keys() {
        return config.keys();
    }

    record DefineKey(@NotBlank @Size(max = 150) String key, @NotBlank @Size(max = 500) String description,
            @NotNull ConfigKey.ValueType valueType, @NotNull ConfigKey.ScopeType scopeType) {
    }

    @PostMapping("/config/keys")
    @ResponseStatus(HttpStatus.CREATED)
    public ConfigService.KeyView define(@Valid @RequestBody DefineKey body) {
        return config.define(body.key(), body.description(), body.valueType().name(), body.scopeType().name());
    }

    @GetMapping("/config/versions")
    public List<ConfigService.VersionView> versions(@RequestParam(required = false) String key) {
        return key == null ? config.pending() : config.history(key);
    }

    record Propose(@NotBlank String key, @Size(max = 60) String scopeRef, @NotNull @Size(max = 4000) String value,
            LocalDate effectiveFrom, @NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/config/versions")
    @ResponseStatus(HttpStatus.CREATED)
    public ConfigService.VersionView propose(@Valid @RequestBody Propose body) {
        return config.propose(body.key(), body.scopeRef(), body.value(), body.effectiveFrom(), body.reason());
    }

    // Approval and rejection happen on the workflow task (POST /api/v1/workflow/tasks/{id}/approve|reject).

    @GetMapping("/config/effective")
    public ConfigLookup.Value effective(@RequestParam String key, @RequestParam(defaultValue = "") String scopeRef,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        access.require(ConfigService.READ);
        return config.effective(key, scopeRef, date)
                .orElseThrow(() -> new Errors.NotFound("Approved value of " + key + " on " + date));
    }

    @GetMapping("/numbering/series")
    public List<NumberingService.SeriesView> series() {
        return numbering.list();
    }

    record CreateSeries(@NotBlank @Size(max = 30) String code, @NotBlank @Size(max = 200) String name,
            @NotBlank @Size(max = 60) String documentType, List<String> scopeDimensions,
            NumberSeries.ResetPolicy resetPolicy) {
    }

    @PostMapping("/numbering/series")
    @ResponseStatus(HttpStatus.CREATED)
    public NumberingService.SeriesView createSeries(@Valid @RequestBody CreateSeries body) {
        return numbering.create(body.code(), body.name(), body.documentType(), body.scopeDimensions(),
                body.resetPolicy() == null ? null : body.resetPolicy().name());
    }

    /** The series' counters (per fund, office, cashier, journal, year or month) with their counts and gaps. */
    @GetMapping("/numbering/series/{code}/scopes")
    public List<NumberingService.ScopeSummary> scopes(@PathVariable String code) {
        return numbering.scopes(code);
    }

    @GetMapping("/numbering/series/{code}/continuity")
    public NumberingService.ContinuityReport continuity(@PathVariable String code,
            @RequestParam(defaultValue = "") String scopeKey) {
        return numbering.continuity(code, scopeKey);
    }
}
