package ph.gov.pcso.fas.bankreconciliation.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * The kept bank reconciliations (MP 6.3): each is the statement as prepared, with its items, and its review. One may
 * wait for review per bank account; an approved one is completed and closes the statement lines on or before its date
 * to unmatching. Submission is in {@link ReconService#submit}.
 */
@Component
class ReconRecords {

    static final String WORKFLOW = "BREC_RECON";

    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;

    ReconRecords(JdbcClient jdbc, ObjectMapper json, UserDirectory users, BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.json = json;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
    }

    record Summary(UUID id, LocalDate asOf, BigDecimal bankBalance, BigDecimal adjustedBank, BigDecimal bookBalance, BigDecimal adjustedBook,
            BigDecimal difference, String explanation, String status, String preparedBy, Instant preparedAt, String decidedBy, Instant decidedAt,
            String decisionReason) {
    }

    /** A kept reconciliation: its summary and the statement exactly as it was prepared. */
    record Kept(Summary summary, ReconService.Reconciliation statement) {
    }

    /** The date of the latest completed (approved) reconciliation of the account. */
    Optional<LocalDate> lastApproved(long bankAccountId) {
        return jdbc.sql("SELECT TOP 1 as_of FROM brec.reconciliation WHERE bank_account_id = :b AND status = 'APPROVED' ORDER BY as_of DESC")
                .param("b", bankAccountId).query(LocalDate.class).optional();
    }

    UUID insert(long bankAccountId, ReconService.Reconciliation r, String explanation, long preparedBy) {
        if (jdbc.sql("SELECT COUNT(*) FROM brec.reconciliation WHERE bank_account_id = :b AND status = 'PENDING'").param("b", bankAccountId)
                .query(Long.class).single() > 0) {
            throw new Errors.Conflict("RECONCILIATION_PENDING", "A reconciliation of this account is already waiting for review");
        }
        var last = lastApproved(bankAccountId);
        if (last.isPresent() && !r.asOf().isAfter(last.get())) {
            throw new Errors.RuleViolation("RECONCILIATION_DATE", "The account is reconciled up to " + last.get() + "; the next one must be dated after it");
        }
        String snapshot;
        try {
            snapshot = json.writeValueAsString(r);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot keep the reconciliation statement", e);
        }
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO brec.reconciliation (public_id, bank_account_id, as_of, bank_balance, outstanding_checks, deposits_in_transit, adjusted_bank,
                                                 book_balance, adjusted_book, difference, explanation, snapshot, status, prepared_by, prepared_at)
                VALUES (:id, :b, :d, :bank, :oc, :dit, :ab, :book, :abook, :diff, :why, :snap, 'PENDING', :by, :at)""")
                .param("id", id).param("b", bankAccountId).param("d", r.asOf()).param("bank", r.bankBalance())
                .param("oc", r.outstandingChecksTotal()).param("dit", r.depositsInTransitTotal()).param("ab", r.adjustedBankBalance())
                .param("book", r.bookBalance()).param("abook", r.adjustedBookBalance()).param("diff", r.difference())
                .param("why", new SqlParameterValue(Types.NVARCHAR, explanation)).param("snap", snapshot).param("by", preparedBy)
                .param("at", utc(clock.now())).update();
        return id;
    }

    void workflowStarted(UUID id, UUID instance) {
        jdbc.sql("UPDATE brec.reconciliation SET workflow_instance_id = :wf WHERE public_id = :id").param("wf", instance).param("id", id).update();
    }

    @EventListener
    @Transactional
    void on(WorkflowEvents.InstanceCompleted e) {
        if (!WORKFLOW.equals(e.documentType())) {
            return;
        }
        var id = UUID.fromString(e.documentRef());
        var approved = e.outcome() == WorkflowEvents.Outcome.APPROVED;
        var updated = jdbc.sql("""
                UPDATE brec.reconciliation SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :why
                WHERE public_id = :id AND status = 'PENDING'""")
                .param("s", approved ? "APPROVED" : "REJECTED").param("by", new SqlParameterValue(Types.BIGINT, e.actorUserId()))
                .param("at", utc(clock.now())).param("why", new SqlParameterValue(Types.NVARCHAR,
                        e.reason() == null ? null : e.reason().length() > 500 ? e.reason().substring(0, 500) : e.reason()))
                .param("id", id).update();
        if (updated > 0) {
            audit.record(AuditEntry.of("bankreconciliation", "reconciliation", approved ? "RECONCILIATION_APPROVED" : "RECONCILIATION_REJECTED")
                    .object("BankReconciliation", id).reason(e.reason()).build());
        }
    }

    List<Summary> history(long bankAccountId) {
        return jdbc.sql(SELECT + " WHERE bank_account_id = :b ORDER BY as_of DESC, id DESC").param("b", bankAccountId)
                .query((rs, n) -> summary(rs)).list();
    }

    Optional<Kept> get(UUID id) {
        return jdbc.sql(SELECT + " WHERE public_id = :id").param("id", id).query((rs, n) -> {
            ReconService.Reconciliation statement;
            try {
                statement = json.readValue(rs.getString(15), ReconService.Reconciliation.class);
            } catch (Exception ex) {
                throw new IllegalStateException("Kept reconciliation " + id + " cannot be read", ex);
            }
            return new Kept(summary(rs), statement);
        }).optional();
    }

    long bankAccountOf(UUID id) {
        return jdbc.sql("SELECT bank_account_id FROM brec.reconciliation WHERE public_id = :id").param("id", id).query(Long.class).optional()
                .orElseThrow(() -> new Errors.NotFound("Bank reconciliation " + id));
    }

    private static final String SELECT = """
            SELECT public_id, as_of, bank_balance, adjusted_bank, book_balance, adjusted_book, difference, explanation, status,
                   prepared_by, prepared_at, decided_by, decided_at, decision_reason, snapshot
            FROM brec.reconciliation
            """;

    private Summary summary(java.sql.ResultSet rs) throws java.sql.SQLException {
        var decidedBy = rs.getObject(12) == null ? null : rs.getLong(12);
        var decidedAt = rs.getObject(13, LocalDateTime.class);
        return new Summary(rs.getObject(1, UUID.class), rs.getObject(2, LocalDate.class), money(rs.getBigDecimal(3)), money(rs.getBigDecimal(4)),
                money(rs.getBigDecimal(5)), money(rs.getBigDecimal(6)), money(rs.getBigDecimal(7)), rs.getString(8), rs.getString(9),
                name(rs.getLong(10)), rs.getObject(11, LocalDateTime.class).toInstant(ZoneOffset.UTC), name(decidedBy),
                decidedAt == null ? null : decidedAt.toInstant(ZoneOffset.UTC), rs.getString(14));
    }

    private static BigDecimal money(BigDecimal v) {
        return v.setScale(2, java.math.RoundingMode.HALF_UP);
    }

    private String name(Long userId) {
        return userId == null ? null : users.find(userId).map(UserDirectory.UserRef::displayName).orElse("#" + userId);
    }

    private static LocalDateTime utc(Instant i) {
        return LocalDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    static Map<String, String> figures(ReconService.Reconciliation r) {
        return Map.of("asOf", r.asOf().toString(), "difference", r.difference().toPlainString());
    }
}
