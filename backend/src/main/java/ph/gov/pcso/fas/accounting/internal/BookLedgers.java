package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.reporting.SubledgerParties;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;

/**
 * The books of accounts read in full from the posted journals (TOR 1.16; GAM Vol. II Appendices 2–6): the accounts of
 * the General Ledger book, the Cash Receipts, Cash Disbursements and Check Disbursements Journals in columns, and the
 * Subsidiary Ledger book per control account and party. Nothing is cut silently: past {@value #BOOK_LINE_LIMIT} lines
 * a book says so on its face.
 */
@Service
class BookLedgers {

    /** A printed book stops here and says it was cut short (a year of PCSO's journals is well below it). */
    static final int BOOK_LINE_LIMIT = 500_000;
    private static final int PAGE = 1_000;
    private static final Pattern DV_NO = Pattern.compile("\\bfor DV (\\S+)");

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final ReportingDimensions dimensions;
    private final UserDirectory users;
    private final List<SubledgerParties> parties;

    private final JournalScope scope;

    BookLedgers(JdbcClient jdbc, AccessGuard access, ReportingDimensions dimensions, UserDirectory users, List<SubledgerParties> parties, JournalScope scope) {
        this.scope = scope;
        this.jdbc = jdbc;
        this.access = access;
        this.dimensions = dimensions;
        this.users = users;
        this.parties = parties;
    }

    /** The offices a book covers, as the structure stood on its last day or stands now. */
    ReportingDimensions.Filter offices(ReportingDimensions.By by, LocalDate to) {
        return dimensions.filter(by, to);
    }

    // --- the accounts of the General Ledger book ---

    /**
     * Every account the General Ledger book prints for the period: those with entries in the period or a balance
     * brought forward (balance-sheet accounts from all earlier years, income and expense from the start of the fiscal
     * year), taken from the posted lines of the whole ledger rather than from the period's journals, so an account with
     * a balance and no movement is printed too.
     */
    @Transactional(readOnly = true)
    public List<String> ledgerAccounts(LocalDate from, LocalDate to, String fundCode, ReportingDimensions.Filter offices) {
        var visible = access.requireAny(LedgerReports.READ);
        range(from, to);
        var params = new HashMap<String, Object>();
        params.put("from", from);
        params.put("to", to);
        params.put("fyStart", fiscalYearStart(from));
        params.put("fund", new SqlParameterValue(Types.NVARCHAR, upper(fundCode)));
        params.put("allUnits", offices.sqlAll());
        params.put("units", offices.sqlUnits());
        return jdbc.sql(scope.apply("""
                SELECT a.code FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account a ON a.id = l.account_id
                WHERE j.status IN ('POSTED', 'REVERSED') AND j.posting_date <= :to
                  AND (:fund IS NULL OR l.fund_code = :fund) AND (:allUnits = 1 OR l.org_unit_id IN (:units)) /*scope:lines:l*/
                  AND (j.posting_date >= :from OR a.account_type IN ('ASSET', 'LIABILITY', 'EQUITY') OR j.posting_date >= :fyStart)
                GROUP BY a.code
                HAVING SUM(CASE WHEN j.posting_date >= :from THEN 1 ELSE 0 END) > 0
                    OR SUM(CASE WHEN j.posting_date < :from THEN l.debit - l.credit ELSE 0 END) <> 0
                ORDER BY a.code
                """, visible, params)).params(params).query(String.class).list();
    }

    // --- Cash Receipts, Cash Disbursements and Check Disbursements Journals ---

    /** A column of a special journal: the account it is kept for. */
    record Column(String accountCode, String accountTitle) {
    }

    /** An amount to an account without a column of its own (the sundry columns). */
    record Sundry(String accountCode, String accountTitle, BigDecimal amount) {
    }

    /**
     * One journal in a special journal: its amounts in the book's columns (by slot; zero where none) and the rest as
     * sundry debits and credits.
     */
    record Entry(UUID journalId, String jevNo, LocalDate date, String reference, String officer, String particulars, String checkNo,
            List<BigDecimal> debits, List<BigDecimal> credits, List<Sundry> sundryDebits, List<Sundry> sundryCredits, BigDecimal totalDebit,
            BigDecimal totalCredit) {
    }

