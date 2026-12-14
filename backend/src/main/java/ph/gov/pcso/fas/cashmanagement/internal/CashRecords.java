package ph.gov.pcso.fas.cashmanagement.internal;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.LedgerApi;
import ph.gov.pcso.fas.cashmanagement.BankMovements;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The COA cash records of TOR 10.1.14, each for any period (a day, month, quarter, half-year, year or any dates):
 * <ul>
 * <li>the Cash Receipts Record (GAM App. 29) of each collecting officer: collections and deposits with the undeposited
 * collections running (TOR 10.1.14(11), the Cash Receipts and Deposits Record);</li>
 * <li>the Petty Cash Fund Record (App. 50): the imprest and its replenishments received, the petty cash vouchers paid,
 * the balance running, and the payments by account (TOR 10.1.14(12));</li>
 * <li>the Cash Disbursements Record (App. 40) of one book: a petty cash fund, or the cash on hand vouchers are paid
 * from, running from its balance per books and closing on it (TOR 10.1.14(13)).</li>
 * </ul>
 * It also tells check management what was deposited into, and transferred into and out of, a bank account.
 */
@Service
class CashRecords implements BankMovements {

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final ReportingDimensions dimensions;
    private final UserDirectory users;
    private final AccountDetermination rules;
    private final LedgerApi ledger;
    private final BusinessClock clock;

    CashRecords(JdbcClient jdbc, AccessGuard access, ReportingDimensions dimensions, UserDirectory users, AccountDetermination rules, LedgerApi ledger,
            BusinessClock clock) {
        this.jdbc = jdbc;
        this.access = access;
        this.dimensions = dimensions;
        this.users = users;
        this.rules = rules;
        this.ledger = ledger;
        this.clock = clock;
    }

    // --- Cash Receipts Record (App. 29) -------------------------------------------------------------------------

    /** {@code kind}: RECEIPT (a collection) or DEPOSIT; {@code undeposited} the officer's undeposited collections after the line. */
    record ReceiptsRow(LocalDate date, String kind, String reference, String payor, String nature, String accountCodes, String fundCode,
            BigDecimal collection, BigDecimal deposit, BigDecimal undeposited, String status, UUID id) {
    }

    /** One collecting officer's record: undeposited at the start, the lines, and the totals. */
    record ReceiptsOfficer(String accountableOfficer, BigDecimal opening, List<ReceiptsRow> rows, BigDecimal collected, BigDecimal deposited,
            BigDecimal closing) {
    }

    record ReceiptsRecord(LocalDate from, LocalDate to, String fundCode, List<ReceiptsOfficer> officers, BigDecimal opening, BigDecimal collected,
            BigDecimal deposited, BigDecimal closing, String coverage) {
    }

    private record Rcpt(long id, UUID publicId, String no, LocalDate date, String payor, BigDecimal amount, String status, long cashier, String fund,
            String natures, String natureCodes, String depositNo, LocalDate depositDate, UUID depositId) {
    }

