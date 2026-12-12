package ph.gov.pcso.fas.fixedassets.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

@RestController
@RequestMapping("/api/v1/property")
class FaController {

    private final RegisterService register;
    private final AccountabilityService accountability;
    private final TransferService transfers;
    private final DepreciationService depreciation;
    private final DisposalService disposals;
    private final FaReports reports;

    FaController(RegisterService register, AccountabilityService accountability, TransferService transfers, DepreciationService depreciation,
            DisposalService disposals, FaReports reports) {
        this.register = register;
        this.accountability = accountability;
        this.transfers = transfers;
        this.depreciation = depreciation;
        this.disposals = disposals;
        this.reports = reports;
    }

    record Reason(@Size(max = 1000) String reason) {
    }

    // --- classes and the register ---

    @GetMapping("/classes")
    public List<RegisterService.ClassView> classes() {
        return register.classes();
    }

    @PostMapping("/classes")
    public RegisterService.ClassView requestClass(@RequestBody RegisterService.ClassInput b) {
        return register.requestClass(b);
    }

    @GetMapping("/registrable")
    public List<RegisterService.Registrable> registrable() {
        return register.registrable();
    }

    @PostMapping("/assets/from-iar")
    public List<RegisterService.AssetView> registerFromIar(@RequestBody RegisterService.IarRegistration b) {
        return register.registerFromIar(b);
    }

    @PostMapping("/assets/opening")
    public RegisterService.AssetView registerOpening(@RequestBody RegisterService.OpeningInput b) {
        return register.registerOpening(b);
    }

