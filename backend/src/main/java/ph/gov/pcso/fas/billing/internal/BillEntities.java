package ph.gov.pcso.fas.billing.internal;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.LockModeType;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;

/** Billing and e-invoicing (bill schema, V4_5). */
final class BillEntities {
    private BillEntities() {
    }
}

@Entity
@Table(name = "customer", schema = "bill")
class Customer extends BaseEntity {
    @Column(name = "customer_no", nullable = false, updatable = false, length = 30)
    private String customerNo;
    @Column(name = "name", nullable = false, length = 300)
    private String name;
    @Column(name = "tin", length = 20)
    private String tin;
    @Column(name = "address", length = 500)
    private String address;
    @Column(name = "email", length = 200)
    private String email;
    @Column(name = "phone", length = 50)
    private String phone;
    @Column(name = "customer_type", nullable = false, length = 12)
    private String customerType;
    @Column(name = "org_unit_id")
    private Long orgUnitId;
    @Column(name = "parent_id")
    private Long parentId;
    @Column(name = "collection_instructions", length = 4000)
    private String collectionInstructions;
    @Column(name = "status", nullable = false, length = 10)
    private String status = "ACTIVE";
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Customer() {
    }

    Customer(String customerNo, Instant now) {
        this.customerNo = customerNo;
        this.createdAt = now;
        this.updatedAt = now;
    }

    void edit(String name, String tin, String address, String email, String phone, String type, boolean active, Instant now) {
        this.name = name;
        this.tin = tin;
        this.address = address;
        this.email = email;
        this.phone = phone;
        this.customerType = type;
        this.status = active ? "ACTIVE" : "INACTIVE";
        this.updatedAt = now;
    }

    boolean active() {
        return "ACTIVE".equals(status);
    }

    String getCustomerNo() {
        return customerNo;
    }

    String getName() {
        return name;
    }

    String getTin() {
        return tin;
    }

    String getAddress() {
        return address;
    }

    String getEmail() {
        return email;
    }

    String getPhone() {
        return phone;
    }

    /** A PCSO office billed as an internal customer (TOR 16.1). */
    void internal(long orgUnitId) {
        this.orgUnitId = orgUnitId;
    }

    /** An account consolidated under a parent customer (TOR 16.3); null detaches it. */
    void groupUnder(Long parentId) {
        this.parentId = parentId;
    }

    Long getOrgUnitId() {
        return orgUnitId;
    }

    /** The customer's own collection instructions (TOR 16.5): where and how this customer pays; printed on its bills unless the bill gives its own. */
    void collectionInstructions(String text) {
        this.collectionInstructions = text;
    }

    String getCollectionInstructions() {
        return collectionInstructions;
    }

    Long getParentId() {
        return parentId;
    }

    String getCustomerType() {
        return customerType;
    }

    String getStatus() {
        return status;
    }
}

/**
 * A version of the layout for bills, e-invoices or e-receipts (TOR 26.2.2, 26.3.2, 1.22): numbered per kind, used once
 * approved from its effective date. SUPERSEDED is a version replaced before increment 74; RETIRED is a scheduled
 * version withdrawn before it took effect.
 */
@Entity
@Table(name = "template", schema = "bill")
class Template extends BaseEntity {

    enum Kind { BILL, E_INVOICE, E_RECEIPT }

