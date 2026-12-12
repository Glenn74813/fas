package ph.gov.pcso.fas.organization.internal;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.UnitClosureCheck;
import ph.gov.pcso.fas.organization.UnitSuccessions;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Closing a financial unit (TOR 1.3, 1.6): what still stops it closing, in every module (GL balances, open documents,
 * property, agents, warehouses, bank accounts, funds), and the successor named to take over its records and balances.
 * The successor's balance-transfer journal is prepared in accounting and approved like any other journal.
 */
@Service
class UnitSuccessionService implements UnitSuccessions {

    record SuccessionView(UUID id, UUID fromUnitId, String fromCode, String fromName, UUID toUnitId, String toCode, String toName, LocalDate effectiveDate,
            String reason, String namedBy, Instant namedAt, UUID transferJournalId, String transferJournalRef, String transferPreparedBy,
            Instant transferPreparedAt) {
    }

    /** What stops the unit closing on {@code lastDay}; it can close when {@code blockers} is empty. */
    record ClosureCheck(UUID unitId, String code, String name, LocalDate lastDay, SuccessionView successor, List<UnitClosureCheck.Holding> blockers,
            boolean canClose) {
    }

    record SuccessorInput(UUID successorId, LocalDate effectiveDate, String reason) {
    }

    private final JdbcClient jdbc;
    private final OrgUnitRepository units;
    private final OrgUnitVersionRepository versions;
    private final ObjectProvider<UnitClosureCheck> checks;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    UnitSuccessionService(JdbcClient jdbc, OrgUnitRepository units, OrgUnitVersionRepository versions, ObjectProvider<UnitClosureCheck> checks,
            AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.units = units;
        this.versions = versions;
        this.checks = checks;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    /** Everything the unit still holds, in every module, as of closing on {@code lastDay} (today when null). */
    @Transactional(readOnly = true)
    public ClosureCheck check(UUID unitId, LocalDate lastDay) {
        access.require(OrgService.READ);
        var unit = units.findByPublicId(unitId).orElseThrow(() -> new Errors.NotFound("Org unit"));
        var end = lastDay == null ? clock.today() : lastDay;
        var blockers = blockers(unit.getId(), end);
        var history = versions.findByOrgUnitIdOrderByValidFromAsc(unit.getId());
        var name = history.isEmpty() ? unit.getCode() : history.get(history.size() - 1).getName();
        return new ClosureCheck(unitId, unit.getCode(), name, end, standing(unit.getId()), blockers, blockers.isEmpty());
    }

    /** What stops unit {@code id} closing on {@code end}: its own sub-units and placements here, and each module's holdings. */
    List<UnitClosureCheck.Holding> blockers(long id, LocalDate end) {
        var out = new ArrayList<UnitClosureCheck.Holding>();
        if (versions.hasChildrenOnOrAfter(id, end.plusDays(1))) {
            out.add(new UnitClosureCheck.Holding("Structure", "Units under it", 1, null, "Move or close the units under it first"));
        }
        long placed = jdbc.sql("""
                SELECT COUNT(*) FROM org.unit_dimension WHERE value_unit_id = :u AND withdrawn = 0 AND (valid_to IS NULL OR valid_to > :end)""")
                .param("u", id).param("end", end).query(Long.class).single();
        if (placed > 0) {
            out.add(new UnitClosureCheck.Holding("Structure", "Offices placed under it for reporting", placed, null,
                    "Place those offices under another unit from the day after the last day"));
        }
        checks.orderedStream().forEach(c -> out.addAll(c.holdings(id)));
        return out;
    }

    /** Refuses to close while anything is held; called by {@link OrgService#close}. */
    void requireClosable(long id, String code, LocalDate end) {
        var blockers = blockers(id, end);
        if (!blockers.isEmpty()) {
            throw new Errors.RuleViolation("UNIT_HOLDS_RECORDS", code + " cannot close while it still holds records: "
                    + blockers.stream().map(b -> b.area() + ": " + b.what()).reduce((a, b) -> a + "; " + b).orElse(""),
                    blockers.stream().map(b -> new DomainException.Violation(b.area(), "HOLDS", b.what() + " (" + b.count() + ")"
                            + (b.amount() == null ? "" : ", " + b.amount().toPlainString()) + ". " + b.action())).toList());
        }
        var successor = standing(id);
        if (successor != null && !successor.effectiveDate().equals(end.plusDays(1))) {
            throw new Errors.RuleViolation("SUCCESSION_DATE", "The successor takes over from " + successor.effectiveDate()
                    + "; close the unit on " + successor.effectiveDate().minusDays(1) + " or name the successor again");
        }
    }

    /** Names the unit that takes over this one's records and balances from {@code effectiveDate} (the day after its last). */
    @Transactional
    public SuccessionView nameSuccessor(UUID unitId, SuccessorInput in) {
        access.require(OrgService.MANAGE);
        if (in == null || in.successorId() == null) {
            throw new Errors.RuleViolation("REQUIRED", "Choose the successor unit");
        }
        if (in.reason() == null || in.reason().isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Give the reason, e.g. the board resolution or office order");
        }
        var unit = units.lockByPublicId(unitId).orElseThrow(() -> new Errors.NotFound("Org unit"));
        var to = units.findByPublicId(in.successorId()).orElseThrow(() -> new Errors.NotFound("Successor org unit"));
        var from = in.effectiveDate() == null ? clock.today().plusDays(1) : in.effectiveDate();
        if (to.getId().equals(unit.getId())) {
            throw new Errors.RuleViolation("SELF", "A unit does not succeed itself");
        }
        var history = versions.findByOrgUnitIdOrderByValidFromAsc(unit.getId());
        if (history.get(history.size() - 1).getValidTo() != null) {
            throw new Errors.Conflict("UNIT_CLOSED", "The unit is already closed; its successor was settled when it closed");
        }
        // the balances move to the successor on the closing unit's last day, so both stand in the structure then
        if (versions.findEffective(to.getId(), from).isEmpty() || versions.findEffective(to.getId(), from.minusDays(1)).isEmpty()
                || versions.findEffective(unit.getId(), from.minusDays(1)).isEmpty()) {
            throw new Errors.RuleViolation("SUCCESSOR_NOT_EFFECTIVE", "The successor " + to.getCode() + " and the closing unit must both stand in the structure on "
                    + from.minusDays(1) + ", the closing unit's last day, and the successor on " + from);
        }
        var current = standing(unit.getId());
        if (current != null && current.transferJournalId() != null) {
            throw new Errors.Conflict("TRANSFER_PREPARED", "A balance-transfer journal was prepared for " + current.toCode()
                    + "; cancel it in Journals and withdraw that succession first");
        }
        var by = currentUser.requireId();
        var at = Timestamp.from(clock.now());
        var reason = in.reason().trim();
        if (current != null) {
            jdbc.sql("UPDATE org.unit_succession SET withdrawn_by = :by, withdrawn_at = :at, withdraw_reason = :r WHERE id = :id")
                    .param("by", by).param("at", at).param("r", "Replaced: " + reason).param("id", successionId(current.id())).update();
        }
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO org.unit_succession (public_id, from_unit_id, to_unit_id, effective_date, reason, named_by, named_at)
                VALUES (:id, :f, :t, :d, :r, :by, :at)""").param("id", id).param("f", unit.getId()).param("t", to.getId()).param("d", from)
                .param("r", reason).param("by", by).param("at", at).update();
        audit.record(AuditEntry.of("organization", "structure", "ORG_UNIT_SUCCESSOR_NAMED").object("OrgUnit", unitId).severity(AuditEntry.Severity.MEDIUM)
                .reason(reason).after(Map.of("successor", to.getCode(), "effectiveDate", from.toString())).build());
        return standing(unit.getId());
    }

    /** Withdraws the standing succession (before the unit closes), e.g. when the reorganisation is called off. */
    @Transactional
    public SuccessionView withdraw(UUID unitId, String reason) {
        access.require(OrgService.MANAGE);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Give the reason");
        }
        var unit = units.lockByPublicId(unitId).orElseThrow(() -> new Errors.NotFound("Org unit"));
        var current = standing(unit.getId());
        if (current == null) {
            throw new Errors.NotFound("Successor of " + unit.getCode());
        }
        var history = versions.findByOrgUnitIdOrderByValidFromAsc(unit.getId());
        if (history.get(history.size() - 1).getValidTo() != null) {
            throw new Errors.Conflict("UNIT_CLOSED", "The unit is closed; its successor stands");
        }
        jdbc.sql("UPDATE org.unit_succession SET withdrawn_by = :by, withdrawn_at = :at, withdraw_reason = :r WHERE id = :id")
                .param("by", currentUser.requireId()).param("at", Timestamp.from(clock.now())).param("r", reason.trim())
                .param("id", successionId(current.id())).update();
        audit.record(AuditEntry.of("organization", "structure", "ORG_UNIT_SUCCESSOR_WITHDRAWN").object("OrgUnit", unitId)
                .severity(AuditEntry.Severity.MEDIUM).reason(reason.trim()).before(Map.of("successor", current.toCode())).build());
        return current;
    }

    /** Every succession of the structure, standing ones first (TOR 1.3: the record of reorganisations). */
    @Transactional(readOnly = true)
    public List<SuccessionView> list() {
        access.require(OrgService.READ);
        return query("1 = 1", Map.of());
    }

    @Override
    @Transactional
    public void recordTransferJournal(long fromUnitId, UUID journalId, String journalRef, long preparedBy) {
        var n = jdbc.sql("""
                UPDATE org.unit_succession SET transfer_journal_id = :j, transfer_journal_no = :no, transfer_prepared_by = :by, transfer_prepared_at = :at
                WHERE from_unit_id = :u AND withdrawn_at IS NULL""").param("j", journalId).param("no", journalRef).param("by", preparedBy)
                .param("at", Timestamp.from(clock.now())).param("u", fromUnitId).update();
        if (n != 1) {
            throw new Errors.RuleViolation("NO_SUCCESSOR", "Name the successor before preparing the balance transfer");
        }
    }

    private long successionId(UUID publicId) {
        return jdbc.sql("SELECT id FROM org.unit_succession WHERE public_id = :id").param("id", publicId).query(Long.class).single();
    }

    SuccessionView standing(long fromUnitId) {
        return query("s.from_unit_id = :u AND s.withdrawn_at IS NULL", Map.of("u", fromUnitId)).stream().findFirst().orElse(null);
    }

    private List<SuccessionView> query(String where, Map<String, Object> params) {
        return jdbc.sql("""
                SELECT s.public_id, fu.public_id, fu.code, fn.name, tu.public_id, tu.code, tn.name, s.effective_date, s.reason, nb.display_name, s.named_at,
                       s.transfer_journal_id, s.transfer_journal_no, pb.display_name, s.transfer_prepared_at
                FROM org.unit_succession s
                JOIN org.org_unit fu ON fu.id = s.from_unit_id
                JOIN org.org_unit tu ON tu.id = s.to_unit_id
                OUTER APPLY (SELECT TOP 1 x.name FROM org.org_unit_version x WHERE x.org_unit_id = fu.id ORDER BY x.valid_from DESC) fn
                OUTER APPLY (SELECT TOP 1 x.name FROM org.org_unit_version x WHERE x.org_unit_id = tu.id AND x.valid_from <= s.effective_date
                             ORDER BY x.valid_from DESC) tn
                LEFT JOIN iam.v_user nb ON nb.id = s.named_by
                LEFT JOIN iam.v_user pb ON pb.id = s.transfer_prepared_by
                WHERE %s
                ORDER BY CASE WHEN s.withdrawn_at IS NULL THEN 0 ELSE 1 END, s.effective_date DESC, s.id DESC""".formatted(where)).params(params)
                .query((rs, n) -> new SuccessionView(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4),
                        rs.getObject(5, UUID.class), rs.getString(6), rs.getString(7), rs.getObject(8, LocalDate.class), rs.getString(9),
                        rs.getString(10), instant(rs.getObject(11, LocalDateTime.class)), rs.getObject(12, UUID.class), rs.getString(13),
                        rs.getString(14), instant(rs.getObject(15, LocalDateTime.class)))).list();
    }

    private static Instant instant(LocalDateTime utc) {
        return utc == null ? null : utc.toInstant(ZoneOffset.UTC);
    }
}

@RestController
@RequestMapping("/api/v1/org/units/{id}")
class UnitSuccessionController {

    private final UnitSuccessionService successions;

    UnitSuccessionController(UnitSuccessionService successions) {
        this.successions = successions;
    }

    /** What still stops the unit closing on {@code lastDay}, in every module, and its successor. */
    @GetMapping("/closure-check")
    public UnitSuccessionService.ClosureCheck check(@PathVariable UUID id,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate lastDay) {
        return successions.check(id, lastDay);
    }

    @PutMapping("/successor")
    public UnitSuccessionService.SuccessionView nameSuccessor(@PathVariable UUID id, @RequestBody UnitSuccessionService.SuccessorInput in) {
        return successions.nameSuccessor(id, in);
    }

    record Withdraw(String reason) {
    }

    @PostMapping("/successor/withdraw")
    public UnitSuccessionService.SuccessionView withdraw(@PathVariable UUID id, @RequestBody Withdraw in) {
        return successions.withdraw(id, in == null ? null : in.reason());
    }
}

@RestController
@RequestMapping("/api/v1/org")
class UnitSuccessionListController {

    private final UnitSuccessionService successions;

    UnitSuccessionListController(UnitSuccessionService successions) {
        this.successions = successions;
    }

    @GetMapping("/successions")
    public List<UnitSuccessionService.SuccessionView> list() {
        return successions.list();
    }
}
