package ph.gov.pcso.fas.cashmanagement.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.LedgerApi;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accountspayable.DisbursementApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/** An approved voucher paid in cash by the disbursing officer. */
@Entity
@Table(name = "cash_payment", schema = "cash")
class CashPayment extends BaseEntity {

    @Column(name = "dv_id", nullable = false, updatable = false)
    private long dvId;
    @Column(name = "dv_no", nullable = false, updatable = false, length = 60)
    private String dvNo;
    @Column(name = "fund_code", nullable = false, updatable = false, length = 30)
    private String fundCode;
    @Column(name = "payment_date", nullable = false, updatable = false)
    private LocalDate paymentDate;
    @Column(name = "payee", nullable = false, updatable = false, length = 300)
    private String payee;
    @Column(name = "received_by", nullable = false, updatable = false, length = 300)
    private String receivedBy;
    @Column(name = "particulars", nullable = false, updatable = false, length = 2000)
    private String particulars;
    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Column(name = "cash_account", nullable = false, updatable = false, length = 50)
    private String cashAccount;
    @Column(name = "journal_id", nullable = false, updatable = false)
    private UUID journalId;
    @Column(name = "paid_by", nullable = false, updatable = false)
    private long paidBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected CashPayment() {
    }

    CashPayment(DisbursementApi.Payable dv, LocalDate date, String receivedBy, String cashAccount, UUID journal, long by, Instant now) {
        this.dvId = dv.id();
        this.dvNo = dv.dvNo();
        this.fundCode = dv.fundCode();
        this.paymentDate = date;
        this.payee = dv.payeeName();
        this.receivedBy = receivedBy;
        this.particulars = dv.particulars();
        this.amount = dv.netAmount();
        this.cashAccount = cashAccount;
        this.journalId = journal;
        this.paidBy = by;
        this.createdAt = now;
    }

    String getDvNo() {
        return dvNo;
    }

    String getFundCode() {
        return fundCode;
    }

    LocalDate getPaymentDate() {
        return paymentDate;
    }

    String getPayee() {
        return payee;
    }

    String getReceivedBy() {
        return receivedBy;
    }

    String getParticulars() {
        return particulars;
    }

    BigDecimal getAmount() {
        return amount;
    }

    String getCashAccount() {
        return cashAccount;
    }

    UUID getJournalId() {
        return journalId;
    }
}

interface CashPaymentRepository extends JpaRepository<CashPayment, Long> {
    boolean existsByDvId(long dvId);

    List<CashPayment> findByPaymentDateBetweenOrderByPaymentDateAscIdAsc(LocalDate from, LocalDate to);
}

/**
 * Vouchers paid in cash (TOR 10.1.14(13): the other cash payments of the Cash Disbursement Record). The disbursing
 * officer pays an approved voucher from the fund's cash on hand: Dr the voucher's payable account (the supplier's
 * subledger) / Cr {@code CASH_DISBURSEMENT/CASH} for the fund. The cash on hand must cover it, the voucher is then paid,
 * and it can no longer be paid by check. Which vouchers may be paid in cash, and up to what amount, is PCSO's policy
 * (CL-084); nothing is assumed beyond the payment rule and the balance check.
 */
@Service
class CashPaymentService {

    static final String DISBURSE = "cash:payment:disburse";
    static final String EVENT = "CASH_DISBURSEMENT";

    private final CashPaymentRepository payments;
    private final DisbursementApi vouchers;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final LedgerApi ledger;
    private final OrgDirectory org;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    CashPaymentService(CashPaymentRepository payments, DisbursementApi vouchers, PostingApi posting, AccountDetermination rules, LedgerApi ledger,
            OrgDirectory org, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.payments = payments;
        this.vouchers = vouchers;
        this.posting = posting;
        this.rules = rules;
        this.ledger = ledger;
        this.org = org;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    record PaymentView(UUID id, String dvNo, String fundCode, LocalDate paymentDate, String payee, String receivedBy, String particulars,
            BigDecimal amount, String cashAccount, UUID journalId) {
    }

    @Transactional
    public PaymentView pay(UUID dvId, LocalDate date, String receivedBy) {
        access.requireAny(DISBURSE);
        if (receivedBy == null || receivedBy.isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Record who received the cash");
        }
        var dv = vouchers.find(dvId).orElseThrow(() -> new Errors.NotFound("Voucher"));
        access.requireRecord(DISBURSE, dv.orgUnitId(), dv.fundCode(), "Voucher");
        if (!dv.payable()) {
            throw new Errors.Conflict("DV_NOT_PAYABLE", "Voucher " + dv.dvNo() + " is " + dv.status() + "; only an approved, unpaid voucher is paid");
        }
        var day = date == null ? clock.today() : date;
        if (day.isAfter(clock.today())) {
            throw new Errors.RuleViolation("INVALID_DATE", "Cash cannot be paid out on a future date");
        }
        if (dv.foreign()) {
            throw new Errors.RuleViolation("FOREIGN_CURRENCY_VOUCHER", "Voucher " + dv.dvNo() + " is payable in " + dv.currency()
                    + "; cash on hand is in pesos, so pay it by check or transfer from a bank account, where the settlement rate and the "
                    + "exchange difference are recorded");
        }
        var cash = rules.account(EVENT, "CASH", dv.fundCode(), null, day);
        var onHand = ledger.bookBalance(cash, dv.fundCode());
        if (onHand.compareTo(dv.netAmount()) < 0) {
            throw new Errors.RuleViolation("INSUFFICIENT_CASH", "Cash on hand (" + cash + ") is " + onHand.toPlainString() + "; the voucher needs "
                    + dv.netAmount().toPlainString());
        }
        var ref = "CASH:" + dv.dvNo();
        vouchers.claimPayment(dv.publicId(), "CASH", ref);
        var unit = org.unit(dv.orgUnitId()).orElseThrow().publicId();
        var text = "Cash payment of DV " + dv.dvNo() + " · " + dv.payeeName();
        var posted = posting.post(new PostingApi.PostingRequest(CollectionService.MODULE, "CASH_PAYMENT", dv.dvNo(), "PAID", "cash-payment:" + dv.publicId(),
                day, clock.today(), false, text, List.of(
                        new PostingApi.Line(dv.payableAccount(), dv.fundCode(), unit, dv.netAmount(), null, text, "SUPPLIER", dv.supplierCode()),
                        new PostingApi.Line(cash, dv.fundCode(), unit, null, dv.netAmount(), text, null, null)))
                .approvedBy(currentUser.requireId(), clock.now(), dv.approvedBy(), dv.approvedAt()));
        var p = payments.save(new CashPayment(dv, day, receivedBy.trim(), cash, posted.journalId(), currentUser.requireId(), clock.now()));
        vouchers.released(dv.publicId(), day, ref);
        audit.record(AuditEntry.of(CollectionService.MODULE, "cash-payments", "DV_PAID_IN_CASH").object("DisbursementVoucher", dv.dvNo())
                .after(Map.of("amount", dv.netAmount().toPlainString(), "receivedBy", receivedBy.trim())).build());
        return view(p);
    }

    static PaymentView view(CashPayment p) {
        return new PaymentView(p.getPublicId(), p.getDvNo(), p.getFundCode(), p.getPaymentDate(), p.getPayee(), p.getReceivedBy(), p.getParticulars(),
                p.getAmount(), p.getCashAccount(), p.getJournalId());
    }
}
