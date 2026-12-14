package ph.gov.pcso.fas.accountspayable.internal;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.ChartApi;
import ph.gov.pcso.fas.accountspayable.DisbursementApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.documents.AttachmentAccessPolicy;
import ph.gov.pcso.fas.documents.AttachmentApi;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.procurement.PurchaseOrderApi;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.OfficeFilter;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.suppliers.SupplierDirectory;
import ph.gov.pcso.fas.systemconfiguration.NumberingApi;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Requests for Payment (TOR 13.1, 13.2, 13.5). An office prepares a request to pay a payee: what it is for, the
 * charges with their amounts as computed (and how they were computed), the supplier's billings and the scanned
 * supporting documents; it may refer to a purchase order, whose lines it can start from. Once the department approves
 * it, an AP clerk prepares the disbursement voucher from it, which then follows the voucher's own approval. If that
 * voucher is cancelled or rejected the request can be vouchered again.
 */
@Service
class PaymentRequestService {

    static final String CREATE = "ap:rfp:create";
    static final String READ = "ap:rfp:read";
    static final String WORKFLOW = "AP_RFP";
    static final String SERIES = "PAYMENT_REQUEST";
    static final String OWNER = "AP_RFP";

    private final JdbcClient jdbc;
    private final VoucherService vouchers;
    private final DisbursementVoucherRepository dvs;
    private final SupplierDirectory suppliers;
    private final OrgDirectory org;
    private final ChartApi chart;
    private final PurchaseOrderApi orders;
    private final NumberingApi numbering;
    private final WorkflowApi workflow;
    private final AttachmentApi attachments;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    private final ph.gov.pcso.fas.systemconfiguration.DataValidation validation;

    private RequestDocuments requestDocuments;

    @org.springframework.beans.factory.annotation.Autowired
    void setRequestDocuments(RequestDocuments requestDocuments) {
        this.requestDocuments = requestDocuments;
    }

