package ph.gov.pcso.fas.fixedassets.internal;

import jakarta.validation.constraints.Size;
import java.time.LocalDate;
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

/** The property forms of TOR 22.9.1 and the lease register. */
@RestController
@RequestMapping("/api/v1/property/forms")
class PropertyFormsController {

    private final PropertyForms forms;

    PropertyFormsController(PropertyForms forms) {
        this.forms = forms;
    }

    @GetMapping("/losses")
    public PropertyForms.Report<PropertyForms.LossRow> losses(@RequestParam(required = false) String kind,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return forms.losses(kind, from, to);
    }

    @GetMapping("/unserviceable")
    public PropertyForms.Report<PropertyForms.UnserviceableRow> unserviceable(@RequestParam(required = false) String kind,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return forms.unserviceable(kind, asOf);
    }

    @GetMapping("/waste-materials")
    public PropertyForms.Report<PropertyForms.WasteRow> wasteMaterials(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return forms.wasteMaterials(from, to);
    }

    @GetMapping("/semi-expendable-issued")
    public PropertyForms.Report<PropertyForms.IssuedRow> issued(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return forms.semiExpendableIssued(from, to);
    }

    @GetMapping("/returned")
    public PropertyForms.Report<PropertyForms.ReturnedRow> returned(@RequestParam(required = false) String kind,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return forms.returned(kind, from, to);
    }

    @GetMapping("/ledger-card")
    public PropertyForms.LedgerCard ledgerCard(@RequestParam String classCode,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return forms.ledgerCard(classCode, from, to);
    }

    @GetMapping("/leases")
    public PropertyForms.LeaseReport leases(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return forms.leases(asOf);
    }

    @PostMapping("/leases")
    @ResponseStatus(HttpStatus.CREATED)
    public PropertyForms.LeaseRow createLease(@RequestBody PropertyForms.LeaseInput body) {
        return forms.createLease(body);
    }

    record Termination(LocalDate on, @Size(max = 500) String reason) {
    }

    @PostMapping("/leases/{id}/terminate")
    public PropertyForms.LeaseRow terminate(@PathVariable UUID id, @RequestBody Termination body) {
        return forms.terminateLease(id, body.on(), body.reason());
    }
}
