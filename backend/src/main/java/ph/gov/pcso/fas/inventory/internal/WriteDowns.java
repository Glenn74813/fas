package ph.gov.pcso.fas.inventory.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Write-down of inventory to net realizable value (PFRS/IPSAS inventories; GAM Vol. I ch. 8) when what is on hand of
 * an item is worth less than its cost (obsolete, damaged, prices fallen). Prepared with the NRV per unit and its basis,
 * approved by another person ({@value #WORKFLOW}); on approval the value on hand becomes quantity × NRV, the stock card
 * shows a REVALUE line, and Dr {@code INVENTORY/WRITE_DOWN_LOSS} / Cr {@code INVENTORY/STOCK} is posted for the
 * category. Quantities do not change.
 */
@Service
class WriteDownService {

    static final String WORKFLOW = "INV_WRITE_DOWN";
    static final String CREATE = "inv:adjust:create";

    record WriteDownInput(String itemCode, String warehouseCode, String fundCode, LocalDate date, BigDecimal nrvPerUnit, String basis) {
    }

    record WriteDownView(UUID id, String itemCode, String itemName, String warehouseCode, String fundCode, LocalDate date, BigDecimal quantity,
            BigDecimal costBefore, BigDecimal nrvPerUnit, BigDecimal writeDown, String basis, String status, UUID journalId, Instant preparedAt) {
    }

    private final JdbcClient jdbc;
    private final ItemRepository items;
    private final ItemCategoryRepository categories;
    private final WarehouseRepository warehouses;
    private final StockBalanceRepository balances;
    private final StockLedger ledger;
    private final OrgDirectory org;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    WriteDownService(JdbcClient jdbc, ItemRepository items, ItemCategoryRepository categories, WarehouseRepository warehouses, StockBalanceRepository balances,
            StockLedger ledger, OrgDirectory org, PostingApi posting, AccountDetermination rules, WorkflowApi workflow, AccessGuard access,
            CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.items = items;
        this.categories = categories;
        this.warehouses = warehouses;
        this.balances = balances;
        this.ledger = ledger;
        this.org = org;
        this.posting = posting;
        this.rules = rules;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    @Transactional
    public WriteDownView request(WriteDownInput in) {
        access.requireAny(CREATE);
        var item = items.findByItemCode(in.itemCode() == null ? "" : in.itemCode().trim()).orElseThrow(() -> new Errors.NotFound("Item"));
        var wh = warehouses.findByCode(in.warehouseCode() == null ? "" : in.warehouseCode().trim()).orElseThrow(() -> new Errors.NotFound("Warehouse"));
        var fund = in.fundCode() == null ? "" : in.fundCode().trim().toUpperCase(Locale.ROOT);
        access.require(CREATE, AccessGuard.Scope.of(wh.getOrgUnitId(), fund)); // placed by its warehouse (Inc 166)
        var date = in.date() == null ? clock.today() : in.date();
        if (date.isAfter(clock.today())) {
            throw new Errors.RuleViolation("FUTURE_DATE", "The write-down cannot be dated in the future");
        }
        if (in.nrvPerUnit() == null || in.nrvPerUnit().signum() < 0 || in.nrvPerUnit().stripTrailingZeros().scale() > 4) {
            throw new Errors.RuleViolation("INVALID_AMOUNT", "Give the net realizable value per unit (zero or more)");
        }
        if (in.basis() == null || in.basis().isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Give the basis of the net realizable value (e.g. the inspection report or current price quotes)");
        }
        var bal = balances.lock(item.getId(), wh.getId(), fund).orElseThrow(() -> new Errors.RuleViolation("OUT_OF_STOCK",
                item.getItemCode() + " is not on hand in " + wh.getCode() + " for the " + fund + " fund"));
        var nrvValue = bal.getQuantity().multiply(in.nrvPerUnit()).setScale(2, RoundingMode.HALF_UP);
        var down = bal.getTotalCost().subtract(nrvValue);
        if (down.signum() <= 0) {
            throw new Errors.RuleViolation("NOT_BELOW_COST", "At " + in.nrvPerUnit().toPlainString() + " a unit the stock is worth " + nrvValue.toPlainString()
                    + ", not less than its cost of " + bal.getTotalCost().toPlainString());
        }
        if (jdbc.sql("SELECT COUNT(*) FROM inv.write_down WHERE item_id = :i AND warehouse_id = :w AND fund_code = :f AND status = 'PENDING'")
                .param("i", item.getId()).param("w", wh.getId()).param("f", fund).query(Integer.class).single() > 0) {
            throw new Errors.Conflict("WRITE_DOWN_PENDING", "A write-down of " + item.getItemCode() + " here is already awaiting approval");
        }
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO inv.write_down (public_id, item_id, warehouse_id, fund_code, write_down_date, quantity, cost_before, nrv_per_unit, write_down, basis,
                                            status, prepared_by, prepared_at)
                VALUES (:id, :i, :w, :f, :d, :q, :c, :n, :x, :b, 'PENDING', :by, SYSUTCDATETIME())""").param("id", id).param("i", item.getId())
                .param("w", wh.getId()).param("f", fund).param("d", date).param("q", bal.getQuantity()).param("c", bal.getTotalCost())
                .param("n", in.nrvPerUnit()).param("x", down).param("b", in.basis().trim()).param("by", currentUser.requireId()).update();
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, id.toString(), "Write-down of " + item.getItemCode() + " in " + wh.getCode() + " · "
                + down.toPlainString(), down, "PHP", fund, wh.getOrgUnitId(), Set.of()));
        audit.record(AuditEntry.of(MasterDataService.MODULE, "write-downs", "WRITE_DOWN_REQUESTED").object("Item", item.getItemCode())
                .after(Map.of("warehouse", wh.getCode(), "writeDown", down.toPlainString())).reason(in.basis()).build());
        return get(id);
    }

    @EventListener
    @Transactional
    void on(WorkflowEvents.InstanceCompleted e) {
        if (!WORKFLOW.equals(e.documentType())) {
            return;
        }
        var id = UUID.fromString(e.documentRef());
        var row = jdbc.sql("SELECT item_id, warehouse_id, fund_code, write_down_date, nrv_per_unit, status FROM inv.write_down WHERE public_id = :id")
                .param("id", id).query((rs, n) -> new Object[] {rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getObject(4, LocalDate.class),
                        rs.getBigDecimal(5), rs.getString(6)}).single();
        if (!"PENDING".equals(row[5])) {
            return;
        }
        if (e.outcome() != WorkflowEvents.Outcome.APPROVED) {
            jdbc.sql("UPDATE inv.write_down SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :r WHERE public_id = :id")
                    .param("s", e.outcome() == WorkflowEvents.Outcome.REJECTED ? "REJECTED" : "CANCELLED").param("by", e.actorUserId()).param("r", e.reason())
                    .param("at", java.time.LocalDateTime.ofInstant(clock.now(), java.time.ZoneOffset.UTC))
                    .param("id", id).update();
            return;
        }
        var item = items.findById((long) row[0]).orElseThrow();
        var wh = warehouses.findById((long) row[1]).orElseThrow();
        var fund = (String) row[2];
        var date = (LocalDate) row[3];
        // the quantity may have moved since it was prepared: the value on hand now becomes quantity now × NRV
        var bal = balances.lock(item.getId(), wh.getId(), fund).orElseThrow();
        var newValue = bal.getQuantity().multiply((BigDecimal) row[4]);
        var no = "NRV-" + item.getItemCode() + "-" + date;
        var down = ledger.revalue(item.getId(), wh.getId(), fund, clock.today(), newValue, new StockMovement.Refs("NRV", no, null, null, null, null, null, null,
                null, null));
        var cat = categories.findById(item.getCategoryId()).orElseThrow().getCode();
        var unit = org.unit(wh.getOrgUnitId()).orElseThrow().publicId();
        var text = "Write-down of " + item.getItemCode() + " to net realizable value";
        var journal = posting.post(new PostingApi.PostingRequest(MasterDataService.MODULE, "WRITE_DOWN", no, "APPROVED", "inv-nrv:" + id, date, clock.today(), false,
                text, List.of(
                        new PostingApi.Line(rules.account("INVENTORY", "WRITE_DOWN_LOSS", fund, cat, date), fund, unit, down, null, text, null, null),
                        new PostingApi.Line(rules.account("INVENTORY", "STOCK", fund, cat, date), fund, unit, null, down, text, null, null)))
                .approvedBy(e.initiatorUserId(), null, e.actorUserId(), clock.now())).journalId();
        jdbc.sql("UPDATE inv.write_down SET status = 'APPROVED', write_down = :x, journal_id = :j, decided_by = :by, decided_at = :at, decision_reason = :r "
                + "WHERE public_id = :id").param("at", java.time.LocalDateTime.ofInstant(clock.now(), java.time.ZoneOffset.UTC)).param("x", down).param("j", journal).param("by", e.actorUserId()).param("r", e.reason()).param("id", id).update();
        audit.record(AuditEntry.of(MasterDataService.MODULE, "write-downs", "WRITE_DOWN_APPROVED").object("Item", item.getItemCode())
                .severity(AuditEntry.Severity.HIGH).after(Map.of("writeDown", down.toPlainString())).reason(e.reason()).build());
    }

    @Transactional(readOnly = true)
    public List<WriteDownView> list() {
        var f = ph.gov.pcso.fas.shared.security.OfficeFilter.of(access.requireAny(MasterDataService.READ), "w.org_unit_id", "x.fund_code", "sc");
        return jdbc.sql("SELECT x.public_id FROM inv.write_down x JOIN inv.warehouse w ON w.id = x.warehouse_id WHERE " + f.sql()
                + " ORDER BY x.write_down_date DESC, x.id DESC").params(f.params()).query(UUID.class).list().stream().map(this::get).toList();
    }

    private WriteDownView get(UUID id) {
        return jdbc.sql("""
                SELECT x.public_id, i.item_code, i.name, w.code, x.fund_code, x.write_down_date, x.quantity, x.cost_before, x.nrv_per_unit, x.write_down, x.basis,
                       x.status, x.journal_id, x.prepared_at
                FROM inv.write_down x JOIN inv.item i ON i.id = x.item_id JOIN inv.warehouse w ON w.id = x.warehouse_id WHERE x.public_id = :id""")
                .param("id", id).query((rs, n) -> new WriteDownView(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getObject(6, LocalDate.class), rs.getBigDecimal(7), rs.getBigDecimal(8), rs.getBigDecimal(9), rs.getBigDecimal(10),
                        rs.getString(11), rs.getString(12), rs.getObject(13, UUID.class), rs.getTimestamp(14).toInstant())).single();
    }
}

@RestController
@RequestMapping("/api/v1/inventory/write-downs")
class WriteDownController {

    private final WriteDownService writeDowns;

    WriteDownController(WriteDownService writeDowns) {
        this.writeDowns = writeDowns;
    }

    @GetMapping
    public List<WriteDownService.WriteDownView> list() {
        return writeDowns.list();
    }

    @PostMapping
    public WriteDownService.WriteDownView request(@RequestBody WriteDownService.WriteDownInput in) {
        return writeDowns.request(in);
    }
}
