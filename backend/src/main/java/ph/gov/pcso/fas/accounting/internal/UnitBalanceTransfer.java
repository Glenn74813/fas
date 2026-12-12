package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.organization.UnitSuccessions;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The balance-transfer journal of a closing unit (TOR 1.3, 1.6): every account and fund with a posted balance at the
 * closing unit is moved to its named successor on the closing unit's last day. The journal is prepared as a draft
 * manual journal by the accountant and goes through the normal journal approval ({@value JournalService#WORKFLOW});
 * once it is posted the unit holds no balance and can be closed.
 */
@Service
class UnitBalanceTransfer {

    /** One account and fund the closing unit holds a balance in (debit-positive). */
    record BalanceLine(String accountCode, String accountName, String fundCode, BigDecimal balance) {
    }

    record Preview(UUID unitId, String unitCode, UUID successorId, String successorCode, java.time.LocalDate transferDate, List<BalanceLine> balances,
            UUID journalId, String journalStatus) {
    }

    private final JdbcClient jdbc;
    private final JournalService journals;
    private final OrgDirectory org;
    private final UnitSuccessions successions;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    UnitBalanceTransfer(JdbcClient jdbc, JournalService journals, OrgDirectory org, UnitSuccessions successions, AccessGuard access,
            CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.journals = journals;
        this.org = org;
        this.successions = successions;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    /** The balances the closing unit holds and its successor, before the journal is prepared. */
    @Transactional(readOnly = true)
    public Preview preview(UUID unitId) {
        access.require(JournalService.READ);
        var unit = jdbcUnit(unitId);
        var successor = org.successorOf(unit.id()).orElse(null);
        var status = successor == null || successor.transferJournalId() == null ? null
                : jdbc.sql("SELECT status FROM acct.journal WHERE public_id = :id").param("id", successor.transferJournalId()).query(String.class).optional()
                        .orElse(null);
        return new Preview(unitId, unit.code(), successor == null ? null : successor.unitPublicId(), successor == null ? null : successor.code(),
                successor == null ? null : successor.effectiveDate().minusDays(1), balances(unit.id()),
                successor == null ? null : successor.transferJournalId(), status);
    }

    /** Prepares the draft journal moving every balance of the unit to its successor; the preparer submits it for approval. */
    @Transactional
    public JournalService.JournalView prepare(UUID unitId) {
        access.require(JournalService.CREATE);
        var unit = jdbcUnit(unitId);
        var successor = org.successorOf(unit.id())
                .orElseThrow(() -> new Errors.RuleViolation("NO_SUCCESSOR", "Name the unit's successor in Organization structure first"));
        if (successor.transferJournalId() != null) {
            var status = jdbc.sql("SELECT status FROM acct.journal WHERE public_id = :id").param("id", successor.transferJournalId()).query(String.class)
                    .optional().orElse("CANCELLED");
            if (!"REJECTED".equals(status) && !"CANCELLED".equals(status)) {
                throw new Errors.Conflict("TRANSFER_PREPARED", "The balance-transfer journal was already prepared; it is " + status.toLowerCase().replace('_', ' '));
            }
        }
        var balances = balances(unit.id());
        if (balances.isEmpty()) {
            throw new Errors.RuleViolation("NOTHING_TO_TRANSFER", unit.code() + " holds no balance in the general ledger");
        }
        var date = successor.effectiveDate().minusDays(1);
        var lines = new ArrayList<JournalService.LineInput>();
        var text = "Transfer to " + successor.code() + ", successor of " + unit.code();
        for (var b : balances) {
            var debitBalance = b.balance().signum() > 0;
            var amount = b.balance().abs();
            // close the balance at the unit and carry it to the successor, same account and fund
            lines.add(new JournalService.LineInput(b.accountCode(), b.fundCode(), unitId, text, debitBalance ? null : amount, debitBalance ? amount : null,
                    null, null));
            lines.add(new JournalService.LineInput(b.accountCode(), b.fundCode(), successor.unitPublicId(), text, debitBalance ? amount : null,
                    debitBalance ? null : amount, null, null));
        }
        var view = journals.create(new JournalService.JournalInput(date, date, false,
                "Balance transfer of " + unit.code() + " " + unit.name() + " to its successor " + successor.code() + " on closing (unit succession)", null, lines));
        successions.recordTransferJournal(unit.id(), view.id(), view.journalNo() == null ? "Draft" : view.journalNo(), currentUser.requireId());
        audit.record(AuditEntry.of("accounting", "journal", "UNIT_BALANCE_TRANSFER_PREPARED").object("Journal", view.id())
                .severity(AuditEntry.Severity.MEDIUM).after(Map.of("from", unit.code(), "to", successor.code(), "lines", lines.size())).build());
        return view;
    }

    private OrgDirectory.UnitRef jdbcUnit(UUID unitId) {
        var id = jdbc.sql("SELECT id FROM org.org_unit WHERE public_id = :id").param("id", unitId).query(Long.class).optional()
                .orElseThrow(() -> new Errors.NotFound("Org unit"));
        return org.unit(id).orElseThrow(() -> new Errors.NotFound("Org unit"));
    }

    private List<BalanceLine> balances(long unitId) {
        return jdbc.sql("""
                SELECT a.code, v.name, b.fund_code, SUM(b.debit_total - b.credit_total)
                FROM acct.gl_balance b JOIN acct.account a ON a.id = b.account_id
                OUTER APPLY (SELECT TOP 1 av.name FROM acct.account_version av WHERE av.account_id = a.id ORDER BY av.valid_from DESC) v
                WHERE b.org_unit_id = :u
                GROUP BY a.code, v.name, b.fund_code
                HAVING SUM(b.debit_total - b.credit_total) <> 0
                ORDER BY a.code, b.fund_code""").param("u", unitId)
                .query((rs, n) -> new BalanceLine(rs.getString(1), rs.getString(2), rs.getString(3), rs.getBigDecimal(4))).list();
    }
}

@RestController
class UnitBalanceTransferController {

    private final UnitBalanceTransfer transfers;

    UnitBalanceTransferController(UnitBalanceTransfer transfers) {
        this.transfers = transfers;
    }

    /** The balances a closing unit holds, its successor and the transfer journal if prepared. */
    @GetMapping("/api/v1/accounting/unit-transfers/{unitId}")
    public UnitBalanceTransfer.Preview preview(@PathVariable UUID unitId) {
        return transfers.preview(unitId);
    }

    /** Prepares the draft balance-transfer journal to the successor (then submitted for approval in Journals). */
    @PostMapping("/api/v1/accounting/unit-transfers/{unitId}")
    public JournalService.JournalView prepare(@PathVariable UUID unitId) {
        return transfers.prepare(unitId);
    }
}
