package ph.gov.pcso.fas.systemconfiguration.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.systemconfiguration.DataValidation;

/** User-defined validation rules (TOR 1.12); approval is on the workflow task of the configuration change. */
@RestController
@RequestMapping("/api/v1/config/validation")
class ValidationRuleController {

    private final ValidationRuleService service;

    ValidationRuleController(ValidationRuleService service) {
        this.service = service;
    }

    @GetMapping("/targets")
    public List<ValidationRuleService.TargetView> targets() {
        return service.targets();
    }

    @GetMapping("/targets/{code}")
    public ValidationRuleService.RulesView rules(@PathVariable String code) {
        return service.rules(code);
    }

    record ProposeRules(@Size(max = ValidationRules.MAX_RULES) List<ValidationRules.Rule> rules, LocalDate effectiveFrom,
            @NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/targets/{code}/proposals")
    @ResponseStatus(HttpStatus.CREATED)
    public ValidationRuleService.RulesView propose(@PathVariable String code, @Valid @RequestBody ProposeRules body) {
        return service.propose(code, body.rules(), body.effectiveFrom(), body.reason());
    }

    record Trial(@Size(max = ValidationRules.MAX_RULES) List<ValidationRules.Rule> rules, Map<String, Object> values,
            @Size(max = 50) List<Map<String, Object>> lines) {
    }

    /** Tries rules on sample values; nothing is saved. */
    @PostMapping("/targets/{code}/trial")
    public List<DomainException.Violation> trial(@PathVariable String code, @Valid @RequestBody Trial body) {
        return service.trial(code, body.rules(), new DataValidation.Subject(body.values(), body.lines()));
    }
}
