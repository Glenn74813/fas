package ph.gov.pcso.fas.bankreconciliation.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.billing.OnlinePaymentRecords;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.imports.ImportType;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Settlement reconciliation of the payment gateway (TOR 1.21, MP 14-02). The gateway's settlement (payout) report is
 * uploaded and approved; each payment in it is matched to the online payment recorded in billing (same gateway
 * reference, the amount paid, a payment of the bank account's fund), each payout is posted (Dr the bank account for the
 * net, Dr {@code GATEWAY_SETTLEMENT/FEE} for the fees or MDR withheld, Cr the gateway clearing account
 * {@code BILLING/CASH/ONLINE} for the payments matched, Cr {@code GATEWAY_SETTLEMENT/SUSPENSE} for those not matched),
 * and matched to the bank statement's credit of the net amount. Payments not matched are listed until resolved.
 */
@Service
class GatewaySettlements {

    static final String EVENT = "GATEWAY_SETTLEMENT";
    static final String BILLING_EVENT = "BILLING";
    /** Days after the settlement date within which the payout is expected on the bank statement. */
    static final int BANK_DAYS = 5;

    private final JdbcClient jdbc;
    private final OnlinePaymentRecords payments;
    private final BankAccountDirectory banks;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final OrgDirectory org;
    private final StatementLineRepository lines;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;

    GatewaySettlements(JdbcClient jdbc, OnlinePaymentRecords payments, BankAccountDirectory banks, PostingApi posting, AccountDetermination rules,
            OrgDirectory org, StatementLineRepository lines, AccessGuard access, CurrentUser currentUser, UserDirectory users, BusinessClock clock,
            AuditTrail audit) {
        this.jdbc = jdbc;
        this.payments = payments;
        this.banks = banks;
        this.posting = posting;
        this.rules = rules;
        this.org = org;
        this.lines = lines;
        this.access = access;
        this.currentUser = currentUser;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
    }

    record SettlementView(UUID id, String gateway, String providerRef, LocalDate settlementDate, BigDecimal gross, BigDecimal fee, BigDecimal net,
            String payoutRef, String billNo, String matchStatus, String matchNote, boolean resolved, String resolvedBy, Instant resolvedAt,
            String resolutionNote) {
    }

    record PayoutView(UUID id, String gateway, String payoutRef, String bankAccount, LocalDate settlementDate, BigDecimal gross, BigDecimal fee,
            BigDecimal net, int payments, UUID journalId, String bankRef, LocalDate bankDate, Instant bankMatchedAt) {
    }

    record Summary(long matched, long open, long resolved, List<SettlementView> items) {
    }

    // --- commit of an approved settlement upload ---