    PaymentRequestService(ph.gov.pcso.fas.systemconfiguration.DataValidation validation, JdbcClient jdbc, VoucherService vouchers, DisbursementVoucherRepository dvs, SupplierDirectory suppliers, OrgDirectory org,
            ChartApi chart, PurchaseOrderApi orders, NumberingApi numbering, WorkflowApi workflow, AttachmentApi attachments, AccessGuard access,
            CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.validation = validation;
        this.jdbc = jdbc;
        this.vouchers = vouchers;
        this.dvs = dvs;
        this.suppliers = suppliers;
        this.org = org;
        this.chart = chart;
        this.orders = orders;
        this.numbering = numbering;
        this.workflow = workflow;
        this.attachments = attachments;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    /** {@code computation}: how the encoded amount was arrived at, e.g. "30 days x 1,500.00" (TOR 13.5). */
    record LineInput(String accountCode, String description, String computation, BigDecimal amount) {
    }

    /** {@code receivedDate}: when PCSO received the billing (TOR 13.12), from which it is aged; null = the request date. */
    record BillingInput(String invoiceNo, LocalDate invoiceDate, BigDecimal amount, String description, LocalDate receivedDate) {

        BillingInput(String invoiceNo, LocalDate invoiceDate, BigDecimal amount, String description) {
            this(invoiceNo, invoiceDate, amount, description, null);
        }
    }

    record RequestInput(String fundCode, UUID orgUnitId, UUID supplierId, LocalDate requestDate, String purpose, UUID poId,
            List<LineInput> lines, List<BillingInput> billings) {
    }

    record FileView(UUID id, String fileName, Instant uploadedAt) {
    }

    record RequestView(UUID id, String rfpNo, String fundCode, UUID orgUnitId, String orgUnitCode, UUID supplierId, String supplierCode, String payeeName,
            LocalDate requestDate, String purpose, UUID poId, String poNo, BigDecimal totalAmount, String status, boolean mine, String requestedByName,
            String decisionReason, UUID dvId, String dvNo, String dvStatus, List<LineInput> lines, List<BillingInput> billings, List<FileView> attachments,
            java.time.Instant decidedAt, String journalNo, java.time.Instant postedAt) {
    }

    /** A PO's lines as a starting point for a request (TOR 13.2): the accepted part of each, else what was ordered. */
    record PoSuggestion(UUID poId, String poNo, UUID supplierId, String fundCode, List<LineInput> lines) {
    }

    // --- drafts ---

    @Transactional
    public RequestView create(RequestInput in) {
        access.requireAny(CREATE);
        var v = validate(in);
        access.require(CREATE, AccessGuard.Scope.of(v.unitId, v.fund));
        var id = UUID.randomUUID();
        var now = utc(clock.now());
        jdbc.sql("""
                INSERT INTO ap.payment_request (public_id, fund_code, org_unit_id, supplier_id, request_date, purpose, po_id, po_no, total_amount, status,
                    requested_by, created_at, row_version)
                VALUES (:id, :fund, :unit, :sup, :date, :purpose, :po, :poNo, :total, 'DRAFT', :by, :at, 0)
                """).param("id", id).param("fund", v.fund).param("unit", v.unitId).param("sup", v.supplierId).param("date", v.date)
                .param("purpose", in.purpose().trim()).param("po", in.poId()).param("poNo", v.poNo).param("total", v.total)
                .param("by", currentUser.requireId()).param("at", now).update();
        var rid = internalId(id);
        children(rid, in);
        audit.record(AuditEntry.of(VoucherService.MODULE, "payment-request", "RFP_DRAFTED").object("PaymentRequest", id)
                .after(Map.of("total", v.total.toPlainString(), "payee", v.payee)).build());
        return view(id);
    }

    @Transactional
    public RequestView update(UUID id, RequestInput in) {
        var r = ownDraft(id);
        var v = validate(in);
        access.require(CREATE, AccessGuard.Scope.of(v.unitId, v.fund)); // the office it is moved to too
        jdbc.sql("""
                UPDATE ap.payment_request SET fund_code = :fund, org_unit_id = :unit, supplier_id = :sup, request_date = :date, purpose = :purpose,
                    po_id = :po, po_no = :poNo, total_amount = :total, row_version = row_version + 1 WHERE id = :rid
                """).param("fund", v.fund).param("unit", v.unitId).param("sup", v.supplierId).param("date", v.date).param("purpose", in.purpose().trim())
                .param("po", in.poId()).param("poNo", v.poNo).param("total", v.total).param("rid", r.id).update();
        jdbc.sql("DELETE FROM ap.payment_request_line WHERE request_id = :r").param("r", r.id).update();
        jdbc.sql("DELETE FROM ap.payment_request_billing WHERE request_id = :r").param("r", r.id).update();
        children(r.id, in);
        return view(id);
    }

    @Transactional
    public RequestView cancel(UUID id, String reason) {
        var r = ownDraft(id);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Say why the request is cancelled");
        }
        jdbc.sql("UPDATE ap.payment_request SET status = 'CANCELLED', decision_reason = :why, row_version = row_version + 1 WHERE id = :r")
                .param("why", reason.trim()).param("r", r.id).update();
        if (r.allocation != null) {
            numbering.voidNumber(r.allocation, "Request for Payment cancelled: " + reason.trim());
        }
        audit.record(AuditEntry.of(VoucherService.MODULE, "payment-request", "RFP_CANCELLED").object("PaymentRequest", id).reason(reason).build());
        return view(id);
    }

