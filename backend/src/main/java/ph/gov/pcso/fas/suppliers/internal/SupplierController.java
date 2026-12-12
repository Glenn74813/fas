package ph.gov.pcso.fas.suppliers.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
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
@RequestMapping("/api/v1/suppliers")
class SupplierController {

    private final SupplierService suppliers;

    SupplierController(SupplierService suppliers) {
        this.suppliers = suppliers;
    }

    @GetMapping
    public List<SupplierService.SupplierView> search(@RequestParam(required = false) String q,
            @RequestParam(required = false) String status, @RequestParam(required = false) String group) {
        return suppliers.search(q, status, group);
    }

    /** The account groups in force (TOR 12.4): kind, mandatory fields, code series, control account, limits. */
    @GetMapping("/account-groups")
    public SupplierService.GroupList groups() {
        return suppliers.groups();
    }

    /** Possible duplicates by TIN or name (TOR 12.3), for the entry screen. */
    @GetMapping("/similar")
    public List<SupplierService.Similar> similar(@RequestParam(required = false) String name, @RequestParam(required = false) String tin,
            @RequestParam(required = false) String except) {
        return suppliers.similar(name, tin, except);
    }

    @GetMapping("/changes/{id}")
    public SupplierService.ChangeView change(@PathVariable java.util.UUID id) {
        return suppliers.change(id);
    }

    /** Effective-dated versions of the supplier's details (TOR 12.8). */
    @GetMapping("/{code}/versions")
    public List<SupplierService.VersionView> versions(@PathVariable String code) {
        return suppliers.versions(code);
    }

    /** Status changes with reason, approver and effective date (TOR 12.1, 12.5). */
    @GetMapping("/{code}/status-history")
    public List<SupplierService.StatusView> statusHistory(@PathVariable String code) {
        return suppliers.statusHistory(code);
    }

    @GetMapping("/changes")
    public List<SupplierService.ChangeView> pending() {
        return suppliers.pending();
    }

    @GetMapping("/{code}")
    public SupplierService.SupplierView get(@PathVariable String code) {
        return suppliers.get(code);
    }

    @GetMapping("/{code}/changes")
    public List<SupplierService.ChangeView> history(@PathVariable String code) {
        return suppliers.history(code);
    }

    record NewSupplier(@NotBlank @Size(max = 30) String code, SupplierService.Details details,
            @NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public SupplierService.ChangeView create(@Valid @RequestBody NewSupplier b) {
        return suppliers.requestCreate(b.code(), b.details(), b.reason());
    }

    /** {@code effectiveFrom}: today or later (today when blank); {@code correction}: an authorized fix of a recorded error, may be backdated. */
    record DetailsChange(SupplierService.Details details, @NotBlank @Size(max = 1000) String reason, java.time.LocalDate effectiveFrom,
            Boolean correction) {
    }

    @PostMapping("/{code}/details")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public SupplierService.ChangeView details(@PathVariable String code, @Valid @RequestBody DetailsChange b) {
        return suppliers.requestDetails(code, b.details(), b.reason(), b.effectiveFrom(), Boolean.TRUE.equals(b.correction()));
    }

    record BankChange(SupplierService.BankSpec bank, @NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/{code}/bank-accounts")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public SupplierService.ChangeView bank(@PathVariable String code, @Valid @RequestBody BankChange b) {
        return suppliers.requestBankAccount(code, b.bank(), b.reason());
    }

    record StatusChange(@NotBlank String status, @NotBlank @Size(max = 1000) String reason, java.time.LocalDate effectiveFrom) {
    }

    @PostMapping("/{code}/status")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public SupplierService.ChangeView status(@PathVariable String code, @Valid @RequestBody StatusChange b) {
        return suppliers.requestStatus(code, b.status(), b.reason(), b.effectiveFrom());
    }
}