    /** The recapitulation: each account's debits and credits in the journal. */
    record Recap(String accountCode, String accountTitle, BigDecimal debit, BigDecimal credit) {
    }

    /**
     * @param debitColumns  the columns of the debit side, by slot of the COA form (null where the form's slot is unused)
     * @param creditColumns the same for the credit side
     */
    record SpecialJournal(CashJournals.Book book, LocalDate from, LocalDate to, String fundCode, String coverage, List<Column> debitColumns,
            List<Column> creditColumns, List<Entry> entries, List<Recap> recap, BigDecimal totalDebit, BigDecimal totalCredit, boolean truncated) {
    }

    /** Which accounts may take a column slot of a book's form. */
    private record Slot(Predicate<String> accepts) {
    }

    private static final Slot ANY = new Slot(c -> true);
    private static final Slot ON_HAND = new Slot(CashJournals::cashOnHand);
    private static final Slot IN_BANK = new Slot(CashJournals::cashInBank);
    private static final Slot NOT_CASH = new Slot(c -> !CashJournals.cash(c));

    /** The column slots of each form (GAM Appendices 2, 3 and 4): debit slots, then credit slots. */
    private static List<List<Slot>> slots(CashJournals.Book book) {
        return switch (book) {
            // collections: Dr cash-collecting officers / Cr income (three columns); deposits: Dr cash in bank (three) / Cr cash-collecting officers
            case CASH_RECEIPTS -> List.of(List.of(ON_HAND, IN_BANK, IN_BANK, IN_BANK), List.of(NOT_CASH, NOT_CASH, NOT_CASH, ON_HAND));
            case CASH_DISBURSEMENTS -> List.of(List.of(ANY, ANY, ANY, ANY), List.of(ANY, ANY, ANY));
            case CHECK_DISBURSEMENTS -> List.of(List.of(ANY, ANY, ANY), List.of(ANY, ANY, ANY));
            case GENERAL -> throw new IllegalArgumentException("The General Journal has no columns");
        };
    }

    private record RawLine(String code, String title, String fund, BigDecimal debit, BigDecimal credit) {
    }

    private record RawJournal(long id, UUID publicId, String jevNo, LocalDate date, String type, String module, String sourceRef, String description,
            Long officer, List<RawLine> lines, List<String[]> links) {
    }

