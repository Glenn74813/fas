package ph.gov.pcso.fas.billing.internal;

import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Recurring bills, penalties, corrections, internal and grouped customers, and statements of account (TOR 16). */
@RestController
@RequestMapping("/api/v1/billing")
class BillingStatementsController {

    private final BillingStatements statements;
    private final BillService bills;

    BillingStatementsController(BillingStatements statements, BillService bills) {
        this.statements = statements;
        this.bills = bills;
    }

    @PostMapping("/customers/internal")
    @ResponseStatus(HttpStatus.CREATED)
    public MasterService.CustomerView internal(@RequestBody BillingStatements.InternalInput body) {
        return statements.internalCustomer(body);
    }

    record Group(UUID parentId) {
    }

    @PutMapping("/customers/{id}/parent")
    public void group(@PathVariable UUID id, @RequestBody Group body) {
        statements.groupAccount(id, body.parentId());
    }

    @GetMapping("/recurring")
    public List<BillingStatements.RecurringView> recurring() {
        return statements.recurringList();
    }

    @PostMapping("/recurring")
    @ResponseStatus(HttpStatus.CREATED)
    public BillingStatements.RecurringView createRecurring(@RequestBody BillingStatements.RecurringInput body) {
        return statements.createRecurring(body);
    }

    record Status(String status) {
    }

    @PostMapping("/recurring/{id}/status")
    public BillingStatements.RecurringView recurringStatus(@PathVariable UUID id, @RequestBody Status body) {
        return statements.setRecurringStatus(id, body.status());
    }

    record AsOf(LocalDate asOf) {
    }

    @PostMapping("/recurring/generate")
    public BillingStatements.Generated generate(@RequestBody(required = false) AsOf body) {
        return statements.generateDue(body == null ? null : body.asOf());
    }

    @GetMapping("/penalties")
    public List<BillingStatements.PenaltyProposal> penalties(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return statements.assessPenalties(asOf);
    }

    record PenaltyBill(BigDecimal amount, @Size(max = 1000) String reason, LocalDate dueDate) {
    }

    @PostMapping("/bills/{id}/penalty")
    @ResponseStatus(HttpStatus.CREATED)
    public BillService.BillView penaltyBill(@PathVariable UUID id, @RequestBody PenaltyBill body) {
        return statements.penaltyBill(id, body.amount(), body.reason(), body.dueDate());
    }

    record Reason(@Size(max = 1000) String reason) {
    }

    @PostMapping("/bills/{id}/correct")
    @ResponseStatus(HttpStatus.CREATED)
    public BillService.BillView correct(@PathVariable UUID id, @RequestBody Reason body) {
        return statements.correct(id, body.reason());
    }

    @GetMapping("/bills/{id}/history")
    public List<BillingStatements.HistoryEntry> history(@PathVariable UUID id) {
        return statements.history(id);
    }

    record Narrative(@Size(max = 4000) String narrative) {
    }

    @PutMapping("/bills/{id}/narrative")
    public BillService.BillView narrative(@PathVariable UUID id, @RequestBody Narrative body) {
        return bills.setNarrative(id, body.narrative());
    }

    @GetMapping("/statements")
    public List<BillingStatements.Statement> statements(@RequestParam(required = false) UUID customerId, @RequestParam(required = false) String customerFrom,
            @RequestParam(required = false) String customerTo, @RequestParam(required = false) UUID orgUnitId,
            @RequestParam(defaultValue = "false") boolean delinquentOnly, @RequestParam(required = false) Integer minDaysOverdue,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @RequestParam(defaultValue = "false") boolean consolidated) {
        return statements.statements(new BillingStatements.StatementQuery(customerId, customerFrom, customerTo, orgUnitId, delinquentOnly, minDaysOverdue, asOf,
                consolidated));
    }
}
