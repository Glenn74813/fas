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
    private final AccountStatementMail statementMail;

    BillingStatementsController(BillingStatements statements, BillService bills, AccountStatementMail statementMail) {
        this.statementMail = statementMail;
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

    record Status(String status, @Size(max = 1000) String reason) {
    }

    @PostMapping("/recurring/{id}/status")
    public BillingStatements.RecurringView recurringStatus(@PathVariable UUID id, @RequestBody Status body) {
        return statements.setRecurringStatus(id, body.status(), body.reason());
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

    /** The penalty (none: the computed amount) and the fees of the rule to bill with it (TOR 16.1). */
    record PenaltyBill(BigDecimal amount, @Size(max = 1000) String reason, LocalDate dueDate, List<BillingStatements.PenaltyChargeInput> fees) {
    }

    @PostMapping("/bills/{id}/penalty")
    @ResponseStatus(HttpStatus.CREATED)
    public BillService.BillView penaltyBill(@PathVariable UUID id, @RequestBody PenaltyBill body) {
        return statements.penaltyBill(id, new BillingStatements.PenaltyBillInput(body.amount(), body.reason(), body.dueDate(), body.fees()));
    }

    /** The penalty and fees to resubmit a penalty bill with, as assessed today without that draft (CL-114). */
    @GetMapping("/bills/{id}/penalty/resubmit")
    public BillingStatements.PenaltyProposal resubmitProposal(@PathVariable UUID id) {
        return statements.resubmitProposal(id);
    }

    /** A penalty and fee adjustment not approved (waiting, rejected or withdrawn) raised again with the charges given now (CL-114). */
    @PostMapping("/bills/{id}/penalty/resubmit")
    @ResponseStatus(HttpStatus.CREATED)
    public BillService.BillView resubmitPenalty(@PathVariable UUID id, @RequestBody PenaltyBill body) {
        return statements.resubmitPenalty(id, new BillingStatements.PenaltyBillInput(body.amount(), body.reason(), body.dueDate(), body.fees()));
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

    record Narrative(@Size(max = BillService.NARRATIVE_MAX) String narrative) {
    }

    @PutMapping("/bills/{id}/narrative")
    public BillService.BillView narrative(@PathVariable UUID id, @RequestBody Narrative body) {
        return bills.setNarrative(id, body.narrative());
    }

    /**
     * Statements of account (TOR 16.2, 16.3) for a period ({@code from}, default the first of the as-of month, to
     * {@code asOf}): one customer, a range of customer numbers, a department ({@code departmentId}: its internal
     * customers and the bills its offices raised), one billing office ({@code orgUnitId}), delinquent only; consolidated
     * puts each customer's accounts in its statement.
     */
    @GetMapping("/statements")
    public List<AccountStatements.Statement> statements(@RequestParam(required = false) UUID customerId, @RequestParam(required = false) String customerFrom,
            @RequestParam(required = false) String customerTo, @RequestParam(required = false) UUID orgUnitId,
            @RequestParam(required = false) UUID departmentId, @RequestParam(required = false) String departmentScope,
            @RequestParam(defaultValue = "false") boolean delinquentOnly, @RequestParam(required = false) Integer minDaysOverdue,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @RequestParam(defaultValue = "false") boolean consolidated) {
        return statements.statements(new AccountStatements.Query(customerId, customerFrom, customerTo, orgUnitId, departmentId, delinquentOnly, minDaysOverdue,
                from, asOf, consolidated, departmentScope));
    }

    /**
     * The statements of a selection e-mailed to the customers (the same parameters as GET /statements); {@code email}
     * only with one customer, to send to an address other than the one on record.
     */
    record StatementMailRequest(UUID customerId, String customerFrom, String customerTo, UUID orgUnitId, UUID departmentId, String departmentScope,
            boolean delinquentOnly, Integer minDaysOverdue, LocalDate from, LocalDate asOf, boolean consolidated, @Size(max = 254) String email) {
    }

    @PostMapping("/statements/email")
    public AccountStatementMail.MailRun emailStatements(@RequestBody StatementMailRequest b) {
        return statementMail.send(new AccountStatements.Query(b.customerId(), b.customerFrom(), b.customerTo(), b.orgUnitId(), b.departmentId(),
                b.delinquentOnly(), b.minDaysOverdue(), b.from(), b.asOf(), b.consolidated(), b.departmentScope()), b.email());
    }

    /** The statements e-mailed, newest first (the last 200), for one customer or all. */
    @GetMapping("/statements/emails")
    public List<AccountStatementMail.SentMail> emailedStatements(@RequestParam(required = false) UUID customerId) {
        return statementMail.sent(customerId);
    }
}