    /**
     * A special journal of the period (GAM Vol. II Appendices 2–4) with every journal {@link CashJournals} puts in it:
     * the columns are the accounts the form gives a column to, chosen as those most used in the period on that side;
     * every other account goes to the sundry columns, one per line. Optionally for one fund cluster and the offices of a
     * "Report by" (journals whose cash entry is at those offices).
     */
    @Transactional(readOnly = true)
    public SpecialJournal specialJournal(CashJournals.Book book, LocalDate from, LocalDate to, String fundCode, ReportingDimensions.Filter offices) {
        var visible = access.requireAny(LedgerReports.READ);
        range(from, to);
        var fund = upper(fundCode);
        var picked = new ArrayList<RawJournal>();
        var lineCount = 0;
        var truncated = false;
        outer:
        for (int offset = 0;; offset += PAGE) {
            var page = cashJournals(from, to, fund, offices, offset, visible);
            for (var j : page) {
                var all = j.lines().stream().map(l -> new CashJournals.Line(l.code(), l.debit(), l.credit())).toList();
                if (CashJournals.classify(j.type(), j.module(), j.links().stream().map(x -> x[0]).toList(), all) != book) {
                    continue;
                }
                if (lineCount + j.lines().size() > BOOK_LINE_LIMIT) {
                    truncated = true;
                    break outer;
                }
                lineCount += j.lines().size();
                picked.add(j);
            }
            if (page.size() < PAGE) {
                break;
            }
        }
        // columns: per side, the accounts used by the most journals (then the larger amount) that the form's slot takes
        var slots = slots(book);
        var debitCols = choose(picked, true, slots.get(0));
        var creditCols = choose(picked, false, slots.get(1));
        var names = new HashMap<Long, String>();
        var entries = new ArrayList<Entry>();
        var recap = new java.util.TreeMap<String, Recap>();
        var td = BigDecimal.ZERO;
        var tc = BigDecimal.ZERO;
        for (var j : picked) {
            var debits = zeros(debitCols.size());
            var credits = zeros(creditCols.size());
            var sd = new ArrayList<Sundry>();
            var sc = new ArrayList<Sundry>();
            var jd = BigDecimal.ZERO;
            var jc = BigDecimal.ZERO;
            for (var l : j.lines()) {
                if (fund != null && !fund.equals(l.fund())) {
                    continue;
                }
                if (l.debit().signum() != 0) {
                    place(l.code(), l.title(), l.debit(), debitCols, debits, sd);
                    jd = jd.add(l.debit());
                }
                if (l.credit().signum() != 0) {
                    place(l.code(), l.title(), l.credit(), creditCols, credits, sc);
                    jc = jc.add(l.credit());
                }
                var r = recap.getOrDefault(l.code(), new Recap(l.code(), l.title(), BigDecimal.ZERO, BigDecimal.ZERO));
                recap.put(l.code(), new Recap(l.code(), r.accountTitle(), r.debit().add(l.debit()), r.credit().add(l.credit())));
            }
            td = td.add(jd);
            tc = tc.add(jc);
            String checkNo = null;
            var refs = new ArrayList<String>();
            for (var link : j.links()) {
                if ("CHECK".equals(link[0]) && link[1] != null) {
                    checkNo = link[1].substring(link[1].lastIndexOf(':') + 1);
                }
                if (link[1] != null && !refs.contains(link[1])) {
                    refs.add(link[1]);
                }
            }
            var reference = refs.isEmpty() ? text(j.sourceRef()) : String.join(", ", refs);
            if (book == CashJournals.Book.CHECK_DISBURSEMENTS) {
                var dv = DV_NO.matcher(text(j.description()));
                reference = dv.find() ? dv.group(1) : checkNo != null ? "" : reference;
            }
            var officer = j.officer() == null ? "" : names.computeIfAbsent(j.officer(),
                    id -> users.find(id).map(UserDirectory.UserRef::displayName).orElse(""));
            entries.add(new Entry(j.publicId(), j.jevNo(), j.date(), reference, officer, j.description(), checkNo, debits, credits, sd, sc, jd, jc));
        }
        return new SpecialJournal(book, from, to, fund, offices.label(), nullsTo(debitCols), nullsTo(creditCols), entries, List.copyOf(recap.values()),
                td, tc, truncated);
    }

    /** The journals of the period the cash journals hold (for the General Journal of the other entries, GAM). */
    @Transactional(readOnly = true)
    public Set<UUID> cashJournalIds(LocalDate from, LocalDate to, String fundCode) {
        var visible = access.requireAny(LedgerReports.READ);
        range(from, to);
        var out = new HashSet<UUID>();
        for (int offset = 0;; offset += PAGE) {
            var page = cashJournals(from, to, upper(fundCode), ReportingDimensions.Filter.ALL, offset, visible);
            for (var j : page) {
                var all = j.lines().stream().map(l -> new CashJournals.Line(l.code(), l.debit(), l.credit())).toList();
                if (CashJournals.classify(j.type(), j.module(), j.links().stream().map(x -> x[0]).toList(), all) != CashJournals.Book.GENERAL) {
                    out.add(j.publicId());
                }
            }
            if (page.size() < PAGE) {
                return out;
            }
        }
    }

    private static List<Column> nullsTo(List<Column> cols) {
        return java.util.Collections.unmodifiableList(new ArrayList<>(cols));
    }

    private static List<BigDecimal> zeros(int n) {
        var out = new ArrayList<BigDecimal>();
        for (int i = 0; i < n; i++) {
            out.add(BigDecimal.ZERO);
        }
        return out;
    }

