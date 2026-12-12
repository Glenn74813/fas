package ph.gov.pcso.fas.bankreconciliation.internal;

import java.math.BigDecimal;
import java.sql.Types;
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
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.ForeignExchangeApi;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Adjustments found in a bank reconciliation (TOR 2.1.16, 18; GAM: bank charges, interest earned, bank errors): the
 * reconciler prepares the adjustment, someone else approves it ({@value #WORKFLOW}), and the approval posts its journal
 * at once — a single approval, in real time — naming the preparer and the approver. For a foreign-currency account the
 * bank line keeps the statement amount in the account's currency and the other side is its peso equivalent at the
 * approved rate of the adjustment's date.
 */
@Component
class ReconAdjustments {

    static final String WORKFLOW = "BREC_ADJUSTMENT";
    static final String SOURCE_TYPE = "BANK_RECON_ADJUSTMENT";

    /** One statement line the adjustment books. */
    record Item(StatementLine line, String kind, String accountCode) {
    }

    /** {@code status}: PENDING (waiting for approval), POSTED, REJECTED or CANCELLED; the journal once posted. */
    record AdjustmentView(UUID id, String bankAccountCode, LocalDate postingDate, String description, BigDecimal totalAmount, int items,
            String status, String preparedBy, Instant preparedAt, String decidedBy, Instant decidedAt, String decisionReason, UUID journalId,
            String journalNo) {
    }

    private final JdbcClient jdbc;
    private final WorkflowApi workflow;
    private final PostingApi posting;
    private final ForeignExchangeApi fx;
    private final StatementLineRepository lines;
    private final BankAccountDirectory banks;
    private final OrgDirectory org;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;

    ReconAdjustments(JdbcClient jdbc, WorkflowApi workflow, PostingApi posting, ForeignExchangeApi fx, StatementLineRepository lines,
            BankAccountDirectory banks, OrgDirectory org, UserDirectory users, BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.workflow = workflow;
        this.posting = posting;
        this.fx = fx;
        this.lines = lines;
        this.banks = banks;
        this.org = org;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
    }

    /** The kind and account of a line's adjustment while it waits for approval. */
    Optional<String[]> pendingFor(long statementLineId) {
        return jdbc.sql("""
                SELECT TOP 1 i.kind, i.account_code FROM brec.recon_adjustment_item i JOIN brec.recon_adjustment a ON a.id = i.adjustment_id
                WHERE i.statement_line_id = :l AND a.status = 'PENDING'""").param("l", statementLineId)
                .query((rs, n) -> new String[] {rs.getString(1), rs.getString(2)}).optional();
    }

    /** Keeps the adjustment and sends it for someone else's approval; nothing posts until then. */
    AdjustmentView request(BankAccountDirectory.BankAccountRef bank, LocalDate date, String description, List<Item> items, long preparer) {
        for (var i : items) {
            if (pendingFor(i.line().getId()).isPresent()) {
                throw new Errors.Conflict("ADJUSTMENT_PREPARED", "Line " + i.line().getBankRef() + " already has an adjustment waiting for approval");
            }
        }
        var total = items.stream().map(i -> i.line().amount()).reduce(BigDecimal.ZERO, BigDecimal::add);
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO brec.recon_adjustment (public_id, bank_account_id, posting_date, description, total_amount, status, prepared_by, prepared_at)
                VALUES (:id, :b, :d, :t, :amt, 'PENDING', :by, :at)""")
                .param("id", id).param("b", bank.id()).param("d", date).param("t", description).param("amt", total).param("by", preparer)
                .param("at", utc(clock.now())).update();
        var adjustmentId = jdbc.sql("SELECT id FROM brec.recon_adjustment WHERE public_id = :id").param("id", id).query(Long.class).single();
        int no = 1;
        for (var i : items) {
            jdbc.sql("""
                    INSERT INTO brec.recon_adjustment_item (adjustment_id, line_no, statement_line_id, kind, account_code, amount)
                    VALUES (:a, :n, :l, :k, :acc, :amt)""")
                    .param("a", adjustmentId).param("n", no++).param("l", i.line().getId()).param("k", i.kind()).param("acc", i.accountCode())
                    .param("amt", i.line().amount()).update();
        }
        var instance = workflow.start(new WorkflowApi.StartRequest(WORKFLOW, id.toString(), "Bank reconciliation adjustment " + bank.code()
                + " · " + items.size() + " item" + (items.size() == 1 ? "" : "s"), total, bank.currency() == null ? "PHP" : bank.currency(),
                bank.fundCode(), bank.orgUnitId(), Set.of()));
        jdbc.sql("UPDATE brec.recon_adjustment SET workflow_instance_id = :wf WHERE id = :id").param("wf", instance).param("id", adjustmentId).update();
        audit.record(AuditEntry.of("bankreconciliation", "statement", "RECON_ADJUSTMENT_PREPARED").object("BankReconAdjustment", id)
                .transactionRef(bank.code()).after(Map.of("items", items.size(), "total", total.toPlainString(), "date", date.toString())).build());
        return get(id);
    }

    /** The approval posts the adjustment at once; a rejection or cancellation leaves the lines unbooked. */
    @EventListener
    @Transactional
    void on(WorkflowEvents.InstanceCompleted e) {
        if (!WORKFLOW.equals(e.documentType())) {
            return;
        }
        var id = UUID.fromString(e.documentRef());
        var row = jdbc.sql("""
                SELECT id, bank_account_id, posting_date, description, status, prepared_by, prepared_at FROM brec.recon_adjustment
                WHERE public_id = :id""").param("id", id)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getLong(2), rs.getObject(3, LocalDate.class), rs.getString(4), rs.getString(5),
                        rs.getLong(6), rs.getObject(7, LocalDateTime.class)}).single();
        if (!"PENDING".equals(row[4])) {
            return;
        }
        var adjustmentId = (long) row[0];
        if (e.outcome() != WorkflowEvents.Outcome.APPROVED) {
            var status = e.outcome() == WorkflowEvents.Outcome.CANCELLED ? "CANCELLED" : "REJECTED";
            decide(adjustmentId, status, e, null);
            audit.record(AuditEntry.of("bankreconciliation", "statement", "RECON_ADJUSTMENT_" + status).object("BankReconAdjustment", id)
                    .reason(e.reason()).build());
            return;
        }
        var bank = banks.findById((long) row[1]).orElseThrow();
        var date = (LocalDate) row[2];
        var description = (String) row[3];
        var unit = org.unit(bank.orgUnitId()).orElseThrow().publicId();
        var fund = bank.fundCode();
        var items = jdbc.sql("SELECT statement_line_id, kind, account_code FROM brec.recon_adjustment_item WHERE adjustment_id = :a ORDER BY line_no")
                .param("a", adjustmentId).query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3)}).list();
        var journalLines = new ArrayList<PostingApi.Line>();
        var booked = new ArrayList<Object[]>();
        for (var it : items) {
            var l = lines.findById((long) it[0]).orElseThrow();
            if (!"UNMATCHED".equals(l.getStatus()) || l.getAdjustingJournalId() != null) {
                throw new Errors.Conflict("LINE_MATCHED", "Line " + l.getBankRef() + " has been matched or booked since the adjustment was "
                        + "prepared; reject the adjustment");
            }
            var account = (String) it[2];
            var text = switch ((String) it[1]) {
                case "BANK_CHARGE" -> "Bank charge";
                case "INTEREST" -> "Interest earned";
                default -> "Bank error";
            };
            var memo = text + " · " + bank.code() + " · " + l.getBankRef() + (l.getDescription() == null ? "" : " · " + l.getDescription());
            if (memo.length() > 500) {
                memo = memo.substring(0, 500);
            }
            var amount = l.amount();
            var php = amount;
            PostingApi.Foreign foreignDr = null;
            PostingApi.Foreign foreignCr = null;
            if (bank.foreign()) {
                var t = fx.translate(bank.currency(), amount, date, null, null);
                php = t.php();
                foreignDr = new PostingApi.Foreign(bank.currency(), amount, BigDecimal.ZERO, t.rate());
                foreignCr = new PostingApi.Foreign(bank.currency(), BigDecimal.ZERO, amount, t.rate());
            }
            if (l.isDebit()) { // Dr expense (or the corrected account) / Cr cash in bank
                journalLines.add(new PostingApi.Line(account, fund, unit, php, null, memo, null, null));
                journalLines.add(new PostingApi.Line(bank.glAccountCode(), fund, unit, null, php, memo, null, null, foreignCr));
            } else { // Dr cash in bank / Cr income (or the corrected account)
                journalLines.add(new PostingApi.Line(bank.glAccountCode(), fund, unit, php, null, memo, null, null, foreignDr));
                journalLines.add(new PostingApi.Line(account, fund, unit, null, php, memo, null, null));
            }
            booked.add(new Object[] {l, it[1], account});
        }
        var preparedAt = ((LocalDateTime) row[6]).toInstant(ZoneOffset.UTC);
        var posted = posting.post(new PostingApi.PostingRequest("bankreconciliation", SOURCE_TYPE, id.toString(), "ADJUSTMENT", "brec-adj:" + id,
                date, date, false, description, journalLines).approvedBy((Long) row[5], preparedAt, e.actorUserId(), clock.now()));
        for (var b : booked) {
            ((StatementLine) b[0]).adjusting((String) b[1], (String) b[2], posted.journalId());
        }
        decide(adjustmentId, "POSTED", e, posted.journalId());
        audit.record(AuditEntry.of("bankreconciliation", "statement", "RECON_ADJUSTMENT_POSTED").object("BankReconAdjustment", id)
                .transactionRef(posted.journalNo()).after(Map.of("journal", posted.journalNo(), "items", booked.size())).build());
    }

    private void decide(long id, String status, WorkflowEvents.InstanceCompleted e, UUID journalId) {
        jdbc.sql("""
                UPDATE brec.recon_adjustment SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :why,
                       journal_id = CASE WHEN :j = '' THEN NULL ELSE CAST(:j AS UNIQUEIDENTIFIER) END
                WHERE id = :id""")
                .param("s", status).param("by", new SqlParameterValue(Types.BIGINT, e.actorUserId())).param("at", utc(clock.now()))
                .param("why", new SqlParameterValue(Types.NVARCHAR, e.reason() == null ? null : e.reason().length() > 500 ? e.reason().substring(0, 500) : e.reason()))
                .param("j", journalId == null ? "" : journalId.toString()).param("id", id).update();
    }

    List<AdjustmentView> list(long bankAccountId) {
        return jdbc.sql(SELECT + " WHERE a.bank_account_id = :b ORDER BY a.prepared_at DESC, a.id DESC OFFSET 0 ROWS FETCH NEXT 200 ROWS ONLY")
                .param("b", bankAccountId).query((rs, n) -> view(rs)).list();
    }

    AdjustmentView get(UUID id) {
        return jdbc.sql(SELECT + " WHERE a.public_id = :id").param("id", id).query((rs, n) -> view(rs)).optional()
                .orElseThrow(() -> new Errors.NotFound("Bank reconciliation adjustment " + id));
    }

    private static final String SELECT = """
            SELECT a.public_id, b.code, a.posting_date, a.description, a.total_amount,
                   (SELECT COUNT(*) FROM brec.recon_adjustment_item i WHERE i.adjustment_id = a.id), a.status, a.prepared_by, a.prepared_at,
                   a.decided_by, a.decided_at, a.decision_reason, a.journal_id, a.bank_account_id
            FROM brec.recon_adjustment a JOIN cash.bank_account b ON b.id = a.bank_account_id""";

    private AdjustmentView view(java.sql.ResultSet rs) throws java.sql.SQLException {
        var decidedBy = rs.getObject(10) == null ? null : rs.getLong(10);
        var decidedAt = rs.getObject(11, LocalDateTime.class);
        var journal = rs.getObject(13, UUID.class);
        return new AdjustmentView(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, LocalDate.class), rs.getString(4),
                rs.getBigDecimal(5).stripTrailingZeros().scale() <= 2 ? rs.getBigDecimal(5).setScale(2) : rs.getBigDecimal(5).stripTrailingZeros(),
                rs.getInt(6), rs.getString(7), name(rs.getLong(8)), rs.getObject(9, LocalDateTime.class).toInstant(ZoneOffset.UTC), name(decidedBy),
                decidedAt == null ? null : decidedAt.toInstant(ZoneOffset.UTC), rs.getString(12), journal,
                journal == null ? null : posting.journalNo(journal).orElse(null));
    }

    private String name(Long userId) {
        return userId == null ? null : users.find(userId).map(UserDirectory.UserRef::displayName).orElse("#" + userId);
    }

    private static LocalDateTime utc(Instant i) {
        return LocalDateTime.ofInstant(i, ZoneOffset.UTC);
    }
}
