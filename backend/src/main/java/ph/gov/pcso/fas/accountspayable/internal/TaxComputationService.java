package ph.gov.pcso.fas.accountspayable.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.suppliers.SupplierDirectory;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

/**
 * Monthly computations that end in disbursement vouchers (TOR 11.4, 11.5):
 * <ul>
 * <li>DST: documentary stamp tax on the month's retail receipts (sales of each game, rev.sales_line by sales date):
 * tickets = receipts / ticket price; tax per ticket = rate x (1 + further pesos or fraction), per NIRC Sec. 190 as
 * amended; filed on BIR Form 2000 within the due days after the month (NIRC Sec. 200(B)); one voucher to BIR.</li>
 * <li>LGU: the LGUs' shares of the Charity Fund: each sales line's Charity Fund share (rev.allocation_line) goes to the
 * city or municipality of the outlet (ap.lgu_agent) and its province, at the rates of the share table; one voucher per
 * LGU, charged to the Charity Fund.</li>
 * </ul>
 * Each is prepared by one person and approved by another before its vouchers are generated; the setting used (approved
 * version or the built-in legal default) is stated on it.
 */
@Service
class TaxComputationService {

    private final JdbcClient jdbc;
    private final ConfigLookup config;
    private final ObjectMapper json;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final AuditTrail audit;
    private final BusinessClock clock;
    private final VoucherService vouchers;
    private final SupplierDirectory suppliers;

    TaxComputationService(JdbcClient jdbc, ConfigLookup config, ObjectMapper json, AccessGuard access, CurrentUser currentUser, AuditTrail audit,
            BusinessClock clock, VoucherService vouchers, SupplierDirectory suppliers) {
        this.jdbc = jdbc;
        this.config = config;
        this.json = json;
        this.access = access;
        this.currentUser = currentUser;
        this.audit = audit;
        this.clock = clock;
        this.vouchers = vouchers;
        this.suppliers = suppliers;
    }

    record Line(int lineNo, String gameCode, String gameName, UUID lguId, String lguName, String lguType, String province, String role,
            BigDecimal receipts, BigDecimal base, BigDecimal rate, BigDecimal ticketPrice, BigDecimal amount, String dvNo, UUID voucherId) {
    }

    record Computation(UUID id, String kind, String month, String status, String basis, boolean legalDefault, BigDecimal receipts, BigDecimal amount,
            LocalDate dueDate, List<Line> lines, List<String> notes, String preparedBy, Instant preparedAt, String decidedBy, Instant decidedAt,
            String decisionReason, boolean preparedByMe) {
    }

    record Summary(UUID id, String kind, String month, String status, BigDecimal receipts, BigDecimal amount, LocalDate dueDate, String preparedBy,
            Instant preparedAt, int vouchers) {
    }

    // --- computing ---

    /** What the computation for the month would be, without saving it. */
    @Transactional(readOnly = true)
    public Computation preview(String kind, String month) {
        access.require(VoucherService.READ);
        return compute(kind(kind), YearMonth.parse(month));
    }

    private Computation compute(String kind, YearMonth month) {
        return "DST".equals(kind) ? dst(month) : lgu(month);
    }

    private record Sales(String game, String name, String productLine, BigDecimal receipts) {
    }

