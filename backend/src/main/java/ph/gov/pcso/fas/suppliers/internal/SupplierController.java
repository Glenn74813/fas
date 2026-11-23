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
            @RequestParam(required = false) String status) {
        return suppliers.search(q, status);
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

    record DetailsChange(SupplierService.Details details, @NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/{code}/details")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public SupplierService.ChangeView details(@PathVariable String code, @Valid @RequestBody DetailsChange b) {
        return suppliers.requestDetails(code, b.details(), b.reason());
    }

    record BankChange(SupplierService.BankSpec bank, @NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/{code}/bank-accounts")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public SupplierService.ChangeView bank(@PathVariable String code, @Valid @RequestBody BankChange b) {
        return suppliers.requestBankAccount(code, b.bank(), b.reason());
    }

    record StatusChange(@NotBlank String status, @NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/{code}/status")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public SupplierService.ChangeView status(@PathVariable String code, @Valid @RequestBody StatusChange b) {
        return suppliers.requestStatus(code, b.status(), b.reason());
    }
}