    /** Into the column kept for the account, else a sundry line (one per account and journal). */
    private static void place(String code, String title, BigDecimal amount, List<Column> cols, List<BigDecimal> into, List<Sundry> sundry) {
        for (int i = 0; i < cols.size(); i++) {
            if (cols.get(i) != null && cols.get(i).accountCode().equals(code)) {
                into.set(i, into.get(i).add(amount));
                return;
            }
        }
        for (int i = 0; i < sundry.size(); i++) {
            if (sundry.get(i).accountCode().equals(code)) {
                sundry.set(i, new Sundry(code, title, sundry.get(i).amount().add(amount)));
                return;
            }
        }
        sundry.add(new Sundry(code, title, amount));
    }

    /** The account of each slot: the one most journals use on that side that the slot takes and no earlier slot has. */
    private static List<Column> choose(List<RawJournal> journals, boolean debit, List<Slot> slots) {
        var uses = new HashMap<String, long[]>();
        var titles = new HashMap<String, String>();
        var totals = new HashMap<String, BigDecimal>();
        for (var j : journals) {
            var seen = new HashSet<String>();
            for (var l : j.lines()) {
                var amount = debit ? l.debit() : l.credit();
                if (amount.signum() == 0) {
                    continue;
                }
                titles.putIfAbsent(l.code(), l.title());
                totals.merge(l.code(), amount, BigDecimal::add);
                if (seen.add(l.code())) {
                    uses.computeIfAbsent(l.code(), k -> new long[1])[0]++;
                }
            }
        }
        var ranked = new ArrayList<>(uses.keySet());
        ranked.sort(Comparator.<String>comparingLong(c -> -uses.get(c)[0]).thenComparing(c -> totals.get(c), Comparator.reverseOrder())
                .thenComparing(Comparator.naturalOrder()));
        var out = new ArrayList<Column>();
        var taken = new HashSet<String>();
        for (var slot : slots) {
            var code = ranked.stream().filter(c -> !taken.contains(c) && slot.accepts().test(c)).findFirst().orElse(null);
            if (code != null) {
                taken.add(code);
            }
            out.add(code == null ? null : new Column(code, text(titles.get(code))));
        }
        return out;
    }

    /** A page of posted journals of the period with a cash line (of the fund and offices asked for), with all their lines. */
    private List<RawJournal> cashJournals(LocalDate from, LocalDate to, String fund, ReportingDimensions.Filter offices, int offset,
            ph.gov.pcso.fas.shared.security.DataScope visible) {
        var params = new HashMap<String, Object>();
        params.put("from", from);
        params.put("to", to);
        params.put("fund", new SqlParameterValue(Types.NVARCHAR, fund));
        params.put("allUnits", offices.sqlAll());
        params.put("units", offices.sqlUnits());
        params.put("offset", offset);
        params.put("limit", PAGE);
        var heads = jdbc.sql(scope.apply("""
                SELECT j.id, j.public_id, j.journal_no, j.posting_date, j.journal_type, j.source_module, j.source_ref, j.description,
                       COALESCE(j.source_prepared_by, j.prepared_by)
                FROM acct.journal j
                WHERE j.status IN ('POSTED', 'REVERSED') AND j.posting_date BETWEEN :from AND :to
                  AND EXISTS (SELECT 1 FROM acct.journal_line x JOIN acct.account xa ON xa.id = x.account_id
                              WHERE x.journal_id = j.id AND %s
                                AND (:fund IS NULL OR x.fund_code = :fund) AND (:allUnits = 1 OR x.org_unit_id IN (:units)) /*scope:lines:x*/)
                ORDER BY j.posting_date, j.journal_no, j.id
                OFFSET :offset ROWS FETCH NEXT :limit ROWS ONLY
                """.formatted(CashJournals.cashCondition("xa")), visible, params)).params(params).query((rs, n) -> new Object[] {rs.getLong(1),
                        UUID.fromString(rs.getString(2)), rs.getString(3), rs.getObject(4, LocalDate.class), rs.getString(5), rs.getString(6),
                        rs.getString(7), rs.getString(8), rs.getObject(9) == null ? null : rs.getLong(9)}).list();
        if (heads.isEmpty()) {
            return List.of();
        }
        var ids = heads.stream().map(h -> (Long) h[0]).toList();
        var lines = new HashMap<Long, List<RawLine>>();
        var links = new HashMap<Long, List<String[]>>();
        // SQL Server takes at most 2,100 parameters in one statement, so the journals are read 1,000 at a time
        for (int at = 0; at < ids.size(); at += 1000) {
        var chunk = ids.subList(at, Math.min(ids.size(), at + 1000));
        jdbc.sql("""
                SELECT l.journal_id, a.code, v.name, l.fund_code, l.debit, l.credit
                FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account a ON a.id = l.account_id
                OUTER APPLY (SELECT TOP 1 av.name FROM acct.account_version av WHERE av.account_id = a.id AND av.valid_from <= j.posting_date
                             ORDER BY av.valid_from DESC) v
                WHERE l.journal_id IN (:ids)
                ORDER BY l.journal_id, l.line_no
                """).param("ids", chunk).query((rs, n) -> {
                    lines.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(new RawLine(rs.getString(2), text(rs.getString(3)), rs.getString(4),
                            rs.getBigDecimal(5), rs.getBigDecimal(6)));
                    return Boolean.TRUE;
                }).list();
        jdbc.sql("SELECT journal_id, source_type, source_ref FROM acct.posting_link WHERE journal_id IN (:ids) ORDER BY id").param("ids", chunk)
                .query((rs, n) -> {
                    links.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(new String[] {rs.getString(2), rs.getString(3)});
                    return Boolean.TRUE;
                }).list();
        }
        var out = new ArrayList<RawJournal>();
        for (var h : heads) {
            var id = (Long) h[0];
            out.add(new RawJournal(id, (UUID) h[1], (String) h[2], (LocalDate) h[3], (String) h[4], (String) h[5], (String) h[6], (String) h[7],
                    (Long) h[8], lines.getOrDefault(id, List.of()), links.getOrDefault(id, List.of())));
        }
        return out;
    }