    /**
     * The Cash Receipts Record (Cash Receipts and Deposits Record) of each collecting officer for the period: the
     * collections still undeposited at its start, each receipt (cancelled ones shown, not counted), each deposit of the
     * officer's collections, and the undeposited collections after each line. {@code cashierId} limits it to one officer.
     */
    @Transactional(readOnly = true)
    public ReceiptsRecord receiptsRecord(LocalDate from, LocalDate to, String fundCode, UUID cashierId, ReportingDimensions.By dimension) {
        var visible = access.requireAny(CollectionService.REPORT);
        var office = ph.gov.pcso.fas.shared.security.OfficeFilter.of(visible, "r.org_unit_id", "r.fund_code", "crr");
        range(from, to);
        var by = dimensions.filter(dimension, to);
        var fund = upper(fundCode);
        Long cashier = cashierId == null ? null : users.findByPublicId(cashierId).map(UserDirectory.UserRef::id)
                .orElseThrow(() -> new Errors.NotFound("Collecting officer"));
        var receipts = jdbc.sql("""
                SELECT r.id, r.public_id, r.receipt_no, r.receipt_date, r.payor_name, r.total_amount, r.status, r.cashier_id, r.fund_code,
                       (SELECT STRING_AGG(COALESCE(l.description, l.nature), '; ') WITHIN GROUP (ORDER BY l.line_no) FROM cash.order_of_payment_line l WHERE l.op_id = r.op_id),
                       (SELECT STRING_AGG(l.nature, ',') WITHIN GROUP (ORDER BY l.line_no) FROM cash.order_of_payment_line l WHERE l.op_id = r.op_id),
                       d.deposit_no, d.deposit_date, d.public_id
                FROM cash.receipt r LEFT JOIN cash.deposit d ON d.id = r.deposit_id
                WHERE r.receipt_date <= :to AND (r.receipt_date >= :from OR d.deposit_date IS NULL OR d.deposit_date >= :from)
                  AND (:fund IS NULL OR r.fund_code = :fund) AND (:allUnits = 1 OR r.org_unit_id IN (:units))
                  AND (:cashier IS NULL OR r.cashier_id = :cashier) AND\s""" + office.sql() + """
                ORDER BY r.receipt_date, r.receipt_no""")
                .params(office.params()).param("from", from).param("to", to).param("fund", new SqlParameterValue(Types.NVARCHAR, fund))
                .param("allUnits", by.sqlAll()).param("units", by.sqlUnits()).param("cashier", new SqlParameterValue(Types.BIGINT, cashier))
                .query((rs, n) -> new Rcpt(rs.getLong(1), UUID.fromString(rs.getString(2)), rs.getString(3), rs.getObject(4, LocalDate.class), rs.getString(5),
                        rs.getBigDecimal(6), rs.getString(7), rs.getLong(8), rs.getString(9), rs.getString(10), rs.getString(11), rs.getString(12),
                        rs.getObject(13, LocalDate.class), rs.getString(14) == null ? null : UUID.fromString(rs.getString(14)))).list();
        var byOfficer = new TreeMap<String, List<Rcpt>>();
        var names = new HashMap<Long, String>();
        for (var r : receipts) {
            var name = names.computeIfAbsent(r.cashier(), k -> users.find(k).map(UserDirectory.UserRef::displayName).orElse("user " + k));
            byOfficer.computeIfAbsent(name, k -> new ArrayList<>()).add(r);
        }
        var accounts = new HashMap<String, String>();
        var officers = new ArrayList<ReceiptsOfficer>();
        for (var e : byOfficer.entrySet()) {
            var opening = BigDecimal.ZERO;
            var events = new ArrayList<ReceiptsRow>();
            var deposits = new LinkedHashMap<UUID, Object[]>();
            for (var r : e.getValue()) {
                var counts = !"CANCELLED".equals(r.status());
                if (r.date().isBefore(from)) {
                    opening = opening.add(counts ? r.amount() : BigDecimal.ZERO);
                } else {
                    events.add(new ReceiptsRow(r.date(), "RECEIPT", r.no(), r.payor(), r.natures(), uacs(accounts, r.fund(), r.natureCodes(), r.date()), r.fund(),
                            counts ? r.amount() : BigDecimal.ZERO, null, null, r.status(), r.publicId()));
                }
                if (counts && r.depositId() != null && !r.depositDate().isBefore(from) && !r.depositDate().isAfter(to)) {
                    var d = deposits.computeIfAbsent(r.depositId(), k -> new Object[] {r.depositDate(), r.depositNo(), r.fund(), BigDecimal.ZERO});
                    d[3] = ((BigDecimal) d[3]).add(r.amount());
                }
            }
            deposits.forEach((id, d) -> events.add(new ReceiptsRow((LocalDate) d[0], "DEPOSIT", (String) d[1], null, "Deposit of collections", null,
                    (String) d[2], null, (BigDecimal) d[3], null, "DEPOSITED", id)));
            // receipts of a day before that day's deposits, each kind in number order
            events.sort(Comparator.comparing(ReceiptsRow::date).thenComparing(x -> "DEPOSIT".equals(x.kind())).thenComparing(ReceiptsRow::reference));
            var running = opening;
            var collected = BigDecimal.ZERO;
            var deposited = BigDecimal.ZERO;
            var rows = new ArrayList<ReceiptsRow>();
            for (var x : events) {
                if (x.collection() != null) {
                    running = running.add(x.collection());
                    collected = collected.add(x.collection());
                } else {
                    running = running.subtract(x.deposit());
                    deposited = deposited.add(x.deposit());
                }
                rows.add(new ReceiptsRow(x.date(), x.kind(), x.reference(), x.payor(), x.nature(), x.accountCodes(), x.fundCode(), x.collection(), x.deposit(),
                        running, x.status(), x.id()));
            }
            if (!rows.isEmpty() || opening.signum() != 0) {
                officers.add(new ReceiptsOfficer(e.getKey(), opening, rows, collected, deposited, running));
            }
        }
        return new ReceiptsRecord(from, to, fund, officers, sum(officers, ReceiptsOfficer::opening), sum(officers, ReceiptsOfficer::collected),
                sum(officers, ReceiptsOfficer::deposited), sum(officers, ReceiptsOfficer::closing), by.label());
    }

