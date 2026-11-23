package ph.gov.pcso.fas.procurement.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Framework agreements and call-offs (MP 12.2-05); approval is on the workflow task. */
@RestController
@RequestMapping("/api/v1/procurement/framework-agreements")
class FrameworkController {

    private final FrameworkService frameworks;

    FrameworkController(FrameworkService frameworks) {
        this.frameworks = frameworks;
    }

    @GetMapping
    public List<FrameworkService.AgreementView> list() {
        return frameworks.list();
    }

    @GetMapping("/{id}")
    public FrameworkService.AgreementView get(@PathVariable UUID id) {
        return frameworks.get(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public FrameworkService.AgreementView create(@RequestBody FrameworkService.AgreementInput body) {
        return frameworks.create(body);
    }

    @PostMapping("/{id}/submit")
    public FrameworkService.AgreementView submit(@PathVariable UUID id) {
        return frameworks.submit(id);
    }

    record Reason(@NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/{id}/terminate")
    public FrameworkService.AgreementView terminate(@PathVariable UUID id, @Valid @RequestBody Reason body) {
        return frameworks.terminate(id, body.reason());
    }

    record CallOff(@NotNull UUID itemId, @NotNull UUID prLineId) {
    }

    /** Awards an approved PR line against the agreement at the agreed price. */
    @PostMapping("/{id}/call-offs")
    public FrameworkService.AgreementView callOff(@PathVariable UUID id, @Valid @RequestBody CallOff body) {
        return frameworks.callOff(id, body.itemId(), body.prLineId());
    }
}
