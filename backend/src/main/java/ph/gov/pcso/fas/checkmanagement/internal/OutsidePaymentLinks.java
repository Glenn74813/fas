package ph.gov.pcso.fas.checkmanagement.internal;

import static ph.gov.pcso.fas.checkmanagement.internal.CheckJournalVouchers.abbreviate;
import static ph.gov.pcso.fas.checkmanagement.internal.CheckJournalVouchers.utc;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.checkmanagement.StatementDebitLinks;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/**
 * Increment 131, TOR 15.5: a voucher tagged paid by hand outside FAS (ADA, auto-debit, bank debit, approved and posted)
 * is linked to its bank statement debit line when the statement arrives. A line fits a payment when it is a debit of the
 * same bank account, of the same amount, dated within {@value #WINDOW_KEY} days of the payment date (placeholder
 * {@value #DEFAULT_WINDOW_DAYS} until an approved value), and not a check. It is linked automatically only when it also
 * carries the payment's bank reference and neither side has another such line or payment; every other fit is left for a
 * person to confirm. Linking marks the line matched to the payment's journal (BOOKED); nothing is posted again.
 */
@Service
class OutsidePaymentLinks implements StatementDebitLinks {

    static final String WINDOW_KEY = "checks.outside-payment-link-days";
    static final int DEFAULT_WINDOW_DAYS = 5;

    private final JdbcClient jdbc;
    private final ConfigLookup config;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final CheckScope scope; // Inc 164