    private Computation dst(YearMonth month) {
        var used = TaxDefaults.dst(config, json, month.atEndOfMonth());
        var s = used.value();
        var sales = jdbc.sql("""
                SELECT s.game_code, MAX(g.name), MAX(g.product_line), SUM(s.gross_sales)
                FROM rev.sales_line s LEFT JOIN rev.game g ON g.code = s.game_code
                WHERE s.business_date BETWEEN :from AND :to GROUP BY s.game_code ORDER BY s.game_code""")
                .param("from", month.atDay(1)).param("to", month.atEndOfMonth())
                .query((rs, n) -> new Sales(rs.getString(1), rs.getString(2), rs.getString(3), rs.getBigDecimal(4))).list();
        var lines = new ArrayList<Line>();
        var notes = new ArrayList<String>();
        var total = BigDecimal.ZERO;
        var receipts = BigDecimal.ZERO;
        for (var x : sales) {
            var price = s.ticketPrices().getOrDefault(x.game(), x.productLine() == null ? null : s.ticketPrices().get(x.productLine()));
            receipts = receipts.add(x.receipts());
            if (price == null) {
                notes.add("No ticket price is set for " + name(x) + " in " + TaxDefaults.DST_KEY + "; its receipts of " + x.receipts().setScale(2)
                        .toPlainString() + " are not taxed until one is");
                lines.add(new Line(lines.size() + 1, x.game(), x.name(), null, null, null, null, null, x.receipts(), BigDecimal.ZERO, BigDecimal.ZERO, null,
                        BigDecimal.ZERO.setScale(2), null, null));
                continue;
            }
            var tickets = x.receipts().divide(price, 0, RoundingMode.HALF_UP);
            var perTicket = dstPerTicket(s.rate(), s.perPeso(), price);
            var amount = tickets.multiply(perTicket).setScale(2, RoundingMode.HALF_UP);
            total = total.add(amount);
            lines.add(new Line(lines.size() + 1, x.game(), x.name(), null, null, null, null, null, x.receipts(), tickets, perTicket, price, amount, null, null));
        }
        if (sales.isEmpty()) {
            notes.add("No retail receipts were uploaded for the month");
        }
        var due = month.atEndOfMonth().plusDays(s.dueDays() == null ? 5 : s.dueDays());
        return new Computation(null, "DST", month.toString(), null, used.basis(), used.isDefault(), receipts, total, due, lines, notes, null, null, null, null,
                null, false);
    }

    /**
     * DST on one ticket (NIRC Sec. 190): {@code rate} on a ticket costing up to {@code perPeso}, and {@code rate} again
     * on every further {@code perPeso} or fraction of it; so P0.20 x 20 = P4.00 on a P20 ticket.
     */
    static BigDecimal dstPerTicket(BigDecimal rate, BigDecimal perPeso, BigDecimal price) {
        return rate.multiply(price.divide(perPeso, 0, RoundingMode.CEILING).max(BigDecimal.ONE));
    }

    private static String name(Sales x) {
        return x.name() == null ? x.game() : x.name();
    }

    private record Lgu(long id, UUID publicId, String code, String name, String type, Long provinceId, Long supplierId) {
    }