    // --- the Subsidiary Ledger book ---

    record LedgerLine(UUID journalId, LocalDate date, String reference, String particulars, BigDecimal debit, BigDecimal credit, BigDecimal balance) {
    }

    /** One subsidiary ledger: a party of a control account (ref null: postings to the account that name no party). */
    record Party(String accountCode, String accountTitle, String subledgerType, String ref, String name, String address, BigDecimal opening,
            List<LedgerLine> lines, BigDecimal totalDebit, BigDecimal totalCredit, BigDecimal closing) {
    }

    /**
     * @param controlClosing the general ledger balance of the control account(s) at the end of the period, which the
     *                       subsidiary ledgers add up to (GAM Vol. II Appendix 6, C)
     */
    record SubsidiaryBook(String subledgerType, String accountCode, String accountTitle, LocalDate from, LocalDate to, String fundCode, String coverage,
            List<Party> parties, BigDecimal opening, BigDecimal totalDebit, BigDecimal totalCredit, BigDecimal closing, BigDecimal controlClosing,
            boolean truncated) {
    }

    /**
     * The Subsidiary Ledger book (GAM Vol. II Appendix 6): for a control account, or for every account of a subledger type
     * (supplier, agent, employee, customer …), one ledger per party with its balance brought forward, each posting with
     * a running balance, and its closing balance; optionally one party. With a control account, postings that name no
     * party are a ledger of their own, so the ledgers always add up to the account.
     */
    @Transactional(readOnly = true)
    public SubsidiaryBook subsidiaryLedger(String subledgerType, String accountCode, String subledgerRef, LocalDate from, LocalDate to, String fundCode,
            ReportingDimensions.Filter offices) {
        var visible = access.requireAny(LedgerReports.READ);
        range(from, to);
        var type = blank(subledgerType) ? null : subledgerType.trim().toUpperCase(Locale.ROOT);
        var account = blank(accountCode) ? null : ChartService.normalizeCode(accountCode);
        if (type == null && account == null) {
            throw new Errors.RuleViolation("REQUIRED", "Choose the control account or the subledger (e.g. SUPPLIER, AGENT, EMPLOYEE)");
        }
        String accountTitle = null;
        if (account != null) {
            accountTitle = jdbc.sql("""
                    SELECT v.name FROM acct.account a OUTER APPLY (SELECT TOP 1 av.name FROM acct.account_version av WHERE av.account_id = a.id
                    AND av.valid_from <= :to ORDER BY av.valid_from DESC) v WHERE a.code = :code""").param("code", account).param("to", to)
                    .query(String.class).optional().orElseThrow(() -> new Errors.NotFound("Account " + accountCode));
        }
        var fund = upper(fundCode);
        var params = new HashMap<String, Object>();
        params.put("from", from);
        params.put("to", to);
        params.put("fyStart", fiscalYearStart(from));
        params.put("type", new SqlParameterValue(Types.NVARCHAR, type));
        params.put("acct", new SqlParameterValue(Types.NVARCHAR, account));
        params.put("ref", new SqlParameterValue(Types.NVARCHAR, blank(subledgerRef) ? null : subledgerRef.trim()));
        params.put("fund", new SqlParameterValue(Types.NVARCHAR, fund));
        params.put("allUnits", offices.sqlAll());
        params.put("units", offices.sqlUnits());
        var where = """
                j.status IN ('POSTED', 'REVERSED') AND (:acct IS NULL OR a.code = :acct) AND (:type IS NULL OR l.subledger_type = :type)
                  AND (:acct IS NOT NULL OR l.subledger_type IS NOT NULL) AND (:ref IS NULL OR l.subledger_ref = :ref)
                  AND (:fund IS NULL OR l.fund_code = :fund) AND (:allUnits = 1 OR l.org_unit_id IN (:units)) /*scope:lines:l*/
                  AND (a.account_type IN ('ASSET', 'LIABILITY', 'EQUITY') OR j.posting_date >= :fyStart)""";
        where = scope.apply(where, visible, params);
        // each ledger's balance brought forward and whether it moved in the period
        var heads = new LinkedHashMap<String, Object[]>();
        jdbc.sql("""
                SELECT a.code, v.name, l.subledger_type, l.subledger_ref,
                       SUM(CASE WHEN j.posting_date < :from THEN l.debit - l.credit ELSE 0 END),
                       SUM(CASE WHEN j.posting_date >= :from THEN 1 ELSE 0 END)
                FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account a ON a.id = l.account_id
                OUTER APPLY (SELECT TOP 1 av.name FROM acct.account_version av WHERE av.account_id = a.id AND av.valid_from <= :to
                             ORDER BY av.valid_from DESC) v
                WHERE j.posting_date <= :to AND %s
                GROUP BY a.code, v.name, l.subledger_type, l.subledger_ref
                ORDER BY a.code, l.subledger_ref
                """.formatted(where)).params(params).query((rs, n) -> {
                    var opening = rs.getBigDecimal(5);
                    if (opening.signum() != 0 || rs.getInt(6) > 0) {
                        heads.put(key(rs.getString(1), rs.getString(3), rs.getString(4)), new Object[] {rs.getString(1), text(rs.getString(2)),
                                rs.getString(3), rs.getString(4), opening});
                    }
                    return Boolean.TRUE;
                }).list();
        var linesOf = new HashMap<String, List<Object[]>>();
        var count = new int[1];
        jdbc.sql("""
                SELECT TOP (%d) a.code, l.subledger_type, l.subledger_ref, j.public_id, j.journal_no, j.posting_date,
                       COALESCE(l.description, j.description), l.debit, l.credit
                FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account a ON a.id = l.account_id
                WHERE j.posting_date BETWEEN :from AND :to AND %s
                ORDER BY a.code, l.subledger_type, l.subledger_ref, j.posting_date, j.journal_no, l.line_no
                """.formatted(BOOK_LINE_LIMIT + 1, where)).params(params).query((rs, n) -> {
                    count[0]++;
                    linesOf.computeIfAbsent(key(rs.getString(1), rs.getString(2), rs.getString(3)), k -> new ArrayList<>()).add(new Object[] {
                            UUID.fromString(rs.getString(4)), rs.getString(5), rs.getObject(6, LocalDate.class), rs.getString(7), rs.getBigDecimal(8),
                            rs.getBigDecimal(9)});
                    return Boolean.TRUE;
                }).list();
        var truncated = count[0] > BOOK_LINE_LIMIT;
        var names = names(heads.values());
        var out = new ArrayList<Party>();
        var opening = BigDecimal.ZERO;
        var td = BigDecimal.ZERO;
        var tc = BigDecimal.ZERO;
        var shown = 0;
        for (var e : heads.entrySet()) {
            var h = e.getValue();
            var running = (BigDecimal) h[4];
            var d = BigDecimal.ZERO;
            var c = BigDecimal.ZERO;
            var lines = new ArrayList<LedgerLine>();
            for (var r : linesOf.getOrDefault(e.getKey(), List.of())) {
                if (++shown > BOOK_LINE_LIMIT) {
                    break;
                }
                running = running.add((BigDecimal) r[4]).subtract((BigDecimal) r[5]);
                d = d.add((BigDecimal) r[4]);
                c = c.add((BigDecimal) r[5]);
                lines.add(new LedgerLine((UUID) r[0], (LocalDate) r[2], (String) r[1], text(r[3]), (BigDecimal) r[4], (BigDecimal) r[5], running));
            }
            var party = h[3] == null ? null : names.getOrDefault(h[2] + "|" + h[3], null);
            out.add(new Party((String) h[0], (String) h[1], (String) h[2], (String) h[3], party == null ? null : party.name(),
                    party == null ? null : party.address(), (BigDecimal) h[4], lines, d, c, running));
            opening = opening.add((BigDecimal) h[4]);
            td = td.add(d);
            tc = tc.add(c);
        }
        var closing = opening.add(td).subtract(tc);
        // the control account as the general ledger has it, whatever party its lines name
        BigDecimal control = null;
        if (account != null && blank(subledgerRef)) {
            control = jdbc.sql(scope.apply("""
                    SELECT COALESCE(SUM(l.debit - l.credit), 0)
                    FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account a ON a.id = l.account_id
                    WHERE j.status IN ('POSTED', 'REVERSED') AND a.code = :acct AND j.posting_date <= :to
                      AND (:fund IS NULL OR l.fund_code = :fund) AND (:allUnits = 1 OR l.org_unit_id IN (:units)) /*scope:lines:l*/
                      AND (a.account_type IN ('ASSET', 'LIABILITY', 'EQUITY') OR j.posting_date >= :fyStart)
                    """, visible, params)).params(params).query(BigDecimal.class).single();
        }
        return new SubsidiaryBook(type, account, accountTitle, from, to, fund, offices.label(), out, opening, td, tc, closing, control, truncated);
    }

