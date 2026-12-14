package ph.gov.pcso.fas.billing.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.NumberingApi;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/** A credit or debit note on a finalized bill (RMC 5-2021 Annex B item 12), numbered on approval in its own series. */
@Entity
@Table(name = "adjustment_note", schema = "bill")
class AdjustmentNote extends BaseEntity {

    enum Kind { CREDIT, DEBIT }

    enum Status { PENDING, APPROVED, REJECTED }

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false, length = 6)
    private Kind kind;
    @Column(name = "note_no", length = 60)
    private String noteNo;
    @Column(name = "number_allocation_id")
    private UUID numberAllocationId;
    @Column(name = "bill_id", nullable = false, updatable = false)
    private long billId;
    @Column(name = "customer_id", nullable = false, updatable = false)
    private long customerId;
    @Column(name = "note_date", nullable = false, updatable = false)
    private LocalDate noteDate;
    @Column(name = "reason", nullable = false, updatable = false, length = 1000)
    private String reason;
    @Column(name = "net_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal netAmount;
    @Column(name = "tax_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal taxAmount;
    @Column(name = "total", nullable = false, precision = 19, scale = 4)
    private BigDecimal total;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private Status status = Status.PENDING;
    @Column(name = "debit_bill_id")
    private Long debitBillId;
    @Column(name = "journal_id")
    private UUID journalId;
    @Column(name = "decision_reason", length = 1000)
    private String decisionReason;
    @Column(name = "prepared_by", nullable = false, updatable = false)
    private long preparedBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "decided_at")
    private Instant decidedAt;
    @Column(name = "approved_by")
    private Long approvedBy;

    protected AdjustmentNote() {
    }

    AdjustmentNote(Kind kind, long billId, long customerId, LocalDate date, String reason, BigDecimal net, BigDecimal tax, BigDecimal total, long preparedBy,
            Instant now) {
        this.kind = kind;
        this.billId = billId;
        this.customerId = customerId;
        this.noteDate = date;
        this.reason = reason;
        this.netAmount = net;
        this.taxAmount = tax;
        this.total = total;
        this.preparedBy = preparedBy;
        this.createdAt = now;
    }

    void approved(String no, UUID allocation, BigDecimal net, BigDecimal tax, BigDecimal total, UUID journal, Long debitBill, Long approver, Instant now) {
        requirePending();
        this.approvedBy = approver;
        this.noteNo = no;
        this.numberAllocationId = allocation;
        this.netAmount = net;
        this.taxAmount = tax;
        this.total = total;
        this.journalId = journal;
        this.debitBillId = debitBill;
        this.status = Status.APPROVED;
        this.decidedAt = now;
    }

    void rejected(String why, Instant now) {
        requirePending();
        this.status = Status.REJECTED;
        this.decisionReason = why;
        this.decidedAt = now;
    }

    private void requirePending() {
        if (status != Status.PENDING) {
            throw new Errors.Conflict("NOTE_STATUS", "The note is already " + status.name().toLowerCase());
        }
    }

    Kind getKind() {
        return kind;
    }

    Long getApprovedBy() {
        return approvedBy;
    }

    Instant getDecidedAt() {
        return decidedAt;
    }

    Instant getCreatedAtTime() {
        return createdAt;
    }

    String getNoteNo() {
        return noteNo;
    }

    long getBillId() {
        return billId;
    }

    long getCustomerId() {
        return customerId;
    }

    LocalDate getNoteDate() {
        return noteDate;
    }

    String getReason() {
        return reason;
    }

    BigDecimal getNetAmount() {
        return netAmount;
    }

    BigDecimal getTaxAmount() {
        return taxAmount;
    }

    BigDecimal getTotal() {
        return total;
    }

    Status getStatus() {
        return status;
    }

    Long getDebitBillId() {
        return debitBillId;
    }

    UUID getJournalId() {
        return journalId;
    }

    String getDecisionReason() {
        return decisionReason;
    }

    long getPreparedBy() {
        return preparedBy;
    }
}

interface AdjustmentNoteRepository extends JpaRepository<AdjustmentNote, Long> {
    Optional<AdjustmentNote> findByPublicId(UUID id);

    List<AdjustmentNote> findAllByOrderByIdDesc();

    List<AdjustmentNote> findByBillIdAndStatus(long billId, AdjustmentNote.Status status);
}

/**
 * Credit and debit notes (RMC 5-2021 Annex B item 12). A credit note reduces what the customer owes on a bill: on
 * approval it settles part of the bill's open lines, as a payment would, and reverses their revenue and output tax
 * pro rata (Dr revenue, Dr output tax, Cr receivable). A debit note charges more: on approval it issues a new bill linked
 * to the original, at the original's first revenue and tax code, so it is paid and aged like any bill. Notes are
 * numbered on approval in their own series ({@value #CREDIT_SERIES}, {@value #DEBIT_SERIES}).
 */