    @Transactional
    public FileView attach(UUID id, String fileName, InputStream content) throws IOException {
        var r = ownDraft(id);
        if (fileName == null || fileName.isBlank()) {
            throw new Errors.RuleViolation("FILE_REQUIRED", "Choose a file");
        }
        var stored = attachments.store(OWNER, id.toString(), fileName, content);
        var now = clock.now();
        jdbc.sql("""
                INSERT INTO ap.payment_request_attachment (request_id, attachment_id, file_name, uploaded_by, uploaded_at)
                VALUES (:r, :a, :n, :by, :at)""").param("r", r.id).param("a", stored.id()).param("n", stored.fileName())
                .param("by", currentUser.requireId()).param("at", utc(now)).update();
        audit.record(AuditEntry.of(VoucherService.MODULE, "payment-request", "ATTACHMENT_ADDED").object("PaymentRequest", id)
                .after(Map.of("file", stored.fileName(), "sha256", stored.sha256())).build());
        return new FileView(stored.id(), stored.fileName(), now);
    }

    /** Submits the request for the department's approval: it needs the supplier's billings and at least one document. */
    @Transactional
    public RequestView submit(UUID id) {
        var r = ownDraft(id);
        var problems = new ArrayList<DomainException.Violation>();
        var billed = jdbc.sql("SELECT COALESCE(SUM(amount), 0) FROM ap.payment_request_billing WHERE request_id = :r").param("r", r.id)
                .query(BigDecimal.class).single();
        if (billed.signum() == 0) {
            problems.add(new DomainException.Violation("billings", "REQUIRED", "Add the supplier's billing(s): invoice number, date and amount"));
        }
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("INCOMPLETE_REQUEST", "The request is not complete", problems);
        }
        // TOR 13.1 (increment 89): the scanned documents, and every document its kind of claim needs (COA Circular 2012-001)
        requestDocuments.requireComplete(id);
        var unit = org.unit(r.orgUnitId).orElseThrow();
        var number = r.rfpNo;
        var allocation = r.allocation;
        if (number == null) {
            var a = numbering.allocate(SERIES, Map.of("FUND", r.fund, "ORG_UNIT", unit.code()), r.date, "PAYMENT_REQUEST", id.toString());
            number = a.number();
            allocation = a.id();
        }
        var payee = suppliers.findById(r.supplierId).orElseThrow();
        var instance = workflow.start(new WorkflowApi.StartRequest(WORKFLOW, id.toString(), "RFP " + number + " · " + payee.name(), r.total, "PHP",
                r.fund, r.orgUnitId, Set.of()));
        jdbc.sql("""
                UPDATE ap.payment_request SET rfp_no = :no, number_allocation_id = :alloc, status = 'PENDING_APPROVAL', submitted_at = :at,
                    workflow_instance_id = :wf, decision_reason = NULL, row_version = row_version + 1 WHERE id = :r
                """).param("no", number).param("alloc", allocation).param("at", utc(clock.now())).param("wf", instance).param("r", r.id).update();
        audit.record(AuditEntry.of(VoucherService.MODULE, "payment-request", "RFP_SUBMITTED").object("PaymentRequest", number)
                .after(Map.of("total", r.total.toPlainString())).build());
        return view(id);
    }

    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var id = UUID.fromString(e.documentRef());
        var r = load(id).orElseThrow();
        var status = switch (e.outcome()) {
            case APPROVED -> "APPROVED";
            case REJECTED -> "REJECTED";
            case RETURNED, CANCELLED -> "DRAFT"; // back to the requester, keeping its number
        };
        jdbc.sql("""
                UPDATE ap.payment_request SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :why, row_version = row_version + 1
                WHERE id = :r AND status = 'PENDING_APPROVAL'""").param("s", status).param("by", e.actorUserId()).param("at", utc(clock.now()))
                .param("why", e.reason()).param("r", r.id).update();
        if (status.equals("REJECTED") && r.allocation != null) {
            numbering.voidNumber(r.allocation, "Request for Payment rejected: " + e.reason());
        }
        audit.record(AuditEntry.of(VoucherService.MODULE, "payment-request", "RFP_" + e.outcome().name()).object("PaymentRequest", r.rfpNo)
                .reason(e.reason()).build());
    }

    /** The AP clerk prepares the voucher of an approved request: a draft with its charges and billings, to review and submit. */
    @Transactional
    public RequestView prepareVoucher(UUID id, LocalDate dvDate) {
        access.requireAny(VoucherService.CREATE);
        var r = load(id).orElseThrow(() -> new Errors.NotFound("Request for Payment"));
        access.requireRecord(VoucherService.CREATE, r.orgUnitId, r.fund, "Request for Payment");
        if (!r.status.equals("APPROVED")) {
            throw new Errors.Conflict("RFP_STATUS", "Request " + r.rfpNo + " is " + r.status + "; only an approved request without a voucher can be vouchered");
        }
        var lines = lines(r.id).stream().map(l -> new VoucherService.LineInput(l.accountCode(), l.description() == null ? l.computation()
                : l.description() + (l.computation() == null ? "" : " (" + l.computation() + ")"), l.amount())).toList();
        var billings = billings(r.id).stream().map(b -> new VoucherService.BillingInput(b.invoiceNo(), b.invoiceDate(), b.amount(), b.description())).toList();
        var unit = org.unit(r.orgUnitId).orElseThrow();
        var payee = suppliers.findById(r.supplierId).orElseThrow();
        var dv = vouchers.create(new VoucherService.VoucherInput(r.fund, unit.publicId(), payee.publicId(), dvDate,
                truncate("RFP " + r.rfpNo + " · " + r.purpose, 2000), billings, lines));
        var dvId = dvs.findByPublicId(dv.id()).orElseThrow().getId();
        // TOR 13.1, 13.12 (increment 89): the voucher keeps the request's kind of claim and when each billing was received
        jdbc.sql("UPDATE ap.disbursement_voucher SET claim_type = :c WHERE id = :dv").param("c", requestDocuments.claimTypeOf(r.id)).param("dv", dvId).update();
        jdbc.sql("""
                UPDATE b SET received_date = (SELECT TOP 1 rb.received_date FROM ap.payment_request_billing rb
                    WHERE rb.request_id = :r AND rb.invoice_no = b.invoice_no AND rb.invoice_date = b.invoice_date ORDER BY rb.id)
                FROM ap.dv_billing b WHERE b.dv_id = :dv""").param("r", r.id).param("dv", dvId).update();
        jdbc.sql("UPDATE ap.payment_request SET status = 'VOUCHERED', dv_id = :dv, row_version = row_version + 1 WHERE id = :r AND status = 'APPROVED'")
                .param("dv", dvId).param("r", r.id).update();
        audit.record(AuditEntry.of(VoucherService.MODULE, "payment-request", "RFP_VOUCHERED").object("PaymentRequest", r.rfpNo)
                .transactionRef(dv.id().toString()).build());
        return view(id);
    }

    /** A voucher that will not be paid frees its request to be vouchered again. */
    @EventListener
    void on(DisbursementApi.VoucherWithdrawn e) {
        jdbc.sql("""
                UPDATE ap.payment_request SET status = 'APPROVED', dv_id = NULL, row_version = row_version + 1
                WHERE status = 'VOUCHERED' AND dv_id = (SELECT id FROM ap.disbursement_voucher WHERE public_id = :dv)
                """).param("dv", e.dvId()).update();
    }

    // --- queries ---

    @Transactional(readOnly = true)
    public RequestView get(UUID id) {
        var r = load(id).orElseThrow(() -> new Errors.NotFound("Request for Payment"));
        if (!canSee(r)) {
            throw new Errors.NotFound("Request for Payment");
        }
        return view(id);
    }

    /** The requests of the offices of the caller's {@code ap:rfp:read} grants, and the caller's own (Inc 165). */
    @Transactional(readOnly = true)
    public List<RequestView> list(String status) {
        var visible = access.scopeOf(READ);
        if (visible.isEmpty()) {
            access.requireAny(CREATE);
        }
        var f = OfficeFilter.of(visible, "org_unit_id", "fund_code", "sc");
        var st = status == null || status.isBlank() ? null : status.trim().toUpperCase(java.util.Locale.ROOT);
        return jdbc.sql("SELECT public_id FROM ap.payment_request WHERE (requested_by = :me OR " + f.sql() + """
                ) AND (:st IS NULL OR status = :st)
                ORDER BY id DESC OFFSET 0 ROWS FETCH NEXT 500 ROWS ONLY""").params(f.params()).param("me", currentUser.requireId())
                .param("st", st).query(UUID.class).list().stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public PoSuggestion fromPo(UUID poId) {
        access.requireAny(CREATE); // a PO has no office: the request's office is checked when it is saved
        var po = orders.find(poId).orElseThrow(() -> new Errors.NotFound("Purchase order"));
        var supplier = suppliers.findById(po.supplierId()).orElseThrow();
        var lines = po.lines().stream().map(l -> {
            var qty = l.delivered().signum() > 0 ? l.delivered() : l.quantity();
            return new LineInput(l.accountCode(), "PO " + po.poNo() + " line " + l.lineNo() + " · " + truncate(l.description(), 400),
                    qty.stripTrailingZeros().toPlainString() + " " + l.unit() + " x " + l.unitPrice().stripTrailingZeros().toPlainString(),
                    qty.multiply(l.unitPrice()).setScale(2, java.math.RoundingMode.HALF_UP));
        }).toList();
        return new PoSuggestion(po.publicId(), po.poNo(), supplier.publicId(), po.fundCode(), lines);
    }

    // --- internals ---

    private record Loaded(long id, String rfpNo, UUID allocation, String fund, long orgUnitId, long supplierId, LocalDate date, String purpose,
            BigDecimal total, String status, long requestedBy) {
    }

    private record Valid(String fund, long unitId, long supplierId, String payee, LocalDate date, String poNo, BigDecimal total) {
    }

    private Optional<Loaded> load(UUID id) {
        return jdbc.sql("""
                SELECT id, rfp_no, number_allocation_id, fund_code, org_unit_id, supplier_id, request_date, purpose, total_amount, status, requested_by
                FROM ap.payment_request WHERE public_id = :id""").param("id", id)
                .query((rs, n) -> new Loaded(rs.getLong(1), rs.getString(2), rs.getString(3) == null ? null : UUID.fromString(rs.getString(3)),
                        rs.getString(4), rs.getLong(5), rs.getLong(6), rs.getObject(7, LocalDate.class), rs.getString(8), rs.getBigDecimal(9),
                        rs.getString(10), rs.getLong(11)))
                .optional();
    }

    private boolean canSee(Loaded r) {
        var me = ph.gov.pcso.fas.shared.context.RequestContext.current().actorUserId();
        return access.scopeOf(READ).allows(r.orgUnitId, r.fund) || (me != null && me == r.requestedBy);
    }

    private Loaded ownDraft(UUID id) {
        access.requireAny(CREATE);
        var r = load(id).orElseThrow(() -> new Errors.NotFound("Request for Payment"));
        access.requireRecord(CREATE, r.orgUnitId, r.fund, "Request for Payment");
        if (r.requestedBy != currentUser.requireId()) {
            throw new Errors.Forbidden("requester of this Request for Payment");
        }
        if (!r.status.equals("DRAFT")) {
            throw new Errors.Conflict("RFP_STATUS", "Only a draft can be changed; this request is " + r.status);
        }
        return r;
    }

    private long internalId(UUID id) {
        return jdbc.sql("SELECT id FROM ap.payment_request WHERE public_id = :id").param("id", id).query(Long.class).single();
    }

    private Valid validate(RequestInput in) {
        var p = new ArrayList<DomainException.Violation>();
        var date = in.requestDate() == null ? clock.today() : in.requestDate();
        var fund = in.fundCode() == null ? null : in.fundCode().trim().toUpperCase(java.util.Locale.ROOT);
        if (fund == null || !org.fundIsActive(fund)) {
            p.add(v("fundCode", "UNKNOWN_FUND", "Choose an active fund"));
        }
        var unit = in.orgUnitId() == null ? Optional.<OrgDirectory.UnitRef>empty() : org.unitOn(in.orgUnitId(), date);
        if (unit.isEmpty()) {
            p.add(v("orgUnitId", "UNKNOWN_ORG_UNIT", "Choose the requesting office"));
        }
        var supplier = in.supplierId() == null ? Optional.<SupplierDirectory.SupplierRef>empty() : suppliers.find(in.supplierId());
        if (supplier.isEmpty()) {
            p.add(v("supplierId", "UNKNOWN_SUPPLIER", "Choose the payee from the supplier master"));
        } else if (!supplier.get().canTransact()) { // TOR 12.5: on hold may still request; payment is held
            p.add(v("supplierId", "SUPPLIER_NOT_ACTIVE", "Supplier " + supplier.get().code() + " is " + supplier.get().status()));
        }
        if (in.purpose() == null || in.purpose().isBlank() || in.purpose().length() > 2000) {
            p.add(v("purpose", "REQUIRED", "Say what the payment is for (up to 2,000 characters)"));
        }
        String poNo = null;
        if (in.poId() != null) {
            var po = orders.find(in.poId());
            if (po.isEmpty()) {
                p.add(v("poId", "UNKNOWN_PO", "The purchase order does not exist"));
            } else {
                poNo = po.get().poNo();
                if (supplier.isPresent() && po.get().supplierId() != supplier.get().id()) {
                    p.add(v("poId", "PO_OTHER_SUPPLIER", "PO " + poNo + " is with another supplier"));
                }
            }
        }
        var ls = in.lines() == null ? List.<LineInput>of() : in.lines();
        if (ls.isEmpty()) {
            p.add(v("lines", "REQUIRED", "Add what the payment is charged to, with its amount"));
        }
        var total = BigDecimal.ZERO;
        for (int i = 0; i < ls.size(); i++) {
            var l = ls.get(i);
            var account = l.accountCode() == null ? Optional.<ChartApi.AccountRef>empty() : chart.account(l.accountCode().trim(), date);
            if (account.isEmpty() || !account.get().postable() || !account.get().active() || account.get().controlAccount()) {
                p.add(v("lines[" + i + "].accountCode", "INVALID_ACCOUNT", "Line " + (i + 1) + ": an active detail account that is not a control account"));
            }
            if (!centavos(l.amount())) {
                p.add(v("lines[" + i + "].amount", "INVALID_AMOUNT", "Line " + (i + 1) + ": a positive amount in centavos"));
            } else {
                total = total.add(l.amount());
            }
            if (l.computation() != null && l.computation().length() > 500) {
                p.add(v("lines[" + i + "].computation", "TOO_LONG", "Line " + (i + 1) + ": the computation is up to 500 characters"));
            }
        }
        var bs = in.billings() == null ? List.<BillingInput>of() : in.billings();
        var billed = BigDecimal.ZERO;
        for (int i = 0; i < bs.size(); i++) {
            var b = bs.get(i);
            if (b.invoiceNo() == null || b.invoiceNo().isBlank() || b.invoiceDate() == null || !centavos(b.amount())) {
                p.add(v("billings[" + i + "]", "INVALID_BILLING", "Billing " + (i + 1) + ": invoice number, date and a positive amount"));
            } else if (b.receivedDate() != null && (b.receivedDate().isBefore(b.invoiceDate()) || b.receivedDate().isAfter(clock.today()))) {
                p.add(v("billings[" + i + "].receivedDate", "INVALID_RECEIVED_DATE", "Billing " + (i + 1)
                        + ": PCSO received it on or after its invoice date and not after today"));
            } else {
                billed = billed.add(b.amount());
            }
        }
        if (p.isEmpty() && !bs.isEmpty() && billed.compareTo(total) != 0) {
            p.add(v("billings", "BILLINGS_MISMATCH", "Billings total " + billed.toPlainString() + " but charges total " + total.toPlainString()));
        }
        // TOR 1.11, 1.12: the user-defined rules for requests for payment
        p.addAll(validation.check(PaymentRequestValidationTarget.CODE, date, new ph.gov.pcso.fas.systemconfiguration.DataValidation.Subject(ph.gov.pcso.fas.systemconfiguration.DataValidation.values("fund", fund,
                "officeCode", unit.map(OrgDirectory.UnitRef::code).orElse(null), "supplierCode", supplier.map(SupplierDirectory.SupplierRef::code).orElse(null),
                "payee", supplier.map(SupplierDirectory.SupplierRef::name).orElse(null), "requestDate", date, "purpose", in.purpose() == null ? null
                        : in.purpose().trim(), "poNo", poNo, "totalAmount", total), ls.stream().map(l -> ph.gov.pcso.fas.systemconfiguration.DataValidation.values("accountCode", l.accountCode() == null
                                ? null : l.accountCode().trim(), "description", l.description(), "computation", l.computation(), "amount", l.amount())).toList())));
        if (!p.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_REQUEST", "The request has errors", p);
        }
        return new Valid(fund, unit.get().id(), supplier.get().id(), supplier.get().name(), date, poNo, total);
    }

    private void children(long rid, RequestInput in) {
        var date = in.requestDate() == null ? clock.today() : in.requestDate();
        var no = 0;
        for (var l : in.lines()) {
            jdbc.sql("""
                    INSERT INTO ap.payment_request_line (request_id, line_no, account_code, description, computation, amount)
                    VALUES (:r, :n, :a, :d, :c, :amt)""").param("r", rid).param("n", ++no)
                    .param("a", chart.account(l.accountCode().trim(), date).orElseThrow().code()).param("d", blank(l.description()))
                    .param("c", blank(l.computation())).param("amt", l.amount()).update();
        }
        for (var b : in.billings() == null ? List.<BillingInput>of() : in.billings()) {
            jdbc.sql("""
                    INSERT INTO ap.payment_request_billing (request_id, invoice_no, invoice_date, amount, description, received_date)
                    VALUES (:r, :no, :d, :a, :x, :rcv)""")
                    .param("r", rid).param("no", b.invoiceNo().trim()).param("d", b.invoiceDate()).param("a", b.amount()).param("x", blank(b.description()))
                    .param("rcv", b.receivedDate() == null ? date : b.receivedDate()).update();
        }
    }

    private List<LineInput> lines(long rid) {
        return jdbc.sql("SELECT account_code, description, computation, amount FROM ap.payment_request_line WHERE request_id = :r ORDER BY line_no")
                .param("r", rid).query((rs, n) -> new LineInput(rs.getString(1), rs.getString(2), rs.getString(3), rs.getBigDecimal(4).setScale(2))).list();
    }

    private List<BillingInput> billings(long rid) {
        return jdbc.sql("SELECT invoice_no, invoice_date, amount, description, received_date FROM ap.payment_request_billing WHERE request_id = :r ORDER BY id")
                .param("r", rid).query((rs, n) -> new BillingInput(rs.getString(1), rs.getObject(2, LocalDate.class), rs.getBigDecimal(3).setScale(2),
                        rs.getString(4), rs.getObject(5, LocalDate.class))).list();
    }

    private RequestView view(UUID id) {
        return jdbc.sql("""
                SELECT r.id, r.rfp_no, r.fund_code, r.org_unit_id, r.supplier_id, r.request_date, r.purpose, r.po_id, r.po_no, r.total_amount, r.status,
                    r.requested_by, u.display_name, r.decision_reason, dv.public_id, dv.dv_no, dv.status, r.decided_at, dv.journal_id
                FROM ap.payment_request r JOIN iam.fas_user u ON u.id = r.requested_by
                LEFT JOIN ap.disbursement_voucher dv ON dv.id = r.dv_id
                WHERE r.public_id = :id""").param("id", id).query((rs, n) -> {
                    var rid = rs.getLong(1);
                    var unit = org.unit(rs.getLong(4));
                    var supplier = suppliers.findById(rs.getLong(5)).orElseThrow();
                    var me = ph.gov.pcso.fas.shared.context.RequestContext.current().actorUserId();
                    var files = jdbc.sql("SELECT attachment_id, file_name, uploaded_at FROM ap.payment_request_attachment WHERE request_id = :r ORDER BY id")
                            .param("r", rid).query((f, m) -> new FileView(UUID.fromString(f.getString(1)), f.getString(2),
                                    f.getTimestamp(3).toLocalDateTime().toInstant(ZoneOffset.UTC))).list();
                    var decided = rs.getObject(18, java.time.LocalDateTime.class);
                    var posted = vouchers.posted(rs.getString(19) == null ? null : UUID.fromString(rs.getString(19)));
                    return new RequestView(id, rs.getString(2), rs.getString(3), unit.map(OrgDirectory.UnitRef::publicId).orElse(null),
                            unit.map(OrgDirectory.UnitRef::code).orElse(null), supplier.publicId(), supplier.code(), supplier.name(),
                            rs.getObject(6, LocalDate.class), rs.getString(7), rs.getString(8) == null ? null : UUID.fromString(rs.getString(8)), rs.getString(9),
                            rs.getBigDecimal(10).setScale(2), rs.getString(11), me != null && me == rs.getLong(12), rs.getString(13), rs.getString(14),
                            rs.getString(15) == null ? null : UUID.fromString(rs.getString(15)), rs.getString(16), rs.getString(17), lines(rid), billings(rid), files,
                            decided == null ? null : decided.toInstant(ZoneOffset.UTC), posted == null ? null : posted.journalNo(),
                            posted == null ? null : posted.postedAt());
                }).single();
    }

    private static DomainException.Violation v(String field, String code, String message) {
        return new DomainException.Violation(field, code, message);
    }

    private static boolean centavos(BigDecimal a) {
        return a != null && a.signum() > 0 && a.stripTrailingZeros().scale() <= 2;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    private static LocalDateTime utc(Instant i) {
        return LocalDateTime.ofInstant(i, ZoneOffset.UTC);
    }
}

/**
 * Supporting documents of a Request for Payment: its requester and holders of {@code ap:rfp:read}. Reads the request
 * itself: the attachment service needs every policy, so a policy cannot depend on a service that stores attachments.
 */
@Component
class PaymentRequestAttachmentPolicy implements AttachmentAccessPolicy {

    private final JdbcClient jdbc;
    private final AccessGuard access;

    PaymentRequestAttachmentPolicy(JdbcClient jdbc, AccessGuard access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    @Override
    public String ownerType() {
        return PaymentRequestService.OWNER;
    }

    @Override
    public boolean canRead(String ownerRef) {
        var me = ph.gov.pcso.fas.shared.context.RequestContext.current().actorUserId();
        var visible = access.scopeOf(PaymentRequestService.READ);
        try {
            // the requester, or a reader of the request's office and fund (Inc 165)
            return jdbc.sql("SELECT org_unit_id, fund_code, requested_by FROM ap.payment_request WHERE public_id = :id")
                    .param("id", UUID.fromString(ownerRef))
                    .query((rs, n) -> (me != null && me == rs.getLong(3)) || visible.allows(rs.getLong(1), rs.getString(2))).optional().orElse(false);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