    enum Status { PENDING, APPROVED, SUPERSEDED, REJECTED, RETIRED }

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false, length = 10)
    private Kind kind;
    @Column(name = "name", nullable = false, length = 200)
    private String name;
    @Column(name = "layout", nullable = false)
    private String layout;
    @Column(name = "logo_attachment_id")
    private UUID logoAttachmentId;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private Status status = Status.PENDING;
    @Column(name = "requested_by", nullable = false, updatable = false)
    private long requestedBy;
    @Column(name = "decided_by")
    private Long decidedBy;
    @Column(name = "decided_at")
    private Instant decidedAt;
    @Column(name = "decision_reason", length = 1000)
    private String decisionReason;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "version_no", nullable = false, updatable = false)
    private int versionNo;
    @Column(name = "effective_from")
    private LocalDate effectiveFrom;
    @Column(name = "change_note", length = 1000, updatable = false)
    private String changeNote;
    @Column(name = "restored_from_version", updatable = false)
    private Integer restoredFromVersion;
    @Column(name = "retired_by")
    private Long retiredBy;
    @Column(name = "retired_at")
    private Instant retiredAt;
    @Column(name = "retire_reason", length = 500)
    private String retireReason;

    protected Template() {
    }

    Template(Kind kind, String name, String layout, long requestedBy, Instant now) {
        this(kind, 1, name, layout, requestedBy, now, null, null, null);
    }

    /** @param effectiveFrom the date asked for; none means "on approval" */
    Template(Kind kind, int versionNo, String name, String layout, long requestedBy, Instant now, LocalDate effectiveFrom, String changeNote,
            Integer restoredFromVersion) {
        this.kind = kind;
        this.versionNo = versionNo;
        this.name = name;
        this.layout = layout;
        this.requestedBy = requestedBy;
        this.createdAt = now;
        this.effectiveFrom = effectiveFrom;
        this.changeNote = changeNote;
        this.restoredFromVersion = restoredFromVersion;
    }

    void logo(UUID attachmentId) {
        if (status != Status.PENDING) {
            throw new Errors.Conflict("TEMPLATE_STATUS", "Only a template awaiting approval can change");
        }
        logoAttachmentId = attachmentId;
    }

    /** Approval takes effect on the date asked for, or on {@code today} when that date has passed or none was asked. */
    void decided(boolean approved, Long by, String reason, Instant now, LocalDate today) {
        if (status != Status.PENDING) {
            throw new Errors.Conflict("TEMPLATE_STATUS", "Template " + name + " is " + status);
        }
        status = approved ? Status.APPROVED : Status.REJECTED;
        decidedBy = by;
        decidedAt = now;
        decisionReason = reason;
        if (approved && (effectiveFrom == null || effectiveFrom.isBefore(today))) {
            effectiveFrom = today;
        }
    }

    /** Withdraws a scheduled version before it takes effect. */
    void retire(long by, String reason, Instant now, LocalDate today) {
        if (status != Status.APPROVED || !effectiveFrom.isAfter(today)) {
            throw new Errors.RuleViolation("NOT_SCHEDULED", "Only an approved version that has not yet taken effect can be retired");
        }
        status = Status.RETIRED;
        retiredBy = by;
        retiredAt = now;
        retireReason = reason;
    }

    int getVersionNo() {
        return versionNo;
    }

    LocalDate getEffectiveFrom() {
        return effectiveFrom;
    }

    String getChangeNote() {
        return changeNote;
    }

    Integer getRestoredFromVersion() {
        return restoredFromVersion;
    }

    Long getRetiredBy() {
        return retiredBy;
    }

    Instant getRetiredAt() {
        return retiredAt;
    }

    String getRetireReason() {
        return retireReason;
    }

    Long getDecidedBy() {
        return decidedBy;
    }

    Instant getDecidedAt() {
        return decidedAt;
    }

    Instant getCreatedAt() {
        return createdAt;
    }

    Kind getKind() {
        return kind;
    }

    String getName() {
        return name;
    }

    String getLayout() {
        return layout;
    }

    UUID getLogoAttachmentId() {
        return logoAttachmentId;
    }

    Status getStatus() {
        return status;
    }

    long getRequestedBy() {
        return requestedBy;
    }

    String getDecisionReason() {
        return decisionReason;
    }
}

/** A billing statement (e-bill) (TOR 26.2.1). */
@Entity
@Table(name = "billing_statement", schema = "bill")
class BillingStatement extends BaseEntity {

    enum Status { DRAFT, FINALIZED, SENT, PARTIALLY_PAID, PAID, CANCEL_PENDING, CANCELLED }