@Service
class AdjustmentNoteService {

    static final String WORKFLOW = "BILL_NOTE";
    static final String CREDIT_SERIES = "BILL_CREDIT_NOTE";
    static final String DEBIT_SERIES = "BILL_DEBIT_NOTE";

    private final AdjustmentNoteRepository notes;
    private final BillingStatementRepository bills;
    private final CustomerRepository customers;
    private final BillService billService;
    private final BillSettings settings;
    private final OrgDirectory org;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final NumberingApi numbering;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final ph.gov.pcso.fas.shared.security.UserDirectory users;

    AdjustmentNoteService(AdjustmentNoteRepository notes, BillingStatementRepository bills, CustomerRepository customers, BillService billService,
            BillSettings settings, OrgDirectory org, PostingApi posting, AccountDetermination rules, NumberingApi numbering, WorkflowApi workflow,
            AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit, ph.gov.pcso.fas.shared.security.UserDirectory users) {
        this.users = users;
        this.notes = notes;
        this.bills = bills;
        this.customers = customers;
        this.billService = billService;
        this.settings = settings;
        this.org = org;
        this.posting = posting;
        this.rules = rules;
        this.numbering = numbering;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    record NoteInput(String kind, UUID billId, BigDecimal amount, String reason) {
    }

    record NoteView(UUID id, String kind, String noteNo, String billNo, UUID billId, String customerNo, String customerName, String customerTin,
            String customerAddress, LocalDate noteDate, String reason, BigDecimal netAmount, BigDecimal taxAmount, BigDecimal total, String status,
            boolean mine, String debitBillNo, UUID journalId, String decisionReason, String approvedBy, Instant decidedAt) {
    }

    /** Requests a note on a finalized bill; it waits for approval. The amount includes the tax. */
    @Transactional
    public NoteView request(NoteInput in) {
        access.requireAny(Bill.CREATE);
        var kind = parseKind(in.kind());
        if (in.reason() == null || in.reason().isBlank() || in.reason().length() > 1000) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "State why the bill is adjusted (up to 1,000 characters)");
        }
        if (in.amount() == null || in.amount().signum() <= 0 || in.amount().scale() > 2 && in.amount().stripTrailingZeros().scale() > 2) {
            throw new Errors.RuleViolation("AMOUNT_INVALID", "Give the amount of the note, more than zero, in pesos and centavos");
        }
        var b = bills.lockByPublicId(in.billId()).orElseThrow(() -> new Errors.NotFound("Bill"));
        access.requireRecord(Bill.CREATE, b.getOrgUnitId(), b.getFundCode(), "Bill");
        if (b.getBillNo() == null || b.getStatus() == BillingStatement.Status.CANCELLED || b.getStatus() == BillingStatement.Status.CANCEL_PENDING) {
            throw new Errors.RuleViolation("BILL_NOT_ADJUSTABLE", "Only a finalized bill that is not cancelled can be adjusted");
        }
        var amount = in.amount().setScale(2, RoundingMode.HALF_UP);
        if (kind == AdjustmentNote.Kind.CREDIT) {
            var pending = notes.findByBillIdAndStatus(b.getId(), AdjustmentNote.Status.PENDING).stream()
                    .filter(n -> n.getKind() == AdjustmentNote.Kind.CREDIT).map(AdjustmentNote::getTotal).reduce(BigDecimal.ZERO, BigDecimal::add);
            if (amount.compareTo(b.balance().subtract(pending)) > 0) {
                throw new Errors.RuleViolation("CREDIT_TOO_LARGE", "A credit note cannot be more than the bill's open balance of "
                        + b.balance().subtract(pending).setScale(2, RoundingMode.HALF_UP).toPlainString()
                        + (pending.signum() > 0 ? " (after the credit notes waiting for approval)" : ""));
            }
        }
        var tax = b.getTotal().signum() == 0 ? BigDecimal.ZERO : amount.multiply(b.getTaxTotal()).divide(b.getTotal(), 2, RoundingMode.HALF_UP);
        var n = notes.save(new AdjustmentNote(kind, b.getId(), b.getCustomerId(), clock.today(), in.reason().trim(), amount.subtract(tax), tax, amount,
                currentUser.requireId(), clock.now()));
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, n.getPublicId().toString(), (kind == AdjustmentNote.Kind.CREDIT ? "Credit" : "Debit")
                + " note on bill " + b.getBillNo() + " · " + in.reason().trim(), amount, "PHP", b.getFundCode(), b.getOrgUnitId(), Set.of()));
        audit.record(AuditEntry.of(Bill.MODULE, "notes", kind.name() + "_NOTE_REQUESTED").object("AdjustmentNote", n.getPublicId())
                .transactionRef(b.getBillNo()).reason(in.reason().trim()).after(Map.of("amount", amount.toPlainString())).build());
        return view(n);
    }

    /** On the approval's outcome: numbers and posts an approved note, or records the refusal. */
    @Transactional(propagation = Propagation.MANDATORY)
    void complete(UUID id, WorkflowEvents.InstanceCompleted e) {
        var n = notes.findByPublicId(id).orElseThrow();
        if (e.outcome() != WorkflowEvents.Outcome.APPROVED) {
            n.rejected(e.reason(), clock.now());
            audit.record(AuditEntry.of(Bill.MODULE, "notes", n.getKind().name() + "_NOTE_REJECTED").object("AdjustmentNote", n.getPublicId())
                    .reason(e.reason()).build());
            return;
        }
        var b = bills.lockByPublicId(bills.findById(n.getBillId()).orElseThrow().getPublicId()).orElseThrow();
        var unit = org.unit(b.getOrgUnitId()).orElseThrow();
        var customer = customers.findById(b.getCustomerId()).orElseThrow();
        var series = n.getKind() == AdjustmentNote.Kind.CREDIT ? CREDIT_SERIES : DEBIT_SERIES;
        var no = numbering.allocate(series, Map.of("FUND", b.getFundCode(), "ORG_UNIT", unit.code()), n.getNoteDate(), series, n.getPublicId().toString());
        if (n.getKind() == AdjustmentNote.Kind.CREDIT) {
            credit(n, b, unit, customer, no, e.actorUserId());
        } else {
            debit(n, b, customer, no, e.actorUserId());
        }
        audit.record(AuditEntry.of(Bill.MODULE, "notes", n.getKind().name() + "_NOTE_APPROVED").object("AdjustmentNote", no.number())
                .transactionRef(b.getBillNo()).after(Map.of("total", n.getTotal().toPlainString())).build());
    }

    private void credit(AdjustmentNote n, BillingStatement b, OrgDirectory.UnitRef unit, Customer customer, NumberingApi.Allocation no, Long approver) {
        var amount = n.getTotal().min(b.balance());
        if (amount.signum() <= 0) {
            throw new Errors.RuleViolation("BILL_SETTLED", "Bill " + b.getBillNo() + " has no open balance left to credit");
        }
        var open = b.getLines().stream().filter(l -> l.open().signum() > 0).toList();
        var openTotal = open.stream().map(BillingLine::open).reduce(BigDecimal.ZERO, BigDecimal::add);
        var revenue = new TreeMap<String, BigDecimal>();
        var taxes = new TreeMap<String, BigDecimal>();
        var left = amount;
        BigDecimal net = BigDecimal.ZERO, tax = BigDecimal.ZERO;
        for (int i = 0; i < open.size(); i++) {
            var l = open.get(i);
            var share = i == open.size() - 1 ? left : amount.multiply(l.open()).divide(openTotal, 2, RoundingMode.HALF_UP).min(left);
            left = left.subtract(share);
            var lineTax = l.getTotal().signum() == 0 ? BigDecimal.ZERO : share.multiply(l.getTaxAmount()).divide(l.getTotal(), 2, RoundingMode.HALF_UP);
            revenue.merge(l.getRevenueCode(), share.subtract(lineTax), BigDecimal::add);
            if (lineTax.signum() > 0) {
                taxes.merge(l.getTaxCode(), lineTax, BigDecimal::add);
            }
            net = net.add(share.subtract(lineTax));
            tax = tax.add(lineTax);
            l.paid(share);
        }
        b.paid(amount);
        var now = clock.now();
        var d = n.getNoteDate();
        var text = "Credit note " + no.number() + " on bill " + b.getBillNo() + " · " + customer.getName();
        var lines = new ArrayList<PostingApi.Line>();
        revenue.forEach((code, a) -> {
            if (a.signum() > 0) {
                lines.add(new PostingApi.Line(rules.account(Bill.EVENT, "REVENUE", b.getFundCode(), code, d), b.getFundCode(), unit.publicId(), a, null, text,
                        null, null));
            }
        });
        taxes.forEach((code, a) -> lines.add(new PostingApi.Line(rules.account(Bill.EVENT, "OUTPUT_TAX", b.getFundCode(), code, d), b.getFundCode(),
                unit.publicId(), a, null, text + " · " + code, null, null)));
        PostingApi.Foreign foreign = null;
        if (b.getCurrencyCode() != null) {
            // a foreign-currency bill is credited at its own rate: the foreign receivable falls by the same share (TOR 1.14)
            var fc = amount.compareTo(b.balance()) == 0 ? b.fcBalance()
                    : amount.divide(b.getFxRate(), 2, RoundingMode.HALF_UP).min(b.fcBalance());
            if (fc.signum() > 0) {
                foreign = new PostingApi.Foreign(b.getCurrencyCode(), BigDecimal.ZERO, fc, amount.divide(fc, 8, RoundingMode.HALF_UP));
                b.foreignPaid(fc);
            }
        }
        lines.add(new PostingApi.Line(rules.account(Bill.EVENT, "RECEIVABLE", b.getFundCode(), null, d), b.getFundCode(), unit.publicId(), null, amount, text,
                "CUSTOMER", customer.getCustomerNo(), foreign));
        var journal = posting.post(new PostingApi.PostingRequest(Bill.MODULE, "CREDIT_NOTE", no.number(), "APPROVED", "bill-note:" + n.getPublicId(), d,
                clock.today(), false, text + " · " + n.getReason(), lines).approvedBy(n.getPreparedBy(), n.getCreatedAtTime(), approver, now)).journalId();
        n.approved(no.number(), no.id(), net, tax, amount, journal, null, approver, now);
    }

    private void debit(AdjustmentNote n, BillingStatement b, Customer customer, NumberingApi.Allocation no, Long approver) {
        var first = b.getLines().get(0);
        var rate = first.getTaxCode() == null ? null : settings.taxes(n.getNoteDate()).find(first.getTaxCode()).orElse(null);
        var price = rate == null || rate.inclusive() ? n.getTotal() : n.getTotal().divide(BigDecimal.ONE.add(rate.rate()), 2, RoundingMode.HALF_UP);
        var days = ChronoUnit.DAYS.between(b.getBillDate(), b.getDueDate());
        var unitId = org.unit(b.getOrgUnitId()).orElseThrow().publicId();
        var input = new BillService.BillInput(customer.getPublicId(), b.getFundCode(), unitId, n.getNoteDate(), n.getNoteDate().plusDays(Math.max(0, days)),
                "Debit note " + no.number() + " on bill " + b.getBillNo() + ": " + n.getReason(),
                List.of(new BillService.LineInput(first.getKind(), "PRINCIPAL", first.getRevenueCode(), "Debit note " + no.number() + " on bill " + b.getBillNo()
                        + ": " + n.getReason(), BigDecimal.ONE, price, BigDecimal.ZERO, first.getTaxCode())));
        var charge = billService.draftFor(Bill.MODULE, "DEBIT_NOTE:" + no.number(), input);
        billService.finalizeInternal(charge, true);
        n.approved(no.number(), no.id(), charge.getNetTotal(), charge.getTaxTotal(), charge.getTotal(), charge.getJournalId(), charge.getId(), approver,
                clock.now());
    }

    @Transactional(readOnly = true)
    public List<NoteView> list() {
        var visible = access.requireAny(Bill.READ);
        // a note is placed by its bill (Inc 165)
        return notes.findAllByOrderByIdDesc().stream().filter(n -> visible.everything() || bills.findById(n.getBillId())
                .map(b -> visible.allows(b.getOrgUnitId(), b.getFundCode())).orElse(false)).map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public NoteView get(UUID id) {
        access.requireAny(Bill.READ);
        var n = notes.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Credit or debit note"));
        var b = bills.findById(n.getBillId()).orElseThrow();
        access.requireRecord(Bill.READ, b.getOrgUnitId(), b.getFundCode(), "Credit or debit note");
        return view(n);
    }

    NoteView view(AdjustmentNote n) {
        var b = bills.findById(n.getBillId()).orElseThrow();
        var c = customers.findById(n.getCustomerId()).orElseThrow();
        var debitBill = n.getDebitBillId() == null ? null : bills.findById(n.getDebitBillId()).map(BillingStatement::getBillNo).orElse(null);
        return new NoteView(n.getPublicId(), n.getKind().name(), n.getNoteNo(), b.getBillNo(), b.getPublicId(), c.getCustomerNo(), c.getName(), c.getTin(),
                c.getAddress(), n.getNoteDate(), n.getReason(), n.getNetAmount(), n.getTaxAmount(), n.getTotal(), n.getStatus().name(),
                n.getPreparedBy() == currentUser.requireId(), debitBill, n.getJournalId(), n.getDecisionReason(),
                n.getApprovedBy() == null ? null : users.find(n.getApprovedBy()).map(ph.gov.pcso.fas.shared.security.UserDirectory.UserRef::displayName).orElse(null),
                n.getDecidedAt());
    }

    private static AdjustmentNote.Kind parseKind(String kind) {
        try {
            return AdjustmentNote.Kind.valueOf(kind == null ? "" : kind.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new Errors.RuleViolation("KIND_INVALID", "Choose a credit note or a debit note");
        }
    }
}