    /** Loads, matches and posts the rows of an approved settlement upload, one journal per payout. */
    void commit(List<Map<String, String>> rows, ImportType.CommitContext ctx) {
        var byPayout = new LinkedHashMap<String, List<Map<String, String>>>();
        rows.forEach(r -> byPayout.computeIfAbsent(r.get("gateway") + "|" + r.get("payout_ref"), k -> new ArrayList<>()).add(r));
        var now = clock.now();
        for (var group : byPayout.values()) {
            var first = group.get(0);
            var gateway = first.get("gateway").toUpperCase(Locale.ROOT);
            var bank = banks.findByCode(first.get("bank_account_code")).orElseThrow();
            var date = LocalDate.parse(first.get("settlement_date"));
            var fund = bank.fundCode();
            var gross = BigDecimal.ZERO;
            var fee = BigDecimal.ZERO;
            var matchedGross = BigDecimal.ZERO;
            var payoutId = UUID.randomUUID();
            jdbc.sql("""
                    INSERT INTO brec.gateway_payout (public_id, gateway, payout_ref, bank_account_id, settlement_date, gross, fee, net, row_count,
                        import_job, created_at)
                    VALUES (:id, :g, :p, :b, :d, 0, 0, 0, 0, :j, :at)""").param("id", payoutId).param("g", gateway).param("p", first.get("payout_ref"))
                    .param("b", bank.id()).param("d", date).param("j", ctx.jobId()).param("at", Timestamp.from(now)).update();
            var payout = jdbc.sql("SELECT id FROM brec.gateway_payout WHERE public_id = :id").param("id", payoutId).query(Long.class).single();
            for (var r : group) {
                var g = dec(r.get("gross_amount"));
                var f = dec(r.get("fee_amount"));
                var n = dec(r.get("net_amount"));
                gross = gross.add(g);
                fee = fee.add(f);
                var link = payments.byReference(gateway, r.get("gateway_ref"));
                String status;
                String note;
                if (link.isEmpty()) {
                    status = "UNMATCHED";
                    note = "No online payment with this gateway reference";
                } else if (!"PAID".equals(link.get().status())) {
                    status = "MISMATCH";
                    note = "The online payment is " + readable(link.get().status()) + " here, not paid";
                } else if (link.get().paidAmount() == null || link.get().paidAmount().compareTo(g) != 0) {
                    status = "MISMATCH";
                    note = "Settled " + money(g) + " for a payment recorded at " + money(link.get().paidAmount());
                } else if (!fund.equals(link.get().fundCode())) {
                    status = "MISMATCH";
                    note = "Paid out into a " + fund + " fund account for a bill of the " + link.get().fundCode() + " fund";
                } else if (link.get().settledOn() != null) {
                    status = "MISMATCH";
                    note = "Already settled on " + link.get().settledOn();
                } else {
                    status = "MATCHED";
                    note = null;
                    matchedGross = matchedGross.add(g);
                    payments.settled(link.get().intentId(), date, f, n, ctx.jobId());
                }
                jdbc.sql("""
                        INSERT INTO brec.gateway_settlement (public_id, import_job, payout_id, gateway, provider_ref, settlement_date, gross, fee, net,
                            intent_id, bill_no, match_status, match_note, resolved, created_at)
                        VALUES (:id, :j, :p, :g, :r, :d, :gross, :fee, :net, :intent, :bill, :s, :note, 0, :at)""")
                        .param("id", UUID.randomUUID()).param("j", ctx.jobId()).param("p", payout).param("g", gateway).param("r", r.get("gateway_ref"))
                        .param("d", date).param("gross", sql(g)).param("fee", sql(f)).param("net", sql(n))
                        .param("intent", link.isPresent() ? link.get().intentId() : new SqlParameterValue(Types.VARCHAR, null))
                        .param("bill", link.map(OnlinePaymentRecords.OnlinePayment::billNo).orElse(null), Types.NVARCHAR)
                        .param("s", status).param("note", note, Types.NVARCHAR).param("at", Timestamp.from(now)).update();
            }
            var net = gross.subtract(fee);
            var unit = org.unit(bank.orgUnitId()).orElseThrow().publicId();
            var text = "Gateway payout " + first.get("payout_ref") + " (" + gateway + ") into " + bank.code();
            var postingLines = new ArrayList<PostingApi.Line>();
            postingLines.add(new PostingApi.Line(bank.glAccountCode(), fund, unit, net, null, text, null, null));
            if (fee.signum() > 0) {
                postingLines.add(new PostingApi.Line(rules.account(EVENT, "FEE", fund, gateway, date), fund, unit, fee, null,
                        text + " · fees (MDR)", null, null));
            }
            if (matchedGross.signum() > 0) {
                postingLines.add(new PostingApi.Line(rules.account(BILLING_EVENT, "CASH", fund, "ONLINE", date), fund, unit, null, matchedGross,
                        text + " · payments recorded", null, null));
            }
            var other = gross.subtract(matchedGross);
            if (other.signum() > 0) {
                postingLines.add(new PostingApi.Line(rules.account(EVENT, "SUSPENSE", fund, gateway, date), fund, unit, null, other,
                        text + " · payments not matched (to be cleared)", null, null));
            }
            var posted = posting.post(new PostingApi.PostingRequest("bankreconciliation", "GATEWAY_PAYOUT", payoutId.toString(), EVENT,
                    "gateway-payout:" + gateway + ":" + first.get("payout_ref"), date, clock.today().isBefore(date) ? date : clock.today(), false, text,
                    postingLines).approvedBy(ctx.uploaderUserId(), null, ctx.approverUserId(), now));
            jdbc.sql("UPDATE brec.gateway_payout SET gross = :g, fee = :f, net = :n, row_count = :c, journal_id = :jid WHERE id = :id")
                    .param("g", sql(gross)).param("f", sql(fee)).param("n", sql(net)).param("c", group.size()).param("jid", posted.journalId())
                    .param("id", payout).update();
            audit.record(AuditEntry.of("bankreconciliation", "gateway", "GATEWAY_PAYOUT_POSTED").object("GatewayPayout", payoutId)
                    .transactionRef("import:" + ctx.jobId())
                    .after(Map.of("payout", first.get("payout_ref"), "gross", gross.toPlainString(), "fee", fee.toPlainString(), "net", net.toPlainString(),
                            "matched", matchedGross.toPlainString()))
                    .build());
            matchPayout(payout, ctx.approverUserId());
        }
    }