    @Column(name = "bill_no", length = 60)
    private String billNo;
    @Column(name = "number_allocation_id")
    private UUID numberAllocationId;
    @Column(name = "customer_id", nullable = false)
    private long customerId;
    @Column(name = "fund_code", nullable = false, length = 30)
    private String fundCode;
    @Column(name = "org_unit_id", nullable = false)
    private long orgUnitId;
    @Column(name = "bill_date", nullable = false)
    private LocalDate billDate;
    @Column(name = "due_date", nullable = false)
    private LocalDate dueDate;
    @Column(name = "particulars", nullable = false, length = 1000)
    private String particulars;
    @Column(name = "narrative")
    private String narrative;
    @Column(name = "collection_instructions", length = 4000)
    private String collectionInstructions;
    @Column(name = "content_template_id")
    private Long contentTemplateId;
    @Column(name = "revision_no", nullable = false)
    private int revisionNo;
    @Column(name = "replaces_bill_id", updatable = false)
    private Long replacesBillId;
    @Column(name = "penalty_of_bill_id", updatable = false)
    private Long penaltyOfBillId;
    @Column(name = "recurring_id", updatable = false)
    private Long recurringId;
    @Column(name = "template_id")
    private Long templateId;
    @Column(name = "source_module", updatable = false, length = 40)
    private String sourceModule;
    @Column(name = "source_ref", updatable = false, length = 100)
    private String sourceRef;
    @Column(name = "net_total", nullable = false, precision = 19, scale = 4)
    private BigDecimal netTotal = BigDecimal.ZERO;
    @Column(name = "discount_total", nullable = false, precision = 19, scale = 4)
    private BigDecimal discountTotal = BigDecimal.ZERO;
    @Column(name = "tax_total", nullable = false, precision = 19, scale = 4)
    private BigDecimal taxTotal = BigDecimal.ZERO;
    @Column(name = "total", nullable = false, precision = 19, scale = 4)
    private BigDecimal total = BigDecimal.ZERO;
    @Column(name = "paid", nullable = false, precision = 19, scale = 4)
    private BigDecimal paid = BigDecimal.ZERO;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private Status status = Status.DRAFT;
    @Column(name = "tax_version_id")
    private UUID taxVersionId;
    @Column(name = "journal_id")
    private UUID journalId;
    @Column(name = "cancel_journal_id")
    private UUID cancelJournalId;
    @Column(name = "cancel_reason", length = 1000)
    private String cancelReason;
    @Column(name = "sent_to", length = 200)
    private String sentTo;
    @Column(name = "sent_at")
    private Instant sentAt;
    @Column(name = "last_reminded_on")
    private LocalDate lastRemindedOn;
    @Column(name = "prepared_by", nullable = false, updatable = false)
    private long preparedBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "finalized_at")
    private Instant finalizedAt;
    @Column(name = "currency_code", length = 3)
    private String currencyCode;
    @Column(name = "fx_rate", precision = 19, scale = 8)
    private BigDecimal fxRate;
    @Column(name = "fx_rate_date")
    private LocalDate fxRateDate;
    @Column(name = "fx_rate_reason", length = 500)
    private String fxRateReason;
    @Column(name = "fc_total", precision = 19, scale = 4)
    private BigDecimal fcTotal;
    @Column(name = "fc_paid", precision = 19, scale = 4)
    private BigDecimal fcPaid;

    /** A bill in a foreign currency (TOR 1.14): the line amounts in pesos were translated at {@code rate}; null for pesos. */
    void foreign(String currency, BigDecimal rate, LocalDate rateDate, String reason, BigDecimal total) {
        require(Status.DRAFT);
        currencyCode = currency;
        fxRate = currency == null ? null : rate;
        fxRateDate = currency == null ? null : rateDate;
        fxRateReason = currency == null ? null : reason;
        fcTotal = currency == null ? null : total;
        fcPaid = currency == null ? null : BigDecimal.ZERO;
    }

    /** Foreign amount collected on this bill (negative when a payment is voided). */
    void foreignPaid(BigDecimal amount) {
        fcPaid = fcPaid.add(amount);
    }

    String getCurrencyCode() {
        return currencyCode == null ? null : currencyCode.trim();
    }

    BigDecimal getFxRate() {
        return fxRate;
    }

    LocalDate getFxRateDate() {
        return fxRateDate;
    }

    String getFxRateReason() {
        return fxRateReason;
    }

    BigDecimal getFcTotal() {
        return fcTotal;
    }

    BigDecimal getFcPaid() {
        return fcPaid;
    }

    BigDecimal fcBalance() {
        return fcTotal == null ? null : fcTotal.subtract(fcPaid);
    }

    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @JoinColumn(name = "bill_id", nullable = false, updatable = false)
    @OrderBy("lineNo")
    private List<BillingLine> lines = new ArrayList<>();

    protected BillingStatement() {
    }

    BillingStatement(String sourceModule, String sourceRef, long preparedBy, Instant now) {
        this.sourceModule = sourceModule;
        this.sourceRef = sourceRef;
        this.preparedBy = preparedBy;
        this.createdAt = now;
    }

    void edit(long customerId, String fundCode, long orgUnitId, LocalDate billDate, LocalDate dueDate, String particulars, List<BillingLine> lines,
            UUID taxVersionId) {
        require(Status.DRAFT);
        this.customerId = customerId;
        this.fundCode = fundCode;
        this.orgUnitId = orgUnitId;
        this.billDate = billDate;
        this.dueDate = dueDate;
        this.particulars = particulars;
        this.lines.clear();
        this.lines.addAll(lines);
        this.taxVersionId = taxVersionId;
        this.netTotal = lines.stream().map(BillingLine::getNetAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        this.discountTotal = lines.stream().map(BillingLine::getDiscount).reduce(BigDecimal.ZERO, BigDecimal::add);
        this.taxTotal = lines.stream().map(BillingLine::getTaxAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        this.total = lines.stream().map(BillingLine::getTotal).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    void finalized(String no, UUID allocation, long templateId, UUID journal, Instant now) {
        require(Status.DRAFT);
        billNo = no;
        numberAllocationId = allocation;
        this.templateId = templateId;
        journalId = journal;
        finalizedAt = now;
        status = Status.FINALIZED;
    }

    void sent(String to, Instant now) {
        if (status == Status.DRAFT || status == Status.CANCEL_PENDING || status == Status.CANCELLED) {
            throw new Errors.Conflict("BILL_STATUS", "Bill " + billNo + " is " + status + "; only a finalized bill can be sent");
        }
        sentTo = to;
        sentAt = now;
        if (status == Status.FINALIZED) {
            status = Status.SENT;
        }
    }

    /** A payment applied (or withdrawn, negative) to this bill. */
    void paid(BigDecimal amount) {
        paid = paid.add(amount);
        if (paid.signum() == 0) {
            status = sentAt == null ? Status.FINALIZED : Status.SENT;
        } else {
            status = paid.compareTo(total) >= 0 ? Status.PAID : Status.PARTIALLY_PAID;
        }
    }

    void cancelRequested(String reason) {
        if (status != Status.FINALIZED && status != Status.SENT) {
            throw new Errors.Conflict("BILL_STATUS", "Bill " + billNo + " is " + status + "; only an unpaid, finalized bill can be cancelled");
        }
        cancelReason = reason;
        status = Status.CANCEL_PENDING;
    }

    void cancelDecided(boolean approved, UUID reversal) {
        require(Status.CANCEL_PENDING);
        if (approved) {
            cancelJournalId = reversal;
            status = Status.CANCELLED;
        } else {
            status = sentAt == null ? Status.FINALIZED : Status.SENT;
        }
    }

    void cancelDraft(String reason) {
        require(Status.DRAFT);
        cancelReason = reason;
        status = Status.CANCELLED;
    }

    void reminded(LocalDate on) {
        lastRemindedOn = on;
    }

    BigDecimal balance() {
        return total.subtract(paid);
    }

    boolean open() {
        return status == Status.FINALIZED || status == Status.SENT || status == Status.PARTIALLY_PAID;
    }

    private void require(Status s) {
        if (status != s) {
            throw new Errors.Conflict("BILL_STATUS", (billNo == null ? "The draft bill" : "Bill " + billNo) + " is " + status + ", expected " + s);
        }
    }

    String getBillNo() {
        return billNo;
    }

    UUID getNumberAllocationId() {
        return numberAllocationId;
    }

    long getCustomerId() {
        return customerId;
    }

    String getFundCode() {
        return fundCode;
    }

    long getOrgUnitId() {
        return orgUnitId;
    }

    LocalDate getBillDate() {
        return billDate;
    }

    LocalDate getDueDate() {
        return dueDate;
    }

    /** The long description of the services billed (TOR 16.5); drafts only. */
    void narrative(String text) {
        require(Status.DRAFT);
        this.narrative = text;
    }

    /** Links set when the bill is drafted: a correction of a cancelled bill, a penalty on an overdue one, or a recurring schedule. */
    void origin(Long replacesBillId, Long penaltyOfBillId, Long recurringId) {
        require(Status.DRAFT);
        this.replacesBillId = replacesBillId;
        this.penaltyOfBillId = penaltyOfBillId;
        this.recurringId = recurringId;
    }

    String getNarrative() {
        return narrative;
    }

    /** Where and how to pay (TOR 16.5); drafts only (a finalized bill's wording changes by {@link #revise}). */
    void collectionInstructions(String text) {
        require(Status.DRAFT);
        this.collectionInstructions = text;
    }

    String getCollectionInstructions() {
        return collectionInstructions;
    }

    /** The saved bill template (bill.content_template) the draft was made from (TOR 16.1). */
    void contentTemplate(Long id) {
        require(Status.DRAFT);
        this.contentTemplateId = id;
    }

    Long getContentTemplateId() {
        return contentTemplateId;
    }

    int getRevisionNo() {
        return revisionNo;
    }

    /**
     * Revises the wording of an issued bill (TOR 16.4): particulars, narrative and collection instructions; the amounts,
     * dates and customer stay. Returns the new revision number.
     */
    int revise(String particulars, String narrative, String collectionInstructions) {
        if (status == Status.DRAFT || status == Status.CANCELLED || status == Status.CANCEL_PENDING) {
            throw new ph.gov.pcso.fas.shared.error.Errors.Conflict("NOT_REVISABLE", "Only an issued bill that is not cancelled is revised; this one is " + status);
        }
        this.particulars = particulars;
        this.narrative = narrative;
        this.collectionInstructions = collectionInstructions;
        return ++revisionNo;
    }

    Long getReplacesBillId() {
        return replacesBillId;
    }

    Long getPenaltyOfBillId() {
        return penaltyOfBillId;
    }

    Long getRecurringId() {
        return recurringId;
    }

    String getParticulars() {
        return particulars;
    }

    Long getTemplateId() {
        return templateId;
    }

    String getSourceModule() {
        return sourceModule;
    }

    String getSourceRef() {
        return sourceRef;
    }

    BigDecimal getNetTotal() {
        return netTotal;
    }

    BigDecimal getDiscountTotal() {
        return discountTotal;
    }

    BigDecimal getTaxTotal() {
        return taxTotal;
    }

    BigDecimal getTotal() {
        return total;
    }

    BigDecimal getPaid() {
        return paid;
    }

    Status getStatus() {
        return status;
    }

    UUID getJournalId() {
        return journalId;
    }

    String getCancelReason() {
        return cancelReason;
    }

    String getSentTo() {
        return sentTo;
    }

    Instant getSentAt() {
        return sentAt;
    }

    LocalDate getLastRemindedOn() {
        return lastRemindedOn;
    }

    long getPreparedBy() {
        return preparedBy;
    }

    Instant getCreatedAt() {
        return createdAt;
    }

    List<BillingLine> getLines() {
        return lines;
    }

    Instant getFinalizedAt() {
        return finalizedAt;
    }
}

@Entity
@Table(name = "billing_line", schema = "bill")
class BillingLine {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "line_no", nullable = false)
    private int lineNo;
    @Column(name = "kind", nullable = false, length = 8)
    private String kind;
    @Column(name = "component", nullable = false, length = 10)
    private String component;
    @Column(name = "revenue_code", nullable = false, length = 30)
    private String revenueCode;
    @Column(name = "description", nullable = false, length = 1000)
    private String description;
    @Column(name = "quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal quantity;
    @Column(name = "unit_price", nullable = false, precision = 19, scale = 4)
    private BigDecimal unitPrice;
    @Column(name = "discount", nullable = false, precision = 19, scale = 4)
    private BigDecimal discount;
    @Column(name = "tax_code", length = 30)
    private String taxCode;
    @Column(name = "tax_rate", precision = 9, scale = 6)
    private BigDecimal taxRate;
    @Column(name = "net_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal netAmount;
    @Column(name = "tax_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal taxAmount;
    @Column(name = "total", nullable = false, precision = 19, scale = 4)
    private BigDecimal total;
    @Column(name = "paid", nullable = false, precision = 19, scale = 4)
    private BigDecimal paid = BigDecimal.ZERO;
    @Column(name = "fc_unit_price", precision = 19, scale = 4)
    private BigDecimal fcUnitPrice;
    @Column(name = "fc_discount", precision = 19, scale = 4)
    private BigDecimal fcDiscount;
    @Column(name = "fc_total", precision = 19, scale = 4)
    private BigDecimal fcTotal;

    protected BillingLine() {
    }

    /** The line as billed in the bill's foreign currency (TOR 1.14). */
    BillingLine foreign(BigDecimal unitPrice, BigDecimal discount, BigDecimal total) {
        fcUnitPrice = unitPrice;
        fcDiscount = discount;
        fcTotal = total;
        return this;
    }

    BigDecimal getFcUnitPrice() {
        return fcUnitPrice;
    }

    BigDecimal getFcDiscount() {
        return fcDiscount;
    }

    BigDecimal getFcTotal() {
        return fcTotal;
    }

    BillingLine(int lineNo, String kind, String component, String revenueCode, String description, BigDecimal quantity, BigDecimal unitPrice,
            BigDecimal discount, BillRules.Tax tax, BillRules.LineAmounts amounts) {
        this.lineNo = lineNo;
        this.kind = kind;
        this.component = component;
        this.revenueCode = revenueCode;
        this.description = description;
        this.quantity = quantity;
        this.unitPrice = unitPrice;
        this.discount = discount;
        this.taxCode = tax == null ? null : tax.code();
        this.taxRate = tax == null ? null : tax.rate();
        this.netAmount = amounts.net();
        this.taxAmount = amounts.tax();
        this.total = amounts.total();
    }

    void paid(BigDecimal amount) {
        paid = paid.add(amount);
    }

    BigDecimal open() {
        return total.subtract(paid);
    }

    Long getId() {
        return id;
    }

    int getLineNo() {
        return lineNo;
    }

    String getKind() {
        return kind;
    }

    String getComponent() {
        return component;
    }

    String getRevenueCode() {
        return revenueCode;
    }

    String getDescription() {
        return description;
    }

    BigDecimal getQuantity() {
        return quantity;
    }

    BigDecimal getUnitPrice() {
        return unitPrice;
    }

    BigDecimal getDiscount() {
        return discount;
    }

    String getTaxCode() {
        return taxCode;
    }

    BigDecimal getTaxRate() {
        return taxRate;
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

    BigDecimal getPaid() {
        return paid;
    }
}

/** A customer's payment, applied to charges (TOR 26.1, 26.7.1). */
@Entity
@Table(name = "payment", schema = "bill")
class Payment extends BaseEntity {

    enum Status { RECORDED, VOID_PENDING, VOIDED }

    @Column(name = "customer_id", nullable = false, updatable = false)
    private long customerId;
    @Column(name = "fund_code", nullable = false, updatable = false, length = 30)
    private String fundCode;
    @Column(name = "org_unit_id", nullable = false, updatable = false)
    private long orgUnitId;
    @Column(name = "void_reason", length = 1000)
    private String voidReason;
    @Column(name = "payment_date", nullable = false, updatable = false)
    private LocalDate paymentDate;
    @Column(name = "method", nullable = false, updatable = false, length = 16)
    private String method;
    @Column(name = "reference_no", updatable = false, length = 100)
    private String referenceNo;
    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Column(name = "unapplied", nullable = false, precision = 19, scale = 4)
    private BigDecimal unapplied;
    @Column(name = "priority", nullable = false, updatable = false, length = 100)
    private String priority;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 12)
    private Status status = Status.RECORDED;
    @Column(name = "journal_id")
    private UUID journalId;
    @Column(name = "void_journal_id")
    private UUID voidJournalId;
    @Column(name = "prepared_by", nullable = false, updatable = false)
    private long preparedBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "currency_code", updatable = false, length = 3)
    private String currencyCode;
    @Column(name = "fc_amount", updatable = false, precision = 19, scale = 4)
    private BigDecimal fcAmount;
    @Column(name = "fx_rate", updatable = false, precision = 19, scale = 8)
    private BigDecimal fxRate;
    @Column(name = "fx_rate_reason", updatable = false, length = 500)
    private String fxRateReason;
    @Column(name = "realized_fx", precision = 19, scale = 4)
    private BigDecimal realizedFx;

    /** A payment received in a foreign currency (TOR 1.14): {@code amount} is its peso equivalent at {@code rate}. */
    Payment foreign(String currency, BigDecimal foreignAmount, BigDecimal rate, String reason) {
        currencyCode = currency;
        fcAmount = foreignAmount;
        fxRate = rate;
        fxRateReason = reason;
        return this;
    }

    void realized(BigDecimal amount) {
        realizedFx = amount;
    }

    String getCurrencyCode() {
        return currencyCode == null ? null : currencyCode.trim();
    }

    BigDecimal getFcAmount() {
        return fcAmount;
    }

    BigDecimal getFxRate() {
        return fxRate;
    }

    String getFxRateReason() {
        return fxRateReason;
    }

    BigDecimal getRealizedFx() {
        return realizedFx;
    }

    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @JoinColumn(name = "payment_id", nullable = false, updatable = false)
    @OrderBy("id")
    private List<PaymentApplication> applications = new ArrayList<>();

    protected Payment() {
    }

    Payment(long customerId, String fundCode, long orgUnitId, LocalDate date, String method, String referenceNo, BigDecimal amount, String priority,
            long preparedBy, Instant now) {
        this.customerId = customerId;
        this.fundCode = fundCode;
        this.orgUnitId = orgUnitId;
        this.paymentDate = date;
        this.method = method;
        this.referenceNo = referenceNo;
        this.amount = amount;
        this.unapplied = amount;
        this.priority = priority;
        this.preparedBy = preparedBy;
        this.createdAt = now;
    }

    void applied(List<PaymentApplication> apps, BigDecimal unapplied, UUID journal) {
        applications.addAll(apps);
        this.unapplied = unapplied;
        this.journalId = journal;
    }

    void voidRequested(String reason) {
        if (status != Status.RECORDED) {
            throw new Errors.Conflict("PAYMENT_STATUS", "The payment is " + status);
        }
        status = Status.VOID_PENDING;
        voidReason = reason;
    }

    void voidRefused() {
        status = Status.RECORDED;
        voidReason = null;
    }

    void voided(UUID reversal) {
        if (status != Status.VOID_PENDING) {
            throw new Errors.Conflict("PAYMENT_STATUS", "The payment is " + status);
        }
        status = Status.VOIDED;
        voidJournalId = reversal;
    }

    String getVoidReason() {
        return voidReason;
    }

    long getCustomerId() {
        return customerId;
    }

    String getFundCode() {
        return fundCode;
    }

    long getOrgUnitId() {
        return orgUnitId;
    }

    LocalDate getPaymentDate() {
        return paymentDate;
    }

    String getMethod() {
        return method;
    }

    String getReferenceNo() {
        return referenceNo;
    }

    BigDecimal getAmount() {
        return amount;
    }

    BigDecimal getUnapplied() {
        return unapplied;
    }

    String getPriority() {
        return priority;
    }

    Status getStatus() {
        return status;
    }

    UUID getJournalId() {
        return journalId;
    }

    long getPreparedBy() {
        return preparedBy;
    }

    List<PaymentApplication> getApplications() {
        return applications;
    }
}

@Entity
@Table(name = "payment_application", schema = "bill")
class PaymentApplication {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "bill_line_id", nullable = false, updatable = false)
    private long billLineId;
    @Column(name = "bill_id", nullable = false, updatable = false)
    private long billId;
    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Column(name = "fc_amount", updatable = false, precision = 19, scale = 4)
    private BigDecimal fcAmount;

    protected PaymentApplication() {
    }

    PaymentApplication foreign(BigDecimal amount) {
        fcAmount = amount;
        return this;
    }

    BigDecimal getFcAmount() {
        return fcAmount;
    }

    PaymentApplication(long billLineId, long billId, BigDecimal amount) {
        this.billLineId = billLineId;
        this.billId = billId;
        this.amount = amount;
    }

    long getBillLineId() {
        return billLineId;
    }

    long getBillId() {
        return billId;
    }

    BigDecimal getAmount() {
        return amount;
    }
}

/** An e-invoice or e-acknowledgement receipt (TOR 26.3), numbered gap-free; a voided one keeps its number. */
@Entity
@Table(name = "e_document", schema = "bill")
class EDocument extends BaseEntity {

    enum Kind { E_INVOICE, E_RECEIPT }

    enum Status { ISSUED, VOIDED }

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false, length = 10)
    private Kind kind;
    @Column(name = "doc_no", nullable = false, updatable = false, length = 60)
    private String docNo;
    @Column(name = "number_allocation_id", nullable = false, updatable = false)
    private UUID numberAllocationId;
    @Column(name = "customer_id", nullable = false, updatable = false)
    private long customerId;
    @Column(name = "payment_id", nullable = false, updatable = false)
    private long paymentId;
    @Column(name = "template_id", nullable = false, updatable = false)
    private long templateId;
    @Column(name = "issue_date", nullable = false, updatable = false)
    private LocalDate issueDate;
    @Column(name = "total", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal total;
    @Column(name = "tax_total", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal taxTotal;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private Status status = Status.ISSUED;
    @Column(name = "void_reason", length = 1000)
    private String voidReason;
    @Column(name = "voided_at")
    private Instant voidedAt;
    @Column(name = "prepared_by", nullable = false, updatable = false)
    private long preparedBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected EDocument() {
    }

    EDocument(Kind kind, String docNo, UUID allocation, long customerId, long paymentId, long templateId, LocalDate issueDate, BigDecimal total,
            BigDecimal taxTotal, long preparedBy, Instant now) {
        this.kind = kind;
        this.docNo = docNo;
        this.numberAllocationId = allocation;
        this.customerId = customerId;
        this.paymentId = paymentId;
        this.templateId = templateId;
        this.issueDate = issueDate;
        this.total = total;
        this.taxTotal = taxTotal;
        this.preparedBy = preparedBy;
        this.createdAt = now;
    }

    void voided(String reason, Instant now) {
        if (status != Status.ISSUED) {
            throw new Errors.Conflict("EDOC_STATUS", docNo + " is already voided");
        }
        status = Status.VOIDED;
        voidReason = reason;
        voidedAt = now;
    }

    Kind getKind() {
        return kind;
    }

    String getDocNo() {
        return docNo;
    }

    UUID getNumberAllocationId() {
        return numberAllocationId;
    }

    long getCustomerId() {
        return customerId;
    }

    long getPaymentId() {
        return paymentId;
    }

    long getTemplateId() {
        return templateId;
    }

    LocalDate getIssueDate() {
        return issueDate;
    }

    BigDecimal getTotal() {
        return total;
    }

    BigDecimal getTaxTotal() {
        return taxTotal;
    }

    Status getStatus() {
        return status;
    }

    String getVoidReason() {
        return voidReason;
    }
}

/** A document's submission to BIR EIS (TOR 26.4). */
@Entity
@Table(name = "eis_submission", schema = "bill")
class EisSubmission extends BaseEntity {

    enum Status { QUEUED, HELD, SENT, ACCEPTED, REJECTED, FAILED }

    @Column(name = "doc_type", nullable = false, updatable = false, length = 10)
    private String docType;
    @Column(name = "doc_public_id", nullable = false, updatable = false)
    private UUID docPublicId;
    @Column(name = "doc_no", nullable = false, updatable = false, length = 60)
    private String docNo;
    @Column(name = "event", nullable = false, updatable = false, length = 10)
    private String event;
    @Column(name = "payload", nullable = false, updatable = false)
    private String payload;
    @Column(name = "payload_sha256", nullable = false, updatable = false, length = 64)
    private String payloadSha256;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private Status status;
    @Column(name = "attempts", nullable = false)
    private int attempts;
    @Column(name = "next_attempt_at")
    private Instant nextAttemptAt;
    @Column(name = "last_error", length = 2000)
    private String lastError;
    @Column(name = "ack_ref", length = 200)
    private String ackRef;
    @Column(name = "bir_json")
    private String birJson;
    @Column(name = "eis_unique_ids", length = 400)
    private String eisUniqueIds;
    @Column(name = "submit_id", length = 40)
    private String submitId;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected EisSubmission() {
    }

    EisSubmission(String docType, UUID docPublicId, String docNo, String event, String payload, String sha256, Status status, String why, Instant now) {
        this.docType = docType;
        this.docPublicId = docPublicId;
        this.docNo = docNo;
        this.event = event;
        this.payload = payload;
        this.payloadSha256 = sha256;
        this.status = status;
        this.lastError = why;
        this.nextAttemptAt = status == Status.QUEUED ? now : null;
        this.createdAt = now;
        this.updatedAt = now;
    }

    void accepted(String ack, Instant now) {
        attempts++;
        status = Status.ACCEPTED;
        ackRef = ack;
        lastError = null;
        nextAttemptAt = null;
        updatedAt = now;
    }

    void rejected(String error, Instant now) {
        attempts++;
        status = Status.REJECTED;
        lastError = error;
        nextAttemptAt = null;
        updatedAt = now;
    }

    /** A transient failure: try again at {@code next}, or give up (FAILED) when it is null. */
    void failed(String error, Instant next, Instant now) {
        attempts++;
        lastError = error;
        status = next == null ? Status.FAILED : Status.QUEUED;
        nextAttemptAt = next;
        updatedAt = now;
    }

    /** The document in the BIR's JSON format and its EIS unique IDs. */
    void formatted(String birJson, String eisUniqueIds) {
        this.birJson = birJson;
        this.eisUniqueIds = eisUniqueIds;
    }

    /** The submit ID under which the BIR holds the transmission; null when it must be transmitted anew. */
    void submitted(String submitId) {
        this.submitId = submitId;
    }

    /** Transmitted; the BIR is still verifying it. Asked again at {@code next}, or given up (FAILED) when it is null. */
    void awaiting(String ack, String note, Instant next, Instant now) {
        attempts++;
        status = next == null ? Status.FAILED : Status.SENT;
        ackRef = ack;
        lastError = note;
        nextAttemptAt = next;
        updatedAt = now;
    }

    String getBirJson() {
        return birJson;
    }

    String getEisUniqueIds() {
        return eisUniqueIds;
    }

    String getSubmitId() {
        return submitId;
    }

    void held(String why, Instant now) {
        status = Status.HELD;
        lastError = why;
        nextAttemptAt = null;
        updatedAt = now;
    }

    void released(Instant now) {
        if (status != Status.HELD && status != Status.FAILED) {
            throw new Errors.Conflict("EIS_STATUS", docNo + " is " + status + "; only held or failed submissions are released");
        }
        status = Status.QUEUED;
        nextAttemptAt = now;
        updatedAt = now;
    }

    String getDocType() {
        return docType;
    }

    UUID getDocPublicId() {
        return docPublicId;
    }

    String getDocNo() {
        return docNo;
    }

    String getEvent() {
        return event;
    }

    String getPayload() {
        return payload;
    }

    String getPayloadSha256() {
        return payloadSha256;
    }

    Status getStatus() {
        return status;
    }

    int getAttempts() {
        return attempts;
    }

    Instant getNextAttemptAt() {
        return nextAttemptAt;
    }

    String getLastError() {
        return lastError;
    }

    String getAckRef() {
        return ackRef;
    }

    Instant getCreatedAt() {
        return createdAt;
    }

    Instant getUpdatedAt() {
        return updatedAt;
    }
}

interface CustomerRepository extends JpaRepository<Customer, Long> {
    Optional<Customer> findByPublicId(UUID id);

    Optional<Customer> findByCustomerNo(String no);

    @Query("""
            select c from Customer c where :q is null or lower(c.name) like :q or lower(c.customerNo) like :q or lower(coalesce(c.phone, '')) like :q
              or lower(coalesce(c.address, '')) like :q or lower(coalesce(c.tin, '')) like :q order by c.name""")
    List<Customer> search(@Param("q") String q);
}

interface TemplateRepository extends JpaRepository<Template, Long> {
    Optional<Template> findByPublicId(UUID id);

    List<Template> findAllByOrderByKindAscCreatedAtDesc();

    List<Template> findByKindAndStatus(Template.Kind kind, Template.Status status);

    List<Template> findByKindOrderByVersionNoDesc(Template.Kind kind);

    @Query("select coalesce(max(t.versionNo), 0) from Template t where t.kind = :kind")
    int maxVersion(@Param("kind") Template.Kind kind);
}

interface BillingStatementRepository extends JpaRepository<BillingStatement, Long> {
    Optional<BillingStatement> findByPublicId(UUID id);

    Optional<BillingStatement> findByBillNo(String billNo);

    List<BillingStatement> findByReplacesBillId(Long replacesBillId);

    List<BillingStatement> findBySourceModuleAndSourceRef(String sourceModule, String sourceRef);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from BillingStatement b where b.publicId = :id")
    Optional<BillingStatement> lockByPublicId(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from BillingStatement b where b.id in :ids")
    List<BillingStatement> lockByIds(@Param("ids") List<Long> ids);

    @Query("""
            select b from BillingStatement b where (:customer is null or b.customerId = :customer)
              and (:status is null or b.status = :status) order by b.createdAt desc""")
    List<BillingStatement> search(@Param("customer") Long customerId, @Param("status") BillingStatement.Status status);

    @Query("""
            select b from BillingStatement b where b.status in (ph.gov.pcso.fas.billing.internal.BillingStatement.Status.FINALIZED,
              ph.gov.pcso.fas.billing.internal.BillingStatement.Status.SENT, ph.gov.pcso.fas.billing.internal.BillingStatement.Status.PARTIALLY_PAID)
            order by b.dueDate, b.billNo""")
    List<BillingStatement> open();
}

interface PaymentRepository extends JpaRepository<Payment, Long> {
    Optional<Payment> findByPublicId(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Payment p where p.publicId = :id")
    Optional<Payment> lockByPublicId(@Param("id") UUID id);

    List<Payment> findByCustomerIdOrderByPaymentDateAsc(long customerId);

    @Query("select distinct p from Payment p join p.applications a where a.billId = :bill order by p.paymentDate")
    List<Payment> forBill(@Param("bill") long billId);
}

interface EDocumentRepository extends JpaRepository<EDocument, Long> {
    Optional<EDocument> findByPublicId(UUID id);

    Optional<EDocument> findByPaymentId(long paymentId);

    @Query("select d from EDocument d where (:customer is null or d.customerId = :customer) order by d.createdAt desc")
    List<EDocument> search(@Param("customer") Long customerId);
}

interface EisSubmissionRepository extends JpaRepository<EisSubmission, Long> {
    Optional<EisSubmission> findByPublicId(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from EisSubmission s where s.id = :id")
    Optional<EisSubmission> lockById(@Param("id") long id);

    @Query("select s.id from EisSubmission s where s.status in (ph.gov.pcso.fas.billing.internal.EisSubmission.Status.QUEUED, ph.gov.pcso.fas.billing.internal.EisSubmission.Status.SENT) and s.nextAttemptAt <= :now order by s.nextAttemptAt")
    List<Long> due(@Param("now") Instant now, org.springframework.data.domain.Pageable page);

    @Query("select s from EisSubmission s where (:status is null or s.status = :status) order by s.updatedAt desc")
    List<EisSubmission> search(@Param("status") EisSubmission.Status status, org.springframework.data.domain.Pageable page);

    boolean existsByDocTypeAndDocPublicIdAndEvent(String docType, UUID docPublicId, String event);

    Optional<EisSubmission> findByDocTypeAndDocPublicIdAndEvent(String docType, UUID docPublicId, String event);
}