    @GetMapping("/assets")
    public FaReports.MasterList masterList(@RequestParam(required = false) String status, @RequestParam(required = false) String classCode,
            @RequestParam(required = false) String kind, @RequestParam(required = false) String orgUnitCode, @RequestParam(required = false) String q,
            @RequestParam(required = false) UUID dimensionUnitId, @RequestParam(required = false) String dimensionAsOf,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) java.time.LocalDate asOf) {
        return reports.masterList(status, classCode, kind, orgUnitCode, q, new ReportingDimensions.By(dimensionUnitId, dimensionAsOf), asOf);
    }

    @GetMapping("/assets/pending")
    public List<RegisterService.AssetView> pending() {
        return register.pending();
    }

    @GetMapping("/assets/{id}")
    public FaReports.PropertyCard card(@PathVariable UUID id) {
        return reports.card(id);
    }

    @PutMapping("/assets/{id}")
    public RegisterService.AssetView updateDetails(@PathVariable UUID id, @RequestBody Asset.Details b) {
        return register.updateDetails(id, b);
    }

    record StatusChange(String status, @Size(max = 1000) String reason) {
    }

    @PostMapping("/assets/{id}/status")
    public RegisterService.AssetView changeStatus(@PathVariable UUID id, @Valid @RequestBody StatusChange b) {
        return register.changeStatus(id, b.status(), b.reason());
    }

    @GetMapping("/employees")
    public List<FaReports.EmployeeOption> employees() {
        return reports.employees();
    }

    // --- PAR / ICS ---

    @GetMapping("/accountabilities")
    public List<AccountabilityService.AccView> accountabilities(@RequestParam(required = false) String type, @RequestParam(required = false) String status) {
        return accountability.list(type, status);
    }

    @GetMapping("/accountabilities/{id}")
    public AccountabilityService.AccView accountability(@PathVariable UUID id) {
        return accountability.get(id);
    }

    @PostMapping("/accountabilities")
    public AccountabilityService.AccView createAccountability(@RequestBody AccountabilityService.AccInput b) {
        return accountability.create(b);
    }

    @PostMapping("/accountabilities/{id}/issue")
    public AccountabilityService.AccView issue(@PathVariable UUID id) {
        return accountability.issue(id);
    }

    record Acknowledge(@Size(max = 300) String receivedBy, @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate receivedAt) {
    }

    @PostMapping("/accountabilities/{id}/acknowledge")
    public AccountabilityService.AccView acknowledge(@PathVariable UUID id, @Valid @RequestBody Acknowledge b) {
        return accountability.acknowledge(id, b.receivedBy(), b.receivedAt());
    }

    @PostMapping("/accountabilities/{id}/void")
    public AccountabilityService.AccView voidAccountability(@PathVariable UUID id, @Valid @RequestBody Reason b) {
        return accountability.voidIssued(id, b.reason());
    }

    // --- transfers and returns ---

    @GetMapping("/transfers")
    public List<TransferService.TransferView> transfers(@RequestParam(required = false) String status) {
        return transfers.list(status);
    }

    @PostMapping("/transfers")
    public TransferService.TransferView createTransfer(@RequestBody TransferService.TransferInput b) {
        return transfers.create(b);
    }

    @PostMapping("/transfers/{id}/submit")
    public TransferService.TransferView submitTransfer(@PathVariable UUID id) {
        return transfers.submit(id);
    }

    @PostMapping("/transfers/{id}/cancel")
    public TransferService.TransferView cancelTransfer(@PathVariable UUID id, @RequestBody(required = false) Reason b) {
        return transfers.cancel(id, b == null ? null : b.reason());
    }

    // --- depreciation ---

    @GetMapping("/depreciation")
    public List<DepreciationService.RunView> runs() {
        return depreciation.list();
    }

    @GetMapping("/depreciation/{id}")
    public DepreciationService.RunView run(@PathVariable UUID id) {
        return depreciation.get(id);
    }

    record Prepare(String month) {
    }

    @PostMapping("/depreciation")
    public DepreciationService.RunView prepare(@RequestBody Prepare b) {
        return depreciation.prepare(b.month());
    }

    @PostMapping("/depreciation/{id}/submit")
    public DepreciationService.RunView submitRun(@PathVariable UUID id) {
        return depreciation.submit(id);
    }

    @PostMapping("/depreciation/{id}/cancel")
    public DepreciationService.RunView cancelRun(@PathVariable UUID id) {
        return depreciation.cancel(id);
    }

    @GetMapping("/reports/lapsing")
    public DepreciationService.Lapsing lapsing(@RequestParam(required = false) String classCode, @RequestParam(required = false) String orgUnitCode,
            @RequestParam(required = false) UUID custodianId, @RequestParam(required = false) UUID supplierId, @RequestParam(required = false) String location,
            @RequestParam(required = false) UUID dimensionUnitId, @RequestParam(required = false) String dimensionAsOf,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) java.time.LocalDate asOf) {
        return depreciation.lapsing(classCode, orgUnitCode, custodianId, supplierId, location, new ReportingDimensions.By(dimensionUnitId, dimensionAsOf), asOf);
    }

    // --- disposal ---

    @GetMapping("/disposal-modes")
    public List<FaSettings.Mode> modes() {
        return disposals.modes();
    }

    @GetMapping("/disposals")
    public List<DisposalService.DisposalView> disposals(@RequestParam(required = false) String status) {
        return disposals.list(status);
    }

    @PostMapping("/disposals")
    public DisposalService.DisposalView createDisposal(@RequestBody DisposalService.DisposalInput b) {
        return disposals.create(b);
    }

    @PostMapping("/disposals/{id}/submit")
    public DisposalService.DisposalView submitDisposal(@PathVariable UUID id) {
        return disposals.submit(id);
    }

    @PostMapping("/disposals/{id}/cancel")
    public DisposalService.DisposalView cancelDisposal(@PathVariable UUID id, @RequestBody(required = false) Reason b) {
        return disposals.cancel(id, b == null ? null : b.reason());
    }

    // --- reports ---

    @GetMapping("/reports/employee/{id}")
    public FaReports.EmployeeAccountability employee(@PathVariable UUID id,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return reports.employee(id, asOf);
    }

    @GetMapping("/reports/warranty")
    public List<RegisterService.AssetView> warranty(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return reports.underWarranty(asOf);
    }
}

/** Applies workflow outcomes for property documents; a refusal rolls the approval back. */
@Component
class FaWorkflowListener {

    private final RegisterService register;
    private final TransferService transfers;
    private final DepreciationService depreciation;
    private final DisposalService disposals;
    private final PropertyCountService counts;
    private final ImpairmentService impairments;

    FaWorkflowListener(RegisterService register, TransferService transfers, DepreciationService depreciation, DisposalService disposals,
            PropertyCountService counts, ImpairmentService impairments) {
        this.counts = counts;
        this.impairments = impairments;
        this.register = register;
        this.transfers = transfers;
        this.depreciation = depreciation;
        this.disposals = disposals;
    }

    @EventListener
    void on(WorkflowEvents.InstanceCompleted e) {
        switch (e.documentType()) {
            case Fa.CLASS_WORKFLOW -> register.completeClass(e);
            case Fa.REGISTER_WORKFLOW -> register.completeRegistration(e);
            case Fa.TRANSFER_WORKFLOW -> transfers.complete(e);
            case Fa.DEPRECIATION_WORKFLOW -> depreciation.complete(e);
            case Fa.DISPOSAL_WORKFLOW -> disposals.complete(e);
            case Fa.COUNT_WORKFLOW -> counts.complete(e);
            case Fa.IMPAIRMENT_WORKFLOW -> impairments.complete(e);
            default -> {
                // not ours
            }
        }
    }
}
