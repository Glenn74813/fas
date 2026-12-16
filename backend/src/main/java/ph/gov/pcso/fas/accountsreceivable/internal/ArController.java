package ph.gov.pcso.fas.accountsreceivable.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/ar")
class ArController {

    private final AgentService agents;
    private final ReceivableService receivables;
    private final RemittanceService remittances;
    private final AllocatedTransferService transfers;
    private final WriteOffService writeOffs;

    ArController(AgentService agents, ReceivableService receivables, RemittanceService remittances, AllocatedTransferService transfers,
            WriteOffService writeOffs) {
        this.agents = agents;
        this.receivables = receivables;
        this.remittances = remittances;
        this.transfers = transfers;
        this.writeOffs = writeOffs;
    }

    // --- agents (TOR 25.2.1, 25.1.14, 19.6) ---

    @GetMapping("/agents")
    public List<AgentService.AgentView> agents(@RequestParam(required = false) String area, @RequestParam(required = false) String region,
            @RequestParam(required = false) String branch, @RequestParam(required = false) String q) {
        return agents.list(area, region, branch, q);
    }

    @GetMapping("/agents/{id}")
    public AgentService.AgentView agent(@PathVariable UUID id) {
        return agents.get(id);
    }

    @PostMapping("/agents")
    public AgentService.AgentView create(@RequestBody AgentService.AgentInput b) {
        return agents.create(b);
    }

    @PutMapping("/agents/{id}")
    public AgentService.AgentView update(@PathVariable UUID id, @RequestBody AgentService.AgentInput b) {
        return agents.update(id, b);
    }

    @GetMapping("/agents/{id}/ledger")
    public ReceivableService.Ledger ledger(@PathVariable UUID id,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return receivables.ledger(id, from, to);
    }

    // --- reports (TOR 25.1.12, 25.1.13, 25.1.15) ---

    @GetMapping("/balance")
    public ReceivableService.Balance balance(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @RequestParam(required = false) java.util.UUID dimensionUnitId, @RequestParam(required = false) String dimensionAsOf) {
        return receivables.balance(asOf, dimensionUnitId, dimensionAsOf);
    }

    @GetMapping("/aging")
    public ReceivableService.Aging aging(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @RequestParam(defaultValue = "") String buckets, @RequestParam(required = false) java.util.UUID dimensionUnitId, @RequestParam(required = false) String dimensionAsOf) {
        var limits = Arrays.stream(buckets.split(",")).map(String::trim).filter(s -> !s.isEmpty()).map(Integer::valueOf).toList();
        return receivables.aging(asOf, limits, dimensionUnitId, dimensionAsOf);
    }

    @GetMapping("/monitoring")
    public List<RemittanceService.MonitoringRow> monitoring(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return remittances.monitoring(date);
    }

    // --- remittances ---

    @GetMapping("/remittances")
    public List<RemittanceService.RemittanceView> remittances(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return remittances.list(from, to);
    }

    /** The rule for short and excess remittances in force on the date (TOR 25.1.6); {@code rule} is null while none is approved. */
    record RuleInForce(RemittanceService.AllocationRuleView rule) {
    }

    @GetMapping("/remittances/rule")
    public RuleInForce remittanceRule(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return new RuleInForce(remittances.ruleInForce(date).orElse(null));
    }

    @GetMapping("/remittances/exceptions")
    public List<RemittanceService.RemittanceView> exceptions() {
        return remittances.exceptions();
    }

    record Assign(@NotBlank @Size(max = 30) String agencyCode, @NotBlank @Size(max = 1000) String note) {
    }

    @PostMapping("/remittances/{id}/assign")
    public RemittanceService.RemittanceView assign(@PathVariable UUID id, @Valid @RequestBody Assign b) {
        return remittances.assign(id, b.agencyCode(), b.note());
    }

    @PostMapping("/remittances/{id}/retry")
    public RemittanceService.RemittanceView retry(@PathVariable UUID id) {
        return remittances.retry(id);
    }

    record Note(@NotBlank @Size(max = 1000) String note) {
    }

    @PostMapping("/remittances/{id}/hold")
    public RemittanceService.RemittanceView hold(@PathVariable UUID id, @Valid @RequestBody Note b) {
        return remittances.hold(id, b.note());
    }

    // --- transfers of allocated collections (TOR 25.1.7) ---

    @GetMapping("/transfers/positions")
    public List<AllocatedTransferService.FundPosition> positions(@RequestParam UUID collectingAccountId) {
        return transfers.positions(collectingAccountId);
    }

    @GetMapping("/transfers")
    public List<AllocatedTransferService.TransferView> transfers() {
        return transfers.list();
    }

    record TransferRequest(@NotNull UUID collectingAccountId, @NotNull UUID fundAccountId, @NotNull BigDecimal amount, LocalDate transferDate,
            @Size(max = 100) String reference) {
    }

    @PostMapping("/transfers")
    public AllocatedTransferService.TransferView requestTransfer(@Valid @RequestBody TransferRequest b) {
        return transfers.request(b.collectingAccountId(), b.fundAccountId(), b.amount(), b.transferDate(), b.reference());
    }

    // --- write-offs (TOR 25.1.20, 25.1.21) ---

    @GetMapping("/write-offs")
    public List<WriteOffService.WriteOffView> writeOffs() {
        return writeOffs.list();
    }

    record WriteOffRequest(@NotNull UUID agentId, @NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/write-offs")
    public WriteOffService.WriteOffView requestWriteOff(@Valid @RequestBody WriteOffRequest b) {
        return writeOffs.request(b.agentId(), b.reason());
    }
}