    /** The revenue accounts (UACS object codes) of a receipt's natures of collection, from the approved posting rules. */
    private String uacs(Map<String, String> cache, String fund, String natures, LocalDate date) {
        if (natures == null) {
            return "";
        }
        var out = new java.util.LinkedHashSet<String>();
        for (var n : natures.split(",")) {
            var code = cache.computeIfAbsent(fund + "|" + n + "|" + date.getYear(), k -> {
                try {
                    return rules.account(CollectionService.EVENT, CollectionService.REVENUE, fund, n, date);
                } catch (RuntimeException e) {
                    return "";
                }
            });
            if (!code.isEmpty()) {
                out.add(code);
            }
        }
        return String.join(", ", out);
    }

    // --- Petty Cash Fund Record (App. 50) -----------------------------------------------------------------------

    /** {@code kind}: ESTABLISHED (the imprest received), REPLENISHMENT or REFUND (an advance's unspent cash; received) or PCV (paid). */
    record PettyRow(LocalDate date, String kind, String reference, String payee, String nature, String accountCode, BigDecimal received,
            BigDecimal paid, BigDecimal balance, String status, UUID id) {
    }

    record PettyAccountTotal(String accountCode, long vouchers, BigDecimal amount) {
    }

    record PettyCashRecord(String fundCode, String fundName, String fundCluster, String custodian, BigDecimal imprest, LocalDate from, LocalDate to,
            BigDecimal opening, List<PettyRow> rows, BigDecimal received, BigDecimal paid, BigDecimal closing, List<PettyAccountTotal> byAccount) {
    }

