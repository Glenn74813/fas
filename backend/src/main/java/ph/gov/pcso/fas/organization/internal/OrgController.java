package ph.gov.pcso.fas.organization.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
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

@RestController
@RequestMapping("/api/v1/org")
class OrgController {

    private final OrgService org;

    OrgController(OrgService org) {
        this.org = org;
    }

    @GetMapping("/units")
    public List<OrgService.UnitNode> structure(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return org.structure(asOf);
    }

    record CreateUnit(@NotBlank @Size(max = 30) String code, @NotBlank @Size(max = 200) String name,
            @NotBlank String unitType, UUID parentId, LocalDate effectiveFrom, @NotBlank @Size(max = 500) String reason) {
    }

    @PostMapping("/units")
    @ResponseStatus(HttpStatus.CREATED)
    public OrgService.UnitNode create(@Valid @RequestBody CreateUnit body) {
        return org.create(new OrgService.NewUnit(body.code(), body.name(), body.unitType(), body.parentId(),
                body.effectiveFrom(), body.reason()));
    }

    record ChangeUnit(@Size(max = 200) String name, String unitType, UUID parentId, boolean moveToRoot,
            LocalDate effectiveFrom, @NotBlank @Size(max = 500) String reason) {
    }

    @PostMapping("/units/{id}/changes")
    public OrgService.UnitNode change(@PathVariable UUID id, @Valid @RequestBody ChangeUnit body) {
        return org.change(id, new OrgService.UnitChange(body.name(), body.unitType(), body.parentId(), body.moveToRoot(),
                body.effectiveFrom(), body.reason()));
    }

    record CloseUnit(LocalDate lastDay, @NotBlank @Size(max = 500) String reason) {
    }

    @PostMapping("/units/{id}/close")
    public OrgService.UnitNode close(@PathVariable UUID id, @Valid @RequestBody CloseUnit body) {
        return org.close(id, body.lastDay(), body.reason());
    }

    @GetMapping("/units/{id}/history")
    public List<OrgService.VersionView> history(@PathVariable UUID id) {
        return org.history(id);
    }

    record Ref(String code, String name) {
    }

    @GetMapping("/unit-types")
    public List<Ref> unitTypes() {
        return org.unitTypes().stream().map(t -> new Ref(t.getCode(), t.getName())).toList();
    }

    @GetMapping("/funds")
    public List<Ref> funds() {
        return org.funds().stream().filter(Fund::isActive).map(f -> new Ref(f.getCode(), f.getName())).toList();
    }
}