    OutsidePaymentLinks(JdbcClient jdbc, ConfigLookup config, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit,
            CheckScope scope) {
        this.scope = scope;
        this.jdbc = jdbc;
        this.config = config;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    /** The window in force and whether it is an approved value or the placeholder. */
    record Window(int days, boolean placeholder) {
    }

    Window window() {
        return config.effective(WINDOW_KEY, clock.today()).map(v -> new Window(Integer.parseInt(v.value().trim()), false))
                .orElse(new Window(DEFAULT_WINDOW_DAYS, true));
    }

    /** An open payment (approved, posted, not linked) and a debit line that fits it. */
    record Fit(long paymentId, UUID paymentPublicId, long lineId, UUID linePublicId, boolean reference) {
    }

    record CandidateLine(UUID lineId, LocalDate txnDate, String reference, String bankRef, String description, BigDecimal amount, boolean referenceMatches) {
    }

    record PaymentToLink(UUID paymentId, String dvNo, String payee, String bankAccountCode, String method, String methodLabel, String bankRef,
            LocalDate paidOn, BigDecimal amount, String journalNo, List<CandidateLine> lines) {
    }

    /** The fits among the given lines (or all unmatched debits) and payments (or all open ones). */
    private List<Fit> fits(String importJob, Long paymentId) {
        var days = window().days();
        return jdbc.sql("""
                SELECT p.id, p.public_id, l.id, l.public_id, p.bank_ref, l.reference, l.bank_ref, l.description
                FROM chk.outside_payment p
                JOIN brec.statement_line l ON l.bank_account_id = p.bank_account_id AND l.debit = p.amount AND l.status = 'UNMATCHED'
                     AND l.txn_date BETWEEN DATEADD(DAY, -:d, p.paid_on) AND DATEADD(DAY, :d, p.paid_on)
                WHERE p.status = 'APPROVED' AND p.statement_line_id IS NULL
                  AND (:job IS NULL OR l.import_job = :job) AND (:p IS NULL OR p.id = :p)
                  AND NOT EXISTS (SELECT 1 FROM chk.[check] c WHERE c.bank_account_id = l.bank_account_id AND c.check_no = l.reference)
                  AND NOT EXISTS (SELECT 1 FROM chk.outside_payment o WHERE o.statement_line_id = l.id AND o.status IN ('PENDING', 'APPROVED'))
                ORDER BY p.paid_on, p.id, l.txn_date, l.id""").param("d", days)
                .param("job", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.NVARCHAR, importJob))
                .param("p", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.BIGINT, paymentId))
                .query((rs, n) -> new Fit(rs.getLong(1), UUID.fromString(rs.getString(2)), rs.getLong(3), UUID.fromString(rs.getString(4)),
                        referenceIn(rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8)))).list();
    }

    /** The payment's bank reference, letters and digits only, appears in the line's reference, bank reference or narration. */
    static boolean referenceIn(String paymentRef, String... lineTexts) {
        var ref = normal(paymentRef);
        if (ref.length() < 3) {
            return false;
        }
        for (var t : lineTexts) {
            var n = normal(t);
            if (!n.isEmpty() && (n.contains(ref) || (n.length() >= 6 && ref.contains(n)))) {
                return true;
            }
        }
        return false;
    }

    private static String normal(String s) {
        return s == null ? "" : s.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }

    /**
     * The unique pairs: a payment with exactly one line carrying its reference, that line fitting no other payment by
     * reference. Fits by amount and date alone are never linked automatically.
     */
    static List<Fit> unique(List<Fit> fits) {
        var strong = fits.stream().filter(Fit::reference).toList();
        var out = new ArrayList<Fit>();
        for (var f : strong) {
            var byPayment = strong.stream().filter(o -> o.paymentId() == f.paymentId()).count();
            var byLine = strong.stream().filter(o -> o.lineId() == f.lineId()).count();
            if (byPayment == 1 && byLine == 1) {
                out.add(f);
            }
        }
        return out;
    }

    @Override
    @Transactional
    public void statementLoaded(String importJob) {
        for (var f : unique(fits(importJob, null))) {
            link(f.paymentId(), f.lineId(), "AUTO", null);
        }
    }

    /** After a hand-tagged payment is approved: its line may have arrived first. */
    @Transactional
    void paymentApproved(UUID paymentId) {
        var id = jdbc.sql("SELECT id FROM chk.outside_payment WHERE public_id = :id").param("id", paymentId).query(Long.class).optional();
        if (id.isEmpty()) {
            return;
        }
        // the line must also be unique among all open payments, not only this one
        var all = fits(null, null);
        unique(all).stream().filter(f -> f.paymentId() == id.get()).findFirst().ifPresent(f -> link(f.paymentId(), f.lineId(), "AUTO", null));
    }

    /** Approved hand-tagged payments not yet linked that have lines fitting them, for a person to confirm. */
    @Transactional(readOnly = true)
    public List<PaymentToLink> toConfirm() {
        var visible = access.requireAny(CheckService.READ);
        var fits = fits(null, null);
        // a payment and its lines share the bank account: only the user's accounts (Inc 164)
        var ids = fits.stream().map(Fit::paymentPublicId).distinct().filter(pid -> visible.everything() || scope.allows(visible,
                jdbc.sql("SELECT bank_account_id FROM chk.outside_payment WHERE public_id = :id").param("id", pid).query(Long.class).single())).toList();
        var out = new ArrayList<PaymentToLink>();
        for (var pid : ids) {
            var lines = fits.stream().filter(f -> f.paymentPublicId().equals(pid)).map(f -> jdbc.sql("""
                    SELECT txn_date, reference, bank_ref, description, debit FROM brec.statement_line WHERE id = :id""").param("id", f.lineId())
                    .query((rs, n) -> new CandidateLine(f.linePublicId(), rs.getObject(1, LocalDate.class), rs.getString(2), rs.getString(3), rs.getString(4),
                            rs.getBigDecimal(5), f.reference())).single()).toList();
            out.add(jdbc.sql("""
                    SELECT d.dv_no, d.payee_name, b.code, p.method, p.bank_ref, p.paid_on, p.amount, p.journal_no
                    FROM chk.outside_payment p JOIN ap.disbursement_voucher d ON d.id = p.dv_id JOIN cash.bank_account b ON b.id = p.bank_account_id
                    WHERE p.public_id = :id""").param("id", pid).query((rs, n) -> new PaymentToLink(pid, rs.getString(1), rs.getString(2), rs.getString(3),
                            rs.getString(4), CheckLifeCycleReports.methodLabel(rs.getString(4)), rs.getString(5), rs.getObject(6, LocalDate.class),
                            rs.getBigDecimal(7), rs.getString(8), lines)).single());
        }
        return out;
    }

    /** A person confirms which statement line a hand-tagged payment is; the line must fit it. */
    @Transactional
    public void confirm(UUID paymentId, UUID lineId) {
        scope.requireAnyOf(CheckTagging.RELEASE, CheckService.PREPARE);
        if (paymentId == null || lineId == null) {
            throw new Errors.RuleViolation("REQUIRED", "Pick the payment and its statement line");
        }
        var row = jdbc.sql("SELECT id, bank_account_id FROM chk.outside_payment WHERE public_id = :id").param("id", paymentId)
                .query((rs, n) -> new long[] {rs.getLong(1), rs.getLong(2)}).optional().orElseThrow(() -> new Errors.NotFound("Payment outside FAS"));
        scope.requireEither(CheckTagging.RELEASE, CheckService.PREPARE, row[1], "Payment outside FAS");
        var p = row[0];
        var fit = fits(null, p).stream().filter(f -> f.linePublicId().equals(lineId)).findFirst()
                .orElseThrow(() -> new Errors.Conflict("LINE_DOES_NOT_FIT", "The statement line does not fit this payment: it must be an unmatched debit of the "
                        + "same bank account and amount, dated within " + window().days() + " days of the payment, and the payment approved and not yet linked"));
        link(fit.paymentId(), fit.lineId(), "CONFIRMED", currentUser.requireId());
    }

    private void link(long paymentId, long lineId, String how, Long by) {
        var p = jdbc.sql("""
                SELECT p.method, p.bank_ref, p.journal_no, d.dv_no, d.payee_name FROM chk.outside_payment p JOIN ap.disbursement_voucher d ON d.id = p.dv_id
                WHERE p.id = :id""").param("id", paymentId).query((rs, n) -> new String[] {rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5)}).single();
        var now = utc(clock.now());
        var note = ("AUTO".equals(how) ? "automatic: " : "") + CheckLifeCycleReports.methodLabel(p[0]) + " " + p[1] + " paying DV " + p[3] + " · " + p[4]
                + ", tagged paid by hand (journal " + p[2] + "; not posted again)";
        var n = jdbc.sql("""
                UPDATE brec.statement_line SET status = 'MATCHED', match_kind = 'BOOKED', match_ref = :ref, match_note = :note, matched_by = :by,
                       matched_at = :at, row_version = row_version + 1
                WHERE id = :id AND status = 'UNMATCHED'""").param("ref", abbreviate(p[2], 100)).param("note", abbreviate(note, 1000))
                .param("by", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.BIGINT, by)).param("at", now).param("id", lineId).update();
        if (n == 0) {
            throw new Errors.Conflict("LINE_NOT_OPEN", "The statement line was matched meanwhile");
        }
        jdbc.sql("""
                UPDATE chk.outside_payment SET statement_line_id = :l, line_linked_how = :how, line_linked_by = :by, line_linked_at = :at
                WHERE id = :id AND statement_line_id IS NULL""").param("l", lineId).param("how", how)
                .param("by", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.BIGINT, by)).param("at", now).param("id", paymentId).update();
        audit.record(AuditEntry.of(CheckService.MODULE, "payments", "OUTSIDE_PAYMENT_LINKED").object("DisbursementVoucher", p[3]).transactionRef(p[2])
                .after(Map.of("how", how, "bankRef", p[1])).build());
    }
}

/** The link window is a whole number of days from 0 to 60. */
@org.springframework.stereotype.Component
class OutsidePaymentLinkWindowValidator implements ConfigValueValidator {

    @Override
    public boolean supports(String key) {
        return OutsidePaymentLinks.WINDOW_KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        try {
            var n = Integer.parseInt(value == null ? "" : value.trim());
            return n >= 0 && n <= 60 ? List.of() : List.of("The window is from 0 to 60 days either side of the payment date");
        } catch (NumberFormatException e) {
            return List.of("The window is a whole number of days");
        }
    }
}