    // --- bank credits ---

    /** Links an unmatched payout to the bank credit of its net amount, if the statement has it; the line is marked booked. */
    private boolean matchPayout(long payoutId, Long by) {
        var p = jdbc.sql("""
                SELECT bank_account_id, net, settlement_date, payout_ref, journal_id FROM brec.gateway_payout WHERE id = :id AND statement_line_id IS NULL""")
                .param("id", payoutId).query((rs, n) -> new Object[] {rs.getLong(1), rs.getBigDecimal(2), rs.getObject(3, LocalDate.class), rs.getString(4),
                        rs.getObject(5, UUID.class)}).optional();
        if (p.isEmpty()) {
            return false;
        }
        var v = p.get();
        var candidates = jdbc.sql("""
                SELECT l.id, l.public_id, l.bank_ref, l.description FROM brec.statement_line l
                WHERE l.bank_account_id = :b AND l.status = 'UNMATCHED' AND l.credit = :net AND l.txn_date BETWEEN :from AND :to
                  AND l.adjusting_journal_id IS NULL
                  AND NOT EXISTS (SELECT 1 FROM brec.gateway_payout x WHERE x.statement_line_id = l.id)
                ORDER BY l.txn_date, l.id""").param("b", v[0]).param("net", sql((BigDecimal) v[1])).param("from", v[2])
                .param("to", ((LocalDate) v[2]).plusDays(BANK_DAYS))
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4)}).list();
        if (candidates.isEmpty()) {
            return false;
        }
        var ref = (String) v[3];
        var pick = candidates.stream().filter(c -> contains((String) c[2], ref) || contains((String) c[3], ref)).findFirst().orElse(candidates.get(0));
        var line = lines.lockByPublicId((UUID) pick[1]).orElseThrow();
        line.matched("BOOKED", null, "Gateway payout " + ref + ", posted with its settlement (journal " + v[4] + ")", by, clock.now());
        jdbc.sql("UPDATE brec.gateway_payout SET statement_line_id = :l, bank_matched_at = :at WHERE id = :id").param("l", pick[0])
                .param("at", Timestamp.from(clock.now())).param("id", payoutId).update();
        return true;
    }

    /** A credit just loaded from a bank statement: the payout it pays, if one waits for it. */
    void matchStatementLine(StatementLine l) {
        var payout = jdbc.sql("""
                SELECT TOP 1 id FROM brec.gateway_payout WHERE bank_account_id = :b AND statement_line_id IS NULL AND net = :net
                  AND settlement_date BETWEEN :from AND :to ORDER BY settlement_date, id""").param("b", l.getBankAccountId())
                .param("net", sql(l.getCredit())).param("from", l.getTxnDate().minusDays(BANK_DAYS)).param("to", l.getTxnDate())
                .query(Long.class).optional();
        payout.ifPresent(id -> matchPayout(id, null));
    }

    /** Tries again every payout not yet found on a bank statement; returns how many were matched now. */
    @Transactional
    public int matchBankCredits() {
        access.require(ReconService.MATCH);
        var open = jdbc.sql("SELECT id FROM brec.gateway_payout WHERE statement_line_id IS NULL ORDER BY settlement_date").query(Long.class).list();
        int n = 0;
        for (var id : open) {
            if (matchPayout(id, currentUser.requireId())) {
                n++;
            }
        }
        return n;
    }

    // --- views and resolution ---

    @Transactional(readOnly = true)
    public Summary settlements(String status) {
        access.require(ReconService.READ);
        var where = switch (status == null ? "" : status) {
            case "OPEN" -> "WHERE s.match_status <> 'MATCHED' AND s.resolved = 0";
            case "RESOLVED" -> "WHERE s.resolved = 1";
            case "MATCHED" -> "WHERE s.match_status = 'MATCHED'";
            default -> "";
        };
        var items = jdbc.sql("""
                SELECT TOP 1000 s.public_id, s.gateway, s.provider_ref, s.settlement_date, s.gross, s.fee, s.net, p.payout_ref, s.bill_no, s.match_status,
                    s.match_note, s.resolved, s.resolved_by, s.resolved_at, s.resolution_note
                FROM brec.gateway_settlement s JOIN brec.gateway_payout p ON p.id = s.payout_id %s ORDER BY s.settlement_date DESC, s.id DESC"""
                .formatted(where)).query((rs, n) -> new SettlementView(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                        rs.getObject(4, LocalDate.class), two(rs.getBigDecimal(5)), two(rs.getBigDecimal(6)), two(rs.getBigDecimal(7)), rs.getString(8),
                        rs.getString(9), rs.getString(10), rs.getString(11), rs.getBoolean(12), name(rs.getObject(13, Long.class)),
                        utc(rs.getObject(14, LocalDateTime.class)), rs.getString(15))).list();
        var counts = jdbc.sql("""
                SELECT SUM(CASE WHEN match_status = 'MATCHED' THEN 1 ELSE 0 END), SUM(CASE WHEN match_status <> 'MATCHED' AND resolved = 0 THEN 1 ELSE 0 END),
                    SUM(CASE WHEN resolved = 1 THEN 1 ELSE 0 END) FROM brec.gateway_settlement""")
                .query((rs, n) -> new long[] {rs.getLong(1), rs.getLong(2), rs.getLong(3)}).single();
        return new Summary(counts[0], counts[1], counts[2], items);
    }

    @Transactional(readOnly = true)
    public List<PayoutView> payouts() {
        access.require(ReconService.READ);
        return jdbc.sql("""
                SELECT TOP 500 p.public_id, p.gateway, p.payout_ref, b.code, p.settlement_date, p.gross, p.fee, p.net, p.row_count, p.journal_id,
                    l.bank_ref, l.txn_date, p.bank_matched_at
                FROM brec.gateway_payout p JOIN cash.bank_account b ON b.id = p.bank_account_id
                LEFT JOIN brec.statement_line l ON l.id = p.statement_line_id ORDER BY p.settlement_date DESC, p.id DESC""")
                .query((rs, n) -> new PayoutView(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getObject(5, LocalDate.class), two(rs.getBigDecimal(6)), two(rs.getBigDecimal(7)), two(rs.getBigDecimal(8)), rs.getInt(9),
                        rs.getObject(10, UUID.class), rs.getString(11), rs.getObject(12, LocalDate.class), utc(rs.getObject(13, LocalDateTime.class)))).list();
    }

    /** Closes an unmatched or mismatched settlement with a note saying how it was cleared (e.g. the journal out of suspense). */
    @Transactional
    public SettlementView resolve(UUID id, String note) {
        access.require(ReconService.MATCH);
        if (note == null || note.isBlank() || note.length() > 1000) {
            throw new Errors.RuleViolation("NOTE_REQUIRED", "Say how the settlement was cleared (up to 1,000 characters)");
        }
        var updated = jdbc.sql("""
                UPDATE brec.gateway_settlement SET resolved = 1, resolved_by = :u, resolved_at = :at, resolution_note = :n
                WHERE public_id = :id AND resolved = 0 AND match_status <> 'MATCHED'""").param("u", currentUser.requireId())
                .param("at", Timestamp.from(clock.now())).param("n", note.trim()).param("id", id).update();
        if (updated == 0) {
            throw new Errors.Conflict("NOT_OPEN", "This settlement is matched or already resolved");
        }
        audit.record(AuditEntry.of("bankreconciliation", "gateway", "GATEWAY_SETTLEMENT_RESOLVED").object("GatewaySettlement", id).reason(note.trim())
                .build());
        return settlements("").items().stream().filter(s -> s.id().equals(id)).findFirst().orElseThrow();
    }

    // --- helpers ---

    private String name(Long id) {
        return id == null ? null : users.find(id).map(UserDirectory.UserRef::displayName).orElse("#" + id);
    }

    private static boolean contains(String haystack, String needle) {
        return haystack != null && needle != null && haystack.toUpperCase(Locale.ROOT).contains(needle.toUpperCase(Locale.ROOT));
    }

    private static String readable(String status) {
        return status.toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    static String money(BigDecimal v) {
        return v == null ? "nothing" : v.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static BigDecimal dec(String v) {
        return v == null || v.isEmpty() ? BigDecimal.ZERO : new BigDecimal(v);
    }

    private static BigDecimal two(BigDecimal v) {
        return v == null ? null : v.setScale(2, RoundingMode.HALF_UP);
    }

    static SqlParameterValue sql(BigDecimal v) {
        return new SqlParameterValue(Types.DECIMAL, 4, v.setScale(4, RoundingMode.HALF_UP));
    }

    private static Instant utc(LocalDateTime t) {
        return t == null ? null : t.toInstant(ZoneOffset.UTC);
    }
}

/**
 * The gateway's settlement (payout) report upload (TOR 1.21): one row per payment settled, with the fee or MDR withheld
 * and the payout it was paid in. No card data is accepted: a value that looks like a card number is refused (PCI DSS).
 */
@Component
class GatewaySettlementImport implements ImportType {

    private final GatewaySettlements settlements;
    private final OnlinePaymentRecords payments;
    private final BankAccountDirectory banks;
    private final JdbcClient jdbc;
    private final BusinessClock clock;

    GatewaySettlementImport(GatewaySettlements settlements, OnlinePaymentRecords payments, BankAccountDirectory banks, JdbcClient jdbc,
            BusinessClock clock) {
        this.settlements = settlements;
        this.payments = payments;
        this.banks = banks;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public String code() {
        return "GATEWAY_SETTLEMENT";
    }

    @Override
    public String name() {
        return "Payment gateway settlement report";
    }

    @Override
    public String requiredPermission() {
        return ReconService.MATCH;
    }

    @Override
    public List<Column> columns() {
        return List.of(
                new Column("gateway", true, ColumnType.CODE, 30, "The gateway's code in the FAS"),
                new Column("gateway_ref", true, ColumnType.TEXT, 100, "The gateway's reference of the payment (as on the payment link)"),
                new Column("settlement_date", true, ColumnType.DATE, 10, "Date the gateway settled (paid out) the payment"),
                new Column("gross_amount", true, ColumnType.DECIMAL, 20, "Amount the customer paid"),
                new Column("fee_amount", true, ColumnType.DECIMAL, 20, "Fee or merchant discount rate (MDR) withheld, 0 if none"),
                new Column("net_amount", true, ColumnType.DECIMAL, 20, "Amount paid out: gross less the fee"),
                new Column("payout_ref", true, ColumnType.TEXT, 100, "The payout (remittance) reference the bank credit carries"),
                new Column("bank_account_code", true, ColumnType.CODE, 30, "FAS code of the bank account the payout was credited to"));
    }

    @Override
    public Optional<String> controlTotalColumn() {
        return Optional.of("gross_amount");
    }

    @Override
    public List<String> validate(Map<String, String> row, ValidationContext ctx) {
        var errors = new ArrayList<String>();
        if (!payments.knownGateway(row.get("gateway"))) {
            errors.add("Unknown payment gateway " + row.get("gateway"));
        }
        var gross = new BigDecimal(row.get("gross_amount"));
        var fee = new BigDecimal(row.get("fee_amount"));
        var net = new BigDecimal(row.get("net_amount"));
        if (gross.signum() <= 0 || fee.signum() < 0) {
            errors.add("The gross amount is positive and the fee zero or more");
        } else if (gross.subtract(fee).compareTo(net) != 0) {
            errors.add("Net " + net.toPlainString() + " is not gross " + gross.toPlainString() + " less fee " + fee.toPlainString());
        } else if (fee.compareTo(gross) > 0) {
            errors.add("The fee is more than the amount paid");
        }
        if (LocalDate.parse(row.get("settlement_date")).isAfter(ctx.today())) {
            errors.add("The settlement date is in the future");
        }
        var bank = banks.findByCode(row.get("bank_account_code"));
        if (bank.isEmpty() || !bank.get().active()) {
            errors.add("Unknown or closed bank account " + row.get("bank_account_code"));
        } else if (bank.get().foreign()) {
            errors.add("Gateway payouts are in pesos; " + row.get("bank_account_code") + " is a " + bank.get().currency() + " account");
        }
        for (var c : List.of("gateway_ref", "payout_ref")) {
            if (looksLikeCardNumber(row.get(c))) {
                errors.add(c + " looks like a card number: card data must never be uploaded (PCI DSS); use the gateway's reference");
            }
        }
        return errors;
    }

    /** A run of 13 to 19 digits that passes the Luhn check (a primary account number). */
    static boolean looksLikeCardNumber(String v) {
        if (v == null) {
            return false;
        }
        var m = java.util.regex.Pattern.compile("(?<!\\d)(\\d[ -]?){13,19}(?!\\d)").matcher(v);
        while (m.find()) {
            var digits = m.group().replaceAll("[^0-9]", "");
            if (digits.length() >= 13 && digits.length() <= 19 && luhn(digits)) {
                return true;
            }
        }
        return false;
    }

    private static boolean luhn(String digits) {
        int sum = 0;
        boolean dbl = false;
        for (int i = digits.length() - 1; i >= 0; i--) {
            int d = digits.charAt(i) - '0';
            if (dbl) {
                d *= 2;
                if (d > 9) {
                    d -= 9;
                }
            }
            sum += d;
            dbl = !dbl;
        }
        return sum % 10 == 0;
    }

    /** Each payout is in one bank account on one date, and is loaded once. */
    @Override
    public List<String> validateFile(List<Map<String, String>> rows) {
        var errors = new ArrayList<String>();
        var seen = new LinkedHashMap<String, String>();
        for (var r : rows) {
            var key = r.get("gateway") + "|" + r.get("payout_ref");
            var where = r.get("bank_account_code") + " on " + r.get("settlement_date");
            var before = seen.putIfAbsent(key, where);
            if (before != null && !before.equals(where)) {
                errors.add("Payout " + r.get("payout_ref") + " is in more than one bank account or on more than one date");
            }
        }
        for (var key : seen.keySet()) {
            var i = key.indexOf('|');
            if (jdbc.sql("SELECT COUNT(*) FROM brec.gateway_payout WHERE gateway = :g AND payout_ref = :p").param("g", key.substring(0, i))
                    .param("p", key.substring(i + 1)).query(Long.class).single() > 0) {
                errors.add("Payout " + key.substring(i + 1) + " was loaded by an earlier upload");
            }
        }
        return errors;
    }

    @Override
    public String duplicateKey(Map<String, String> row) {
        return row.get("gateway").toUpperCase(Locale.ROOT) + "|" + row.get("gateway_ref");
    }

    @Override
    public boolean alreadyCommitted(String key) {
        var i = key.indexOf('|');
        return jdbc.sql("SELECT COUNT(*) FROM brec.gateway_settlement WHERE gateway = :g AND provider_ref = :r").param("g", key.substring(0, i))
                .param("r", key.substring(i + 1)).query(Long.class).single() > 0;
    }

    @Override
    public Optional<Reconciliation> reconcile(String jobId) {
        return Optional.of(jdbc.sql("SELECT COUNT(*), COALESCE(SUM(gross), 0) FROM brec.gateway_settlement WHERE import_job = :j").param("j", jobId)
                .query((rs, n) -> new Reconciliation(rs.getLong(1), rs.getBigDecimal(2))).single());
    }

    @Override
    public void commit(List<Map<String, String>> rows, CommitContext ctx) {
        settlements.commit(rows, ctx);
    }
}

@RestController
@RequestMapping("/api/v1/bank-reconciliation/gateway")
class GatewaySettlementController {

    private final GatewaySettlements settlements;

    GatewaySettlementController(GatewaySettlements settlements) {
        this.settlements = settlements;
    }

    record Note(String note) {
    }

    /** Payments in the gateway's settlement reports; {@code status} OPEN (unmatched, not resolved), MATCHED, RESOLVED or all. */
    @GetMapping("/settlements")
    public GatewaySettlements.Summary settlements(@RequestParam(required = false) String status) {
        return settlements.settlements(status);
    }

    @GetMapping("/payouts")
    public List<GatewaySettlements.PayoutView> payouts() {
        return settlements.payouts();
    }

    @PostMapping("/settlements/{id}/resolve")
    public GatewaySettlements.SettlementView resolve(@PathVariable UUID id, @RequestBody Note body) {
        return settlements.resolve(id, body == null ? null : body.note());
    }

    @PostMapping("/payouts/match-bank")
    public Map<String, Integer> matchBank() {
        return Map.of("matched", settlements.matchBankCredits());
    }
}