    /**
     * The Petty Cash Fund Record of one fund for the period: the cash on hand at its start; the imprest when the fund was
     * set up and each replenishment when its check was released (received); each petty cash voucher (paid; cancelled
     * ones shown, not counted); the balance after each line; and what was paid per account.
     */
    @Transactional(readOnly = true)
    public PettyCashRecord pettyCashRecord(String pettyCashFundCode, LocalDate from, LocalDate to) {
        access.requireAny(CollectionService.REPORT);
        range(from, to);
        if (pettyCashFundCode == null || pettyCashFundCode.isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Choose the petty cash fund");
        }
        var f = jdbc.sql("""
                SELECT f.id, f.code, f.name, f.fund_code, f.custodian_id, f.imprest_amount, COALESCE(f.approved_at, f.created_at), f.status, f.org_unit_id
                FROM cash.petty_cash_fund f WHERE f.code = :c""").param("c", pettyCashFundCode.trim())
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getLong(5), rs.getBigDecimal(6),
                        rs.getObject(7, LocalDateTime.class), rs.getString(8), rs.getLong(9)}).optional()
                .orElseThrow(() -> new Errors.NotFound("Petty cash fund " + pettyCashFundCode));
        access.requireRecord(CollectionService.REPORT, (Long) f[8], (String) f[3], "Petty cash fund " + pettyCashFundCode);
        var events = new ArrayList<PettyRow>();
        var pcvs = jdbc.sql("""
                SELECT v.public_id, v.pcv_date, v.pcv_no, v.payee, v.purpose, v.account_code, v.amount, v.status, v.replenishment_dv, dv.dv_no, dv.paid_at,
                       dv.payment_ref, v.liquidated_on, v.refund_amount, v.additional_amount, COALESCE(v.expense_total, v.amount)
                FROM cash.petty_cash_voucher v LEFT JOIN ap.disbursement_voucher dv ON dv.public_id = v.replenishment_dv
                WHERE v.fund_id = :f AND v.pcv_date <= :to ORDER BY v.pcv_date, v.pcv_no""").param("f", f[0]).param("to", to)
                .query((rs, n) -> new Object[] {UUID.fromString(rs.getString(1)), rs.getObject(2, LocalDate.class), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getBigDecimal(7), rs.getString(8), rs.getString(9), rs.getString(10),
                        rs.getObject(11, LocalDateTime.class), rs.getString(12), rs.getObject(13, LocalDate.class), rs.getBigDecimal(14), rs.getBigDecimal(15),
                        rs.getBigDecimal(16)}).list();
        if (!"PENDING".equals(f[7]) && !"REJECTED".equals(f[7])) {
            // held from its approval, or from its first voucher if one was recorded for an earlier day (as PettyCashBalances)
            var established = manila((LocalDateTime) f[6]);
            if (!pcvs.isEmpty() && ((LocalDate) pcvs.get(0)[1]).isBefore(established)) {
                established = (LocalDate) pcvs.get(0)[1];
            }
            events.add(new PettyRow(established, "ESTABLISHED", f[1].toString(), null, "Petty cash fund established (imprest)", null,
                    (BigDecimal) f[5], null, null, "RECEIVED", null));
        }
        var replenishments = new LinkedHashMap<String, Object[]>();
        for (var v : pcvs) {
            var cancelled = "CANCELLED".equals(v[7]);
            events.add(new PettyRow((LocalDate) v[1], "PCV", (String) v[2], (String) v[3], (String) v[4], (String) v[5], null,
                    cancelled ? BigDecimal.ZERO : (BigDecimal) v[6], null, (String) v[7], (UUID) v[0]));
            // TOR 17.1: an advance's unspent cash returned, or its overspend paid, on liquidation
            if (!cancelled && v[12] != null && !((LocalDate) v[12]).isAfter(to)) {
                if (v[13] != null && ((BigDecimal) v[13]).signum() > 0) {
                    events.add(new PettyRow((LocalDate) v[12], "REFUND", (String) v[2], (String) v[3], "Unspent cash of the advance returned", null,
                            (BigDecimal) v[13], null, null, "RECEIVED", (UUID) v[0]));
                }
                if (v[14] != null && ((BigDecimal) v[14]).signum() > 0) {
                    events.add(new PettyRow((LocalDate) v[12], "PCV", (String) v[2], (String) v[3], "Spent above the advance, paid on liquidation",
                            (String) v[5], null, (BigDecimal) v[14], null, (String) v[7], (UUID) v[0]));
                }
            }
            if ("REPLENISHED".equals(v[7]) && v[10] != null) {
                var r = replenishments.computeIfAbsent((String) v[8], k -> new Object[] {manila((LocalDateTime) v[10]), v[9], v[11], BigDecimal.ZERO});
                r[3] = ((BigDecimal) r[3]).add((BigDecimal) v[15]);
            }
        }
        replenishments.forEach((dv, r) -> {
            if (!((LocalDate) r[0]).isAfter(to)) {
                events.add(new PettyRow((LocalDate) r[0], "REPLENISHMENT", (String) r[1], null, "Replenishment" + (r[2] == null ? "" : " (check " + r[2] + ")"),
                        null, (BigDecimal) r[3], null, null, "RECEIVED", UUID.fromString(dv)));
            }
        });
        events.sort(Comparator.comparing(PettyRow::date).thenComparing(x -> "PCV".equals(x.kind())).thenComparing(PettyRow::reference));
        var opening = BigDecimal.ZERO;
        var running = BigDecimal.ZERO;
        var received = BigDecimal.ZERO;
        var paid = BigDecimal.ZERO;
        var rows = new ArrayList<PettyRow>();
        var byAccount = new TreeMap<String, Object[]>();
        for (var x : events) {
            var delta = x.received() != null ? x.received() : x.paid().negate();
            running = running.add(delta);
            if (x.date().isBefore(from)) {
                opening = running;
                continue;
            }
            if (x.received() != null) {
                received = received.add(x.received());
            } else {
                paid = paid.add(x.paid());
                if (x.paid().signum() > 0) {
                    var a = byAccount.computeIfAbsent(x.accountCode(), k -> new Object[] {0L, BigDecimal.ZERO});
                    a[0] = (Long) a[0] + 1;
                    a[1] = ((BigDecimal) a[1]).add(x.paid());
                }
            }
            rows.add(new PettyRow(x.date(), x.kind(), x.reference(), x.payee(), x.nature(), x.accountCode(), x.received(), x.paid(), running, x.status(), x.id()));
        }
        var totals = new ArrayList<PettyAccountTotal>();
        byAccount.forEach((code, a) -> totals.add(new PettyAccountTotal(code, (Long) a[0], (BigDecimal) a[1])));
        var custodian = users.find((Long) f[4]).map(UserDirectory.UserRef::displayName).orElse("");
        return new PettyCashRecord((String) f[1], (String) f[2], (String) f[3], custodian, (BigDecimal) f[5], from, to, opening, rows, received, paid,
                running, totals);
    }

    // --- Cash Disbursements Record (App. 40) of the cash vouchers are paid from -------------------------------------

    /** {@code received}: other receipts (refunds as negative) per books; the balance is the book's balance after the line. */
    record BookRow(LocalDate date, String reference, String payee, String accountCode, String nature, BigDecimal received, BigDecimal paid,
            BigDecimal balance, UUID id) {
    }

    record CashBook(String book, String fundCode, LocalDate from, LocalDate to, BigDecimal opening, List<BookRow> rows, BigDecimal received,
            BigDecimal paid, BigDecimal closing) {
    }

    /**
     * The Cash Disbursements Record of the cash on hand ({@code cashAccount}, of {@code fundCode}) that the disbursing
     * officer pays vouchers from: its balance per books at the start, each voucher paid in cash, and one line with the
     * book's other receipts and payments in the period, so that the record closes on the balance per books.
     */
    @Transactional(readOnly = true)
    public CashBook cashBook(String cashAccount, String fundCode, LocalDate from, LocalDate to) {
        // head office only (Inc 164): cash payments and the ledger balance of a cash account have no office
        access.require(CollectionService.REPORT);
        range(from, to);
        if (cashAccount == null || cashAccount.isBlank() || fundCode == null || fundCode.isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Choose the cash account and its fund");
        }
        var account = cashAccount.trim();
        var fund = upper(fundCode);
        var opening = ledger.bookBalanceAsOf(account, fund, from.minusDays(1));
        var closing = ledger.bookBalanceAsOf(account, fund, to);
        var payments = jdbc.sql("""
                SELECT p.public_id, p.payment_date, p.dv_no, p.payee, p.particulars, p.amount
                FROM cash.cash_payment p WHERE p.cash_account = :a AND p.fund_code = :f AND p.payment_date BETWEEN :from AND :to
                ORDER BY p.payment_date, p.dv_no""").param("a", account).param("f", fund).param("from", from).param("to", to)
                .query((rs, n) -> new Object[] {UUID.fromString(rs.getString(1)), rs.getObject(2, LocalDate.class), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getBigDecimal(6)}).list();
        var rows = new ArrayList<BookRow>();
        var running = opening;
        var paid = BigDecimal.ZERO;
        for (var p : payments) {
            running = running.subtract((BigDecimal) p[5]);
            paid = paid.add((BigDecimal) p[5]);
            rows.add(new BookRow((LocalDate) p[1], (String) p[2], (String) p[3], account, (String) p[4], null, (BigDecimal) p[5], running, (UUID) p[0]));
        }
        var other = closing.subtract(running);
        if (other.signum() != 0) {
            rows.add(new BookRow(to, "Per books", null, account, "Other receipts / (payments) of the cash on hand per books in the period", other, null,
                    closing, null));
        }
        return new CashBook(account, fund, from, to, opening, rows, other, paid, closing);
    }

    /** A cash book: {@code kind} PETTY_CASH (code = the fund's code) or CASH_ON_HAND (code = the cash account of {@code fundCode}). */
    record Book(String kind, String code, String fundCode, String name) {
    }

    /** The books a Cash Disbursements Record can be run for: every petty cash fund, and every cash account vouchers were paid from. */
    @Transactional(readOnly = true)
    public List<Book> books() {
        var visible = access.requireAny(CollectionService.REPORT);
        var office = ph.gov.pcso.fas.shared.security.OfficeFilter.of(visible, "org_unit_id", "fund_code", "cbk");
        // the cash on hand books have no office: head office only (Inc 164)
        return jdbc.sql("""
                SELECT 'PETTY_CASH', code, fund_code, name FROM cash.petty_cash_fund WHERE status IN ('ACTIVE', 'CLOSED') AND\s""" + office.sql() + """
                UNION
                SELECT DISTINCT 'CASH_ON_HAND', cash_account, fund_code, N'Cash on hand ' + cash_account FROM cash.cash_payment WHERE :cbkAll = 1
                ORDER BY 1 DESC, 2, 3""").params(office.params()).param("cbkAll", visible.everything() ? 1 : 0).query((rs, n) -> new Book(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4))).list();
    }

    // --- bank movements for check management ----------------------------------------------------------------------

    @Override
    @Transactional(readOnly = true)
    public List<Movement> movements(long bankAccountId, LocalDate from, LocalDate to) {
        var out = new ArrayList<Movement>(jdbc.sql("""
                SELECT d.deposit_date, 'DEPOSIT', d.deposit_no, 'Deposit of collections', d.total_amount FROM cash.deposit d
                WHERE d.bank_account_id = :b AND d.deposit_date BETWEEN :from AND :to
                UNION ALL
                SELECT t.transfer_date, 'TRANSFER_IN', COALESCE(t.reference, 'Transfer'), N'Transfer from ' + a.code, t.amount
                FROM cash.fund_transfer t JOIN cash.bank_account a ON a.id = t.from_account_id
                WHERE t.to_account_id = :b AND t.status = 'POSTED' AND t.transfer_date BETWEEN :from AND :to
                UNION ALL
                SELECT t.transfer_date, 'TRANSFER_OUT', COALESCE(t.reference, 'Transfer'), N'Transfer to ' + a.code, t.amount
                FROM cash.fund_transfer t JOIN cash.bank_account a ON a.id = t.to_account_id
                WHERE t.from_account_id = :b AND t.status = 'POSTED' AND t.transfer_date BETWEEN :from AND :to""")
                .param("b", bankAccountId).param("from", from).param("to", to)
                .query((rs, n) -> new Movement(rs.getObject(1, LocalDate.class), rs.getString(2), rs.getString(3), rs.getString(4), rs.getBigDecimal(5))).list());
        out.sort(Comparator.comparing(Movement::date).thenComparing(Movement::reference));
        return out;
    }

    // --- helpers ----------------------------------------------------------------------------------------------------

    private static LocalDate manila(LocalDateTime utc) {
        return utc.toInstant(ZoneOffset.UTC).atZone(BusinessClock.BUSINESS_ZONE).toLocalDate();
    }

    static void range(LocalDate from, LocalDate to) {
        if (from == null || to == null || to.isBefore(from)) {
            throw new Errors.RuleViolation("INVALID_RANGE", "Give a from and to date, from not after to");
        }
    }

    static String upper(String s) {
        return s == null || s.isBlank() ? null : s.trim().toUpperCase(Locale.ROOT);
    }

    static <T> BigDecimal sum(List<T> rows, java.util.function.Function<T, BigDecimal> f) {
        return rows.stream().map(f).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    LocalDate today() {
        return clock.today();
    }
}