    private Map<Long, Lgu> lgus() {
        var out = new HashMap<Long, Lgu>();
        jdbc.sql("SELECT id, public_id, code, name, lgu_type, province_id, supplier_id FROM ap.lgu").query((rs, n) -> {
            out.put(rs.getLong(1), new Lgu(rs.getLong(1), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4), rs.getString(5),
                    (Long) rs.getObject(6, Long.class), (Long) rs.getObject(7, Long.class)));
            return Boolean.TRUE;
        }).list();
        return out;
    }

    private Computation lgu(YearMonth month) {
        var used = TaxDefaults.lgu(config, json, month.atEndOfMonth());
        var s = used.value();
        var share = "GROSS_SHARE".equals(s.base()) ? "al.gross_share" : "al.net_share";
        record Row(String game, String name, String productLine, Long lguId, String agents, BigDecimal receipts, BigDecimal base) {
        }
        var rows = jdbc.sql("""
                SELECT s.game_code, MAX(g.name), MAX(g.product_line), la.lgu_id,
                       CASE WHEN la.lgu_id IS NULL THEN STRING_AGG(CAST(a.agency_code AS NVARCHAR(MAX)), ', ') END,
                       SUM(s.gross_sales), SUM(%s)
                FROM rev.sales_line s
                JOIN rev.allocation_line al ON al.sales_line_id = s.id AND al.fund_code = :fund
                JOIN ar.agent a ON a.id = s.agent_id
                LEFT JOIN rev.game g ON g.code = s.game_code
                LEFT JOIN ap.lgu_agent la ON la.agent_id = s.agent_id
                WHERE s.business_date BETWEEN :from AND :to
                GROUP BY s.game_code, la.lgu_id ORDER BY s.game_code, la.lgu_id""".formatted(share))
                .param("fund", s.fund()).param("from", month.atDay(1)).param("to", month.atEndOfMonth())
                .query((rs, n) -> new Row(rs.getString(1), rs.getString(2), rs.getString(3), (Long) rs.getObject(4, Long.class), rs.getString(5),
                        rs.getBigDecimal(6), rs.getBigDecimal(7))).list();
        var lgus = lgus();
        var lines = new ArrayList<Line>();
        var notes = new ArrayList<String>();
        var receipts = BigDecimal.ZERO;
        var total = BigDecimal.ZERO;
        for (var r : rows) {
            var rule = s.rules().stream().filter(x -> x.productLines().contains(r.game()) || (r.productLine() != null && x.productLines().contains(r.productLine())))
                    .findFirst().orElse(null);
            if (rule == null) {
                continue; // the game earns no LGU share
            }
            receipts = receipts.add(r.receipts());
            if (r.lguId() == null) {
                notes.add("Sales of " + (r.name() == null ? r.game() : r.name()) + " by outlets with no city or municipality assigned (" + r.agents()
                        + ") carry no LGU share; assign them under LGUs, then compute again");
                continue;
            }
            var city = lgus.get(r.lguId());
            var cityRole = "CITY".equals(city.type()) ? "CITY" : "MUNICIPALITY";
            var parts = new ArrayList<Object[]>();
            parts.add(new Object[] {city, cityRole, rule.rate(cityRole)});
            if (city.provinceId() != null) {
                var provRole = "CITY".equals(city.type()) ? "PROVINCE_OF_CITY" : "PROVINCE_OF_MUNICIPALITY";
                parts.add(new Object[] {lgus.get(city.provinceId()), provRole, rule.rate(provRole)});
            }
            for (var p : parts) {
                var rate = (BigDecimal) p[2];
                if (rate.signum() == 0) {
                    continue;
                }
                var l = (Lgu) p[0];
                var amount = r.base().multiply(rate).setScale(2, RoundingMode.HALF_UP);
                total = total.add(amount);
                var province = l.provinceId() == null ? null : lgus.get(l.provinceId()).name();
                lines.add(new Line(lines.size() + 1, r.game(), r.name(), l.publicId(), l.name(), l.type(), province, ((String) p[1]).startsWith("PROVINCE")
                        ? "PROVINCE" : (String) p[1], r.receipts(), r.base(), rate, null, amount, null, null));
            }
        }
        if (rows.isEmpty()) {
            notes.add("No Charity Fund shares of sales were recorded for the month");
        }
        return new Computation(null, "LGU", month.toString(), null, used.basis(), used.isDefault(), receipts, total, null, lines, notes, null, null, null, null,
                null, false);
    }

    // --- prepare, decide, generate vouchers ---

    @Transactional
    public Computation prepare(String kind, String month) {
        access.require(TaxExemptionService.PREPARE);
        var k = kind(kind);
        var m = YearMonth.parse(month);
        if (!m.isBefore(YearMonth.from(clock.today()))) {
            throw new Errors.RuleViolation("MONTH_NOT_CLOSED", "Compute a month after it has ended");
        }
        var c = compute(k, m);
        if ("LGU".equals(k) && c.notes().stream().anyMatch(n -> n.contains("no city or municipality assigned"))) {
            throw new Errors.RuleViolation("LGU_UNASSIGNED", String.join("; ", c.notes()));
        }
        if (c.amount().signum() == 0) {
            throw new Errors.RuleViolation("NOTHING_DUE", "Nothing is due for " + m + (c.notes().isEmpty() ? "" : ": " + String.join("; ", c.notes())));
        }
        var exists = jdbc.sql("SELECT COUNT(*) FROM ap.tax_computation WHERE kind = :k AND period_month = :m AND status <> 'REJECTED'")
                .param("k", k).param("m", m.atDay(1)).query(Integer.class).single();
        if (exists > 0) {
            throw new Errors.Conflict("COMPUTATION_EXISTS", "The " + label(k) + " for " + m + " is already prepared");
        }
        var used = "DST".equals(k) ? TaxDefaults.dst(config, json, m.atEndOfMonth()).versionId() : TaxDefaults.lgu(config, json, m.atEndOfMonth()).versionId();
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO ap.tax_computation (public_id, kind, period_month, status, basis, setting_version, receipts, amount, due_date, prepared_by,
                                                prepared_at, row_version)
                VALUES (:id, :k, :m, 'PENDING_APPROVAL', :basis, :v, :r, :a, :due, :u, SYSUTCDATETIME(), 0)""")
                .param("id", id).param("k", k).param("m", m.atDay(1)).param("basis", c.basis().length() > 1000 ? c.basis().substring(0, 1000) : c.basis())
                .param("v", used).param("r", c.receipts()).param("a", c.amount()).param("due", c.dueDate()).param("u", currentUser.requireId()).update();
        long rowId = jdbc.sql("SELECT id FROM ap.tax_computation WHERE public_id = :id").param("id", id).query(Long.class).single();
        var lguIds = new HashMap<UUID, Long>();
        lgus().values().forEach(l -> lguIds.put(l.publicId(), l.id()));
        for (var l : c.lines()) {
            jdbc.sql("""
                    INSERT INTO ap.tax_computation_line (computation_id, line_no, game_code, lgu_id, share_role, receipts, base_amount, rate, ticket_price, amount)
                    VALUES (:c, :n, :g, :lgu, :role, :r, :b, :rate, :p, :a)""")
                    .param("c", rowId).param("n", l.lineNo()).param("g", l.gameCode()).param("lgu", l.lguId() == null ? null : lguIds.get(l.lguId()))
                    .param("role", l.role()).param("r", l.receipts()).param("b", l.base()).param("rate", l.rate()).param("p", l.ticketPrice())
                    .param("a", l.amount()).update();
        }
        audit.record(AuditEntry.of(VoucherService.MODULE, "tax-computation", k + "_COMPUTED").object("TaxComputation", id).transactionRef(m.toString())
                .after(Map.of("receipts", c.receipts().toPlainString(), "amount", c.amount().toPlainString(), "basis", used == null ? "legal default" : used.toString()))
                .build());
        return get(id);
    }

    @Transactional
    public Computation decide(UUID id, boolean approve, String reason) {
        access.require(TaxExemptionService.APPROVE);
        var c = get(id);
        if (!"PENDING_APPROVAL".equals(c.status())) {
            throw new Errors.Conflict("COMPUTATION_STATE", "The computation is " + c.status().toLowerCase().replace('_', ' '));
        }
        if (c.preparedByMe()) {
            throw new Errors.RuleViolation("SOD_SAME_USER", "Someone other than who prepared the computation approves it");
        }
        if (!approve && (reason == null || reason.isBlank())) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Give the reason for rejecting");
        }
        jdbc.sql("UPDATE ap.tax_computation SET status = :s, decided_by = :u, decided_at = SYSUTCDATETIME(), decision_reason = :r, row_version = row_version + 1 "
                + "WHERE public_id = :id AND status = 'PENDING_APPROVAL'").param("s", approve ? "APPROVED" : "REJECTED").param("u", currentUser.requireId())
                .param("r", reason == null || reason.isBlank() ? null : reason.trim()).param("id", id).update();
        audit.record(AuditEntry.of(VoucherService.MODULE, "tax-computation", c.kind() + (approve ? "_APPROVED" : "_REJECTED")).object("TaxComputation", id)
                .transactionRef(c.month()).reason(reason).build());
        return get(id);
    }

    /**
     * The approved computation's vouchers, as drafts for the preparer to submit: DST, one voucher to BIR; LGU shares, one
     * voucher per LGU charged to the Charity Fund.
     */
    @Transactional
    public Computation generateVouchers(UUID id, UUID orgUnitId) {
        access.require(VoucherService.CREATE);
        var c = get(id);
        if (!"APPROVED".equals(c.status())) {
            throw new Errors.Conflict("COMPUTATION_STATE", "Vouchers are generated once the computation is approved; it is "
                    + c.status().toLowerCase().replace('_', ' '));
        }
        if (orgUnitId == null) {
            throw new Errors.RuleViolation("ORG_UNIT_REQUIRED", "Choose the office the vouchers are for");
        }
        var month = YearMonth.parse(c.month());
        var date = clock.today();
        long rowId = jdbc.sql("SELECT id FROM ap.tax_computation WHERE public_id = :id").param("id", id).query(Long.class).single();
        if ("DST".equals(c.kind())) {
            var s = TaxDefaults.dst(config, json, month.atEndOfMonth()).value();
            var bir = suppliers.findByCode(s.payeeSupplierCode()).orElseThrow(() -> new Errors.RuleViolation("PAYEE_NOT_FOUND", "The payee "
                    + s.payeeSupplierCode() + " named in " + TaxDefaults.DST_KEY + " is not in the supplier master; add the Bureau of Internal Revenue "
                    + "as a supplier with that code"));
            var ref = "DST-" + month;
            var v = vouchers.create(new VoucherService.VoucherInput(s.fund(), orgUnitId, bir.publicId(), date, "Documentary stamp tax on the retail "
                    + "receipts of " + month + " (BIR Form 2000, due " + c.dueDate() + "); " + c.receipts().setScale(2).toPlainString() + " receipts",
                    List.of(new VoucherService.BillingInput(ref, date, c.amount(), "BIR Form 2000 for " + month)),
                    List.of(new VoucherService.LineInput(s.expenseAccount(), "Documentary stamp tax " + month, c.amount()))));
            link(rowId, null, v.id());
        } else {
            var s = TaxDefaults.lgu(config, json, month.atEndOfMonth()).value();
            var perLgu = new LinkedHashMap<UUID, BigDecimal>();
            c.lines().forEach(l -> perLgu.merge(l.lguId(), l.amount(), BigDecimal::add));
            var lgus = new HashMap<UUID, Lgu>();
            lgus().values().forEach(l -> lgus.put(l.publicId(), l));
            var missing = perLgu.keySet().stream().map(lgus::get).filter(l -> l.supplierId() == null).map(Lgu::name).toList();
            if (!missing.isEmpty()) {
                throw new Errors.RuleViolation("LGU_PAYEE_MISSING", "Name the payee (supplier) of " + String.join(", ", missing) + " under LGUs first");
            }
            for (var e : perLgu.entrySet()) {
                if (e.getValue().signum() == 0) {
                    continue;
                }
                var l = lgus.get(e.getKey());
                var payee = suppliers.findById(l.supplierId()).orElseThrow();
                var ref = "LGU-" + month + "-" + l.code();
                var v = vouchers.create(new VoucherService.VoucherInput(s.fund(), orgUnitId, payee.publicId(), date, "Share of " + l.name()
                        + " in the Charity Fund for " + month + " (" + TaxDefaults.LGU_KEY + ")",
                        List.of(new VoucherService.BillingInput(ref.length() > 60 ? ref.substring(0, 60) : ref, date, e.getValue(), "LGU share " + month)),
                        List.of(new VoucherService.LineInput(s.expenseAccount(), "LGU share " + month + ", " + l.name(), e.getValue()))));
                link(rowId, l.id(), v.id());
            }
        }
        jdbc.sql("UPDATE ap.tax_computation SET status = 'VOUCHERED', row_version = row_version + 1 WHERE id = :id").param("id", rowId).update();
        audit.record(AuditEntry.of(VoucherService.MODULE, "tax-computation", c.kind() + "_VOUCHERED").object("TaxComputation", id).transactionRef(c.month()).build());
        return get(id);
    }

    private void link(long computationId, Long lguId, UUID voucherPublicId) {
        long dv = jdbc.sql("SELECT id FROM ap.disbursement_voucher WHERE public_id = :p").param("p", voucherPublicId).query(Long.class).single();
        jdbc.sql("UPDATE ap.tax_computation_line SET voucher_id = :dv WHERE computation_id = :c AND (:lgu IS NULL OR lgu_id = :lgu)")
                .param("dv", dv).param("c", computationId).param("lgu", lguId).update();
    }

    // --- reading ---

    @Transactional(readOnly = true)
    public List<Summary> list(String kind) {
        access.require(VoucherService.READ);
        return jdbc.sql("""
                SELECT c.public_id, c.kind, c.period_month, c.status, c.receipts, c.amount, c.due_date, u.display_name, c.prepared_at,
                       (SELECT COUNT(DISTINCT l.voucher_id) FROM ap.tax_computation_line l WHERE l.computation_id = c.id)
                FROM ap.tax_computation c JOIN iam.fas_user u ON u.id = c.prepared_by
                WHERE c.kind = :k ORDER BY c.period_month DESC, c.id DESC""").param("k", kind(kind))
                .query((rs, n) -> new Summary(rs.getObject(1, UUID.class), rs.getString(2), YearMonth.from(rs.getObject(3, LocalDate.class)).toString(),
                        rs.getString(4), rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getObject(7, LocalDate.class), rs.getString(8),
                        rs.getTimestamp(9).toInstant(), rs.getInt(10))).list();
    }

    @Transactional(readOnly = true)
    public Computation get(UUID id) {
        access.require(VoucherService.READ);
        var me = ph.gov.pcso.fas.shared.context.RequestContext.current().actorUserId();
        var head = jdbc.sql("""
                SELECT c.id, c.kind, c.period_month, c.status, c.basis, c.setting_version, c.receipts, c.amount, c.due_date, p.display_name, c.prepared_at,
                       d.display_name, c.decided_at, c.decision_reason, c.prepared_by
                FROM ap.tax_computation c JOIN iam.fas_user p ON p.id = c.prepared_by LEFT JOIN iam.fas_user d ON d.id = c.decided_by
                WHERE c.public_id = :id""").param("id", id).query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getObject(3, LocalDate.class),
                        rs.getString(4), rs.getString(5), rs.getObject(6, UUID.class), rs.getBigDecimal(7), rs.getBigDecimal(8), rs.getObject(9, LocalDate.class),
                        rs.getString(10), rs.getTimestamp(11).toInstant(), rs.getString(12), rs.getTimestamp(13) == null ? null : rs.getTimestamp(13).toInstant(),
                        rs.getString(14), rs.getLong(15)}).optional().orElseThrow(() -> new Errors.NotFound("Computation"));
        var lgus = lgus();
        var lines = jdbc.sql("""
                SELECT l.line_no, l.game_code, g.name, l.lgu_id, l.share_role, l.receipts, l.base_amount, l.rate, l.ticket_price, l.amount, dv.dv_no, dv.public_id
                FROM ap.tax_computation_line l LEFT JOIN rev.game g ON g.code = l.game_code
                LEFT JOIN ap.disbursement_voucher dv ON dv.id = l.voucher_id
                WHERE l.computation_id = :c ORDER BY l.line_no""").param("c", head[0]).query((rs, n) -> {
                    var lguId = (Long) rs.getObject(4, Long.class);
                    var l = lguId == null ? null : lgus.get(lguId);
                    var province = l == null || l.provinceId() == null ? null : lgus.get(l.provinceId()).name();
                    return new Line(rs.getInt(1), rs.getString(2), rs.getString(3), l == null ? null : l.publicId(), l == null ? null : l.name(),
                            l == null ? null : l.type(), province, rs.getString(5), rs.getBigDecimal(6), rs.getBigDecimal(7), rs.getBigDecimal(8),
                            rs.getBigDecimal(9), rs.getBigDecimal(10), rs.getString(11), rs.getObject(12, UUID.class));
                }).list();
        var notes = new ArrayList<String>();
        lines.stream().filter(l -> "DST".equals(head[1]) && l.ticketPrice() == null).forEach(l -> notes.add("No ticket price was set for " + l.gameName()
                + "; its receipts were not taxed"));
        return new Computation(id, (String) head[1], YearMonth.from((LocalDate) head[2]).toString(), (String) head[3], (String) head[4], head[5] == null,
                (BigDecimal) head[6], (BigDecimal) head[7], (LocalDate) head[8], lines, notes, (String) head[9], (Instant) head[10], (String) head[11],
                (Instant) head[12], (String) head[13], me != null && me == (long) (Long) head[14]);
    }

    /** BIR Form 2000 (Documentary Stamp Tax Declaration/Return) for an approved DST computation. */
    record Form2000(String month, String tin, String taxpayer, String address, String rdo, String legalBasis, List<Line> lines, BigDecimal taxableBase,
            BigDecimal taxDue, LocalDate dueDate, String status, String dvNo) {
    }

    @Transactional(readOnly = true)
    public Form2000 form2000(UUID id) {
        var c = get(id);
        if (!"DST".equals(c.kind())) {
            throw new Errors.RuleViolation("NOT_DST", "BIR Form 2000 is for documentary stamp tax computations");
        }
        var agent = config.effective(Bir2307Service.AGENT_KEY, clock.today()).map(v -> Bir2307Service.parseAgent(v.value(), json)).orElse(null);
        return new Form2000(c.month(), agent == null ? null : Bir2307Service.tin(agent.tin()), agent == null ? null : agent.name(),
                agent == null ? null : agent.address(), agent == null ? null : agent.rdo(), "NIRC Sec. 190 as amended by RA 10963", c.lines(), c.receipts(),
                c.amount(), c.dueDate(), c.status(), c.lines().stream().map(Line::dvNo).filter(java.util.Objects::nonNull).findFirst().orElse(null));
    }

    // --- LGUs ---

    record LguInput(String code, String name, String type, UUID provinceId, String region, UUID supplierId) {
    }

    record LguView(UUID id, String code, String name, String type, UUID provinceId, String province, String region, UUID supplierId, String payee,
            boolean active, List<String> agents) {
    }

    @Transactional(readOnly = true)
    public List<LguView> lguList() {
        access.require(VoucherService.READ);
        var lgus = lgus();
        var agents = new TreeMap<Long, List<String>>();
        jdbc.sql("SELECT la.lgu_id, a.agency_code FROM ap.lgu_agent la JOIN ar.agent a ON a.id = la.agent_id ORDER BY a.agency_code").query((rs, n) -> {
            agents.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(rs.getString(2));
            return Boolean.TRUE;
        }).list();
        var region = new HashMap<Long, String>();
        var active = new HashMap<Long, Boolean>();
        jdbc.sql("SELECT id, region, active FROM ap.lgu").query((rs, n) -> {
            region.put(rs.getLong(1), rs.getString(2));
            active.put(rs.getLong(1), rs.getBoolean(3));
            return Boolean.TRUE;
        }).list();
        return lgus.values().stream().sorted(java.util.Comparator.comparing(Lgu::name)).map(l -> {
            var p = l.provinceId() == null ? null : lgus.get(l.provinceId());
            var payee = l.supplierId() == null ? null : suppliers.findById(l.supplierId()).orElse(null);
            return new LguView(l.publicId(), l.code(), l.name(), l.type(), p == null ? null : p.publicId(), p == null ? null : p.name(), region.get(l.id()),
                    payee == null ? null : payee.publicId(), payee == null ? null : payee.name(), active.get(l.id()), agents.getOrDefault(l.id(), List.of()));
        }).toList();
    }

    @Transactional
    public LguView saveLgu(UUID id, LguInput in) {
        access.require(TaxExemptionService.PREPARE);
        if (in.code() == null || in.code().isBlank() || in.name() == null || in.name().isBlank() || !List.of("PROVINCE", "CITY", "MUNICIPALITY").contains(in.type())) {
            throw new Errors.RuleViolation("LGU_INCOMPLETE", "Give the LGU's code, name and type (province, city or municipality)");
        }
        Long province = null;
        if (in.provinceId() != null) {
            province = jdbc.sql("SELECT id FROM ap.lgu WHERE public_id = :p AND lgu_type = 'PROVINCE'").param("p", in.provinceId()).query(Long.class).optional()
                    .orElseThrow(() -> new Errors.RuleViolation("LGU_PROVINCE", "The province is not in the LGU list"));
        }
        if ("MUNICIPALITY".equals(in.type()) && province == null) {
            throw new Errors.RuleViolation("LGU_PROVINCE", "A municipality names its province");
        }
        if ("PROVINCE".equals(in.type()) && province != null) {
            throw new Errors.RuleViolation("LGU_PROVINCE", "A province has no province above it");
        }
        Long supplier = in.supplierId() == null ? null : suppliers.find(in.supplierId()).map(SupplierDirectory.SupplierRef::id)
                .orElseThrow(() -> new Errors.NotFound("Supplier"));
        var publicId = id == null ? UUID.randomUUID() : id;
        if (id == null) {
            if (jdbc.sql("SELECT COUNT(*) FROM ap.lgu WHERE code = :c").param("c", in.code().trim()).query(Integer.class).single() > 0) {
                throw new Errors.Conflict("LGU_EXISTS", "LGU " + in.code().trim() + " is already in the list");
            }
            jdbc.sql("""
                    INSERT INTO ap.lgu (public_id, code, name, lgu_type, province_id, region, supplier_id, active, created_by, created_at, row_version)
                    VALUES (:id, :c, :n, :t, :p, :r, :s, 1, :u, SYSUTCDATETIME(), 0)""").param("id", publicId).param("c", in.code().trim())
                    .param("n", in.name().trim()).param("t", in.type()).param("p", province).param("r", in.region()).param("s", supplier)
                    .param("u", currentUser.requireId()).update();
        } else {
            jdbc.sql("UPDATE ap.lgu SET name = :n, lgu_type = :t, province_id = :p, region = :r, supplier_id = :s, row_version = row_version + 1 WHERE public_id = :id")
                    .param("n", in.name().trim()).param("t", in.type()).param("p", province).param("r", in.region()).param("s", supplier).param("id", id).update();
        }
        audit.record(AuditEntry.of(VoucherService.MODULE, "lgu", id == null ? "LGU_ADDED" : "LGU_CHANGED").object("Lgu", publicId).transactionRef(in.code())
                .after(Map.of("name", in.name(), "type", in.type(), "payee", supplier == null ? "" : supplier.toString())).build());
        return lguList().stream().filter(l -> l.id().equals(publicId)).findFirst().orElseThrow();
    }

    /** The city or municipality where these outlets sell (TOR 11.5); an outlet belongs to one LGU at a time. */
    @Transactional
    public LguView assignAgents(UUID lguId, List<String> agentCodes) {
        access.require(TaxExemptionService.PREPARE);
        var lgu = jdbc.sql("SELECT id, lgu_type FROM ap.lgu WHERE public_id = :p").param("p", lguId).query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2)})
                .optional().orElseThrow(() -> new Errors.NotFound("LGU"));
        if ("PROVINCE".equals(lgu[1])) {
            throw new Errors.RuleViolation("LGU_PROVINCE", "Assign outlets to their city or municipality; the province's share follows");
        }
        var unknown = new ArrayList<String>();
        for (var code : agentCodes == null ? List.<String>of() : agentCodes) {
            var agent = jdbc.sql("SELECT id FROM ar.agent WHERE agency_code = :c").param("c", code.trim()).query(Long.class).optional();
            if (agent.isEmpty()) {
                unknown.add(code);
                continue;
            }
            jdbc.sql("DELETE FROM ap.lgu_agent WHERE agent_id = :a").param("a", agent.get()).update();
            jdbc.sql("INSERT INTO ap.lgu_agent (agent_id, lgu_id, assigned_by, assigned_at) VALUES (:a, :l, :u, SYSUTCDATETIME())")
                    .param("a", agent.get()).param("l", lgu[0]).param("u", currentUser.requireId()).update();
        }
        if (!unknown.isEmpty()) {
            throw new Errors.RuleViolation("AGENT_NOT_FOUND", "No agent has the code " + String.join(", ", unknown));
        }
        audit.record(AuditEntry.of(VoucherService.MODULE, "lgu", "LGU_OUTLETS_ASSIGNED").object("Lgu", lguId)
                .after(Map.of("agents", String.join(",", agentCodes))).build());
        return lguList().stream().filter(l -> l.id().equals(lguId)).findFirst().orElseThrow();
    }

    private static String kind(String kind) {
        if (!"DST".equals(kind) && !"LGU".equals(kind)) {
            throw new Errors.RuleViolation("INVALID_KIND", "The computation is DST or LGU");
        }
        return kind;
    }

    private static String label(String kind) {
        return "DST".equals(kind) ? "documentary stamp tax computation" : "LGU share computation";
    }
}