    private static String key(String code, String type, String ref) {
        return code + "|" + Objects.toString(type, "") + "|" + Objects.toString(ref, "\u0000");
    }

    /** The parties' names from the modules that keep them, by "TYPE|ref". */
    private Map<String, SubledgerParties.Party> names(java.util.Collection<Object[]> heads) {
        var byType = new HashMap<String, Set<String>>();
        for (var h : heads) {
            if (h[2] != null && h[3] != null) {
                byType.computeIfAbsent((String) h[2], k -> new HashSet<>()).add((String) h[3]);
            }
        }
        var out = new HashMap<String, SubledgerParties.Party>();
        byType.forEach((type, refs) -> parties.stream().filter(p -> p.subledgerTypes().contains(type))
                .forEach(p -> p.parties(type, refs).forEach((ref, party) -> out.put(type + "|" + ref, party))));
        return out;
    }

    // --- helpers ---

    /** The start of the fiscal year holding the date (income and expense restart there); the date itself if none. */
    private LocalDate fiscalYearStart(LocalDate d) {
        return jdbc.sql("SELECT start_date FROM acct.fiscal_year WHERE start_date <= :d AND end_date >= :d").param("d", d).query(LocalDate.class)
                .optional().orElse(d);
    }

    private static void range(LocalDate from, LocalDate to) {
        if (from == null || to == null || to.isBefore(from)) {
            throw new Errors.RuleViolation("INVALID_RANGE", "Give a from and to date, from not after to");
        }
    }

    private static String text(Object v) {
        return v == null ? "" : v.toString();
    }

    private static String upper(String s) {
        return blank(s) ? null : s.trim().toUpperCase(Locale.ROOT);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
