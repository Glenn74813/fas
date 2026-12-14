package ph.gov.pcso.fas.budget.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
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
import ph.gov.pcso.fas.budget.BudgetApi;
import ph.gov.pcso.fas.shared.security.AccessGuard;

@RestController
@RequestMapping("/api/v1/budget")
class BudgetController {

    private final BudgetService budget;
    private final BudgetControl control;
    private final AccessGuard access;

    private final ph.gov.pcso.fas.organization.OrgDirectory org;

    BudgetController(BudgetService budget, BudgetControl control, AccessGuard access, ph.gov.pcso.fas.organization.OrgDirectory org) {
        this.org = org;
        this.budget = budget;
        this.control = control;
        this.access = access;
    }

    @GetMapping("/utilization")
    public List<BudgetApi.Availability> utilization(@RequestParam int year, @RequestParam(required = false) String fund,
            @RequestParam(required = false) UUID orgUnitId, @RequestParam(required = false) UUID dimensionUnitId, @RequestParam(required = false) String dimensionAsOf) {
        return budget.utilization(year, fund, orgUnitId, dimensionUnitId, dimensionAsOf);
    }

    /** Fund availability check for a prospective charge (TOR 21.4, 13.x). */
    @GetMapping("/availability")
    public BudgetApi.Availability availability(@RequestParam String fund, @RequestParam UUID orgUnitId,
            @RequestParam String account, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        var unit = org.unitOn(orgUnitId, date).map(ph.gov.pcso.fas.organization.OrgDirectory.UnitRef::id).orElse(null);
        access.requireRecord(BudgetService.READ, unit, fund == null ? null : fund.trim().toUpperCase(), "Budget line");
        return control.availability(fund, orgUnitId, account, date);
    }

    @GetMapping("/lines/{id}/ledger")
    public List<BudgetService.LedgerEntryView> ledger(@PathVariable UUID id) {
        return budget.ledger(id);
    }

    @GetMapping("/amendments")
    public List<BudgetService.AmendmentView> amendments(@RequestParam int year) {
        return budget.amendments(year);
    }

    @PostMapping("/amendments")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public BudgetService.AmendmentView requestAmendment(@RequestBody BudgetService.AmendmentInput body) {
        return budget.requestAmendment(body);
    }

    @GetMapping("/overrides")
    public List<BudgetService.OverrideView> overrides() {
        return budget.overrides();
    }

    record OverrideRequest(@NotBlank @Size(max = 60) String sourceType, @NotBlank @Size(max = 100) String sourceRef,
            @NotBlank String fundCode, @NotNull UUID orgUnitId, @NotBlank String accountCode, @NotNull LocalDate date,
            @NotNull @Positive BigDecimal amount, @NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/overrides")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, UUID> requestOverride(@Valid @RequestBody OverrideRequest b) {
        return Map.of("id", control.requestOverride(b.sourceType(), b.sourceRef(), b.fundCode(), b.orgUnitId(), b.accountCode(),
                b.date(), b.amount(), b.reason()));
    }
}
