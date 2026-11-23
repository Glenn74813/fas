package ph.gov.pcso.fas.accountsreceivable.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Penalties and fees, letters, collection cases and employee receivables (TOR 25.1.11, 25.1.17-19, 25.3, 25.4). */
@RestController
@RequestMapping("/api/v1/ar")
class ArCollectionsController {

    private final PenaltyService penalties;
    private final LetterService letters;
    private final CollectionCaseService cases;
    private final EmployeeAdvanceService employees;

    ArCollectionsController(PenaltyService penalties, LetterService letters, CollectionCaseService cases, EmployeeAdvanceService employees) {
        this.penalties = penalties;
        this.letters = letters;
        this.cases = cases;
        this.employees = employees;
    }

    // --- penalties and fees ---

    @GetMapping("/penalty-rules")
    public List<PenaltyService.RuleView> penaltyRules() {
        return penalties.rules();
    }

    @GetMapping("/penalties/preview")
    public PenaltyService.Assessment preview(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return penalties.preview(asOf);
    }

    record Assess(@DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
    }

    @PostMapping("/penalties/assess")
    public PenaltyService.Assessment assess(@RequestBody Assess b) {
        return penalties.assess(b.asOf());
    }

    @GetMapping("/fees")
    public List<PenaltyService.FeeView> fees() {
        return penalties.fees();
    }

    record FeeRequest(@NotNull UUID agentId, @NotBlank @Size(max = 30) String ruleCode, BigDecimal amount, @NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/fees")
    public PenaltyService.FeeView requestFee(@Valid @RequestBody FeeRequest b) {
        return penalties.requestFee(b.agentId(), b.ruleCode(), b.amount(), b.reason());
    }

    // --- letters ---

    @GetMapping("/letter-templates")
    public List<LetterService.TemplateView> templates() {
        return letters.templates();
    }

    @GetMapping("/letter-batches")
    public List<LetterService.BatchView> batches() {
        return letters.batches();
    }

    @GetMapping("/letter-batches/{id}")
    public LetterService.BatchView batch(@PathVariable UUID id) {
        return letters.batch(id);
    }

    record Dunning(@NotBlank String debtorType, @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
    }

    @PostMapping("/letter-batches/dunning")
    public LetterService.BatchView dunning(@Valid @RequestBody Dunning b) {
        return letters.generateDunning(b.debtorType(), b.asOf());
    }

    @PostMapping("/letter-batches/demand")
    public LetterService.BatchView demand(@RequestBody LetterService.DemandCriteria b) {
        return letters.generateDemand(b);
    }

    @PostMapping("/letter-batches/{id}/submit")
    public LetterService.BatchView submit(@PathVariable UUID id) {
        return letters.submit(id);
    }

    @PostMapping("/letters/{id}/discard")
    public LetterService.LetterView discard(@PathVariable UUID id) {
        return letters.discard(id);
    }

    // --- collection cases ---

    @GetMapping("/collection-cases")
    public List<CollectionCaseService.CaseView> cases() {
        return cases.list();
    }

    @GetMapping("/collection-cases/{id}")
    public CollectionCaseService.CaseView caseDetail(@PathVariable UUID id) {
        return cases.get(id);
    }

    record OpenCase(@NotBlank String debtorType, @NotBlank @Size(max = 30) String debtorCode) {
    }

    @PostMapping("/collection-cases")
    public CollectionCaseService.CaseView open(@Valid @RequestBody OpenCase b) {
        return cases.open(b.debtorType(), b.debtorCode());
    }

    @PostMapping("/collection-cases/{id}/actions")
    public CollectionCaseService.CaseView record(@PathVariable UUID id, @RequestBody CollectionCaseService.ActionInput b) {
        return cases.record(id, b);
    }

    @PostMapping(value = "/collection-actions/{id}/attachment", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public CollectionCaseService.ActionView attach(@PathVariable UUID id, @RequestPart("file") MultipartFile file) throws IOException {
        try (var in = file.getInputStream()) {
            return cases.attach(id, file.getOriginalFilename(), in);
        }
    }

    record Close(@NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/collection-cases/{id}/close")
    public CollectionCaseService.CaseView close(@PathVariable UUID id, @Valid @RequestBody Close b) {
        return cases.close(id, b.reason());
    }

    // --- employee receivables ---

    /** Account statements of employees with overdue unliquidated cash advances (TOR 16.2(a)). */
    @GetMapping("/cash-advances/overdue-statements")
    public List<EmployeeAdvanceService.OverdueStatement> overdueStatements(
            @RequestParam(required = false) @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate asOf,
            @RequestParam(required = false) String office) {
        return employees.overdueStatements(asOf, office);
    }

    @GetMapping("/employees")
    public List<EmployeeAdvanceService.EmployeeView> employees() {
        return employees.employees();
    }

    @GetMapping("/employee-sign-in")
    public EmployeeAdvanceService.SignIn signIn(@RequestParam String upn) {
        return employees.signIn(upn);
    }

    @PostMapping("/employees")
    public EmployeeAdvanceService.EmployeeView createEmployee(@RequestBody EmployeeAdvanceService.EmployeeInput b) {
        return employees.saveEmployee(null, b);
    }

    @PutMapping("/employees/{id}")
    public EmployeeAdvanceService.EmployeeView updateEmployee(@PathVariable UUID id, @RequestBody EmployeeAdvanceService.EmployeeInput b) {
        return employees.saveEmployee(id, b);
    }

    @GetMapping("/employees/{id}/ledger")
    public EmployeeAdvanceService.EmployeeLedger employeeLedger(@PathVariable UUID id) {
        return employees.ledger(id);
    }

    @GetMapping("/cash-advances")
    public List<EmployeeAdvanceService.AdvanceView> advances() {
        return employees.advances();
    }

    @PostMapping("/cash-advances")
    public EmployeeAdvanceService.AdvanceView requestAdvance(@RequestBody EmployeeAdvanceService.AdvanceInput b) {
        return employees.requestAdvance(b);
    }

    @GetMapping("/cash-advances/{id}/liquidations")
    public List<EmployeeAdvanceService.LiquidationView> liquidations(@PathVariable UUID id) {
        return employees.liquidations(id);
    }

    @PostMapping("/cash-advances/{id}/liquidations")
    public EmployeeAdvanceService.LiquidationView liquidate(@PathVariable UUID id, @RequestBody EmployeeAdvanceService.LiquidationInput b) {
        return employees.submitLiquidation(id, b);
    }

    @GetMapping("/cash-advances/schedule")
    public EmployeeAdvanceService.Schedule schedule(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return employees.schedule(asOf);
    }
}
