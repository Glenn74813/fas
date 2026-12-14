package ph.gov.pcso.fas.bankreconciliation.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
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
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.cashmanagement.InvestmentHoldings;
import ph.gov.pcso.fas.imports.ImportType;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Investment account statements (TOR 18.2): the bank's or custodian's report of the placements it holds for an
 * account, uploaded like the bank statement and loaded only after a checker approves the file
 * (IMPORT_INVESTMENT_STATEMENT, uploader cannot approve). Each line is compared with the investment on file of the same
 * reference: principal against face value, rate and maturity; placements on file that the bank does not report are
 * listed too. The layout is FAS's own until PCSO and its banks agree theirs (CL-062); a bank's file is mapped to it.
 */
@Component
class InvestmentStatementImport implements ImportType {

    private final BankAccountDirectory banks;
    private final InvestmentHoldings holdings;
    private final BusinessClock clock;
    private final JdbcClient jdbc;

    InvestmentStatementImport(BankAccountDirectory banks, InvestmentHoldings holdings, BusinessClock clock, JdbcClient jdbc) {
        this.banks = banks;
        this.holdings = holdings;
        this.clock = clock;
        this.jdbc = jdbc;
    }

    @Override
    public String code() {
        return "INVESTMENT_STATEMENT";
    }

    @Override
    public String name() {
        return "Investment account statement";
    }

    @Override
    public String requiredPermission() {
        return ReconService.MATCH;
    }

    @Override
    public List<Column> columns() {
        return List.of(
                new Column("bank_account_code", true, ColumnType.CODE, 30, "FAS bank account code of the investment account"),
                new Column("statement_date", true, ColumnType.DATE, 10, "The date the bank reports the holdings as of"),
                new Column("bank_ref", true, ColumnType.TEXT, 100, "The bank's unique reference for the line"),
                new Column("holding_reference", true, ColumnType.TEXT, 100, "Certificate or confirmation number of the placement"),
                new Column("instrument", false, ColumnType.TEXT, 200, "The bank's description (time deposit, treasury bill ...)"),
                new Column("principal", true, ColumnType.DECIMAL, 20, "Principal held"),
                new Column("accrued_interest", false, ColumnType.DECIMAL, 20, "Interest accrued to the statement date"),
                new Column("interest_paid", false, ColumnType.DECIMAL, 20, "Interest credited during the statement period"),
                new Column("annual_rate", false, ColumnType.DECIMAL, 12, "Rate, % a year"),
                new Column("matures_on", false, ColumnType.DATE, 10, "Maturity date"));
    }

    @Override
    public Optional<String> controlTotalColumn() {
        return Optional.of("principal");
    }

    @Override
    public List<String> validate(Map<String, String> row, ValidationContext ctx) {
        var errors = new ArrayList<String>();
        if (banks.findByCode(row.get("bank_account_code")).isEmpty()) {
            errors.add("Unknown bank account " + row.get("bank_account_code"));
        }
        if (LocalDate.parse(row.get("statement_date")).isAfter(clock.today())) {
            errors.add("The statement date is in the future");
        }
        if (amount(row.get("principal")).signum() <= 0) {
            errors.add("The principal is a positive amount");
        }
        if (amount(row.get("accrued_interest")).signum() < 0 || amount(row.get("interest_paid")).signum() < 0) {
            errors.add("Interest amounts cannot be negative");
        }
        var rate = amount(row.get("annual_rate"));
        if (rate.signum() < 0 || rate.compareTo(BigDecimal.valueOf(100)) >= 0) {
            errors.add("The rate is a percentage from 0 to under 100");
        }
        return errors;
    }

    @Override
    public List<String> validateFile(List<Map<String, String>> rows) {
        // the same placement twice on one statement date is a broken file
        var seen = new HashSet<String>();
        var errors = new ArrayList<String>();
        for (var r : rows) {
            var key = r.get("bank_account_code") + "|" + r.get("statement_date") + "|" + norm(r.get("holding_reference"));
            if (!seen.add(key)) {
                errors.add(r.get("bank_account_code") + ": placement " + r.get("holding_reference") + " appears twice on " + r.get("statement_date"));
            }
        }
        return errors;
    }

    @Override
    public String duplicateKey(Map<String, String> row) {
        return row.get("bank_account_code") + "|" + row.get("bank_ref");
    }

    @Override
    public boolean alreadyCommitted(String key) {
        var i = key.indexOf('|');
        return banks.findByCode(key.substring(0, i)).map(b -> jdbc.sql("SELECT COUNT(*) FROM brec.investment_statement_line WHERE bank_account_id = :b AND bank_ref = :r")
                .param("b", b.id()).param("r", key.substring(i + 1)).query(Long.class).single() > 0).orElse(false);
    }

    @Override
    public Optional<Reconciliation> reconcile(String jobId) {
        return Optional.of(jdbc.sql("SELECT COUNT(*), COALESCE(SUM(principal), 0) FROM brec.investment_statement_line WHERE import_job = :j")
                .param("j", jobId).query((rs, n) -> new Reconciliation(rs.getLong(1), rs.getBigDecimal(2))).single());
    }

    @Override
    public void commit(List<Map<String, String>> rows, CommitContext ctx) {
        for (var row : rows) {
            var bank = banks.findByCode(row.get("bank_account_code")).orElseThrow();
            var date = LocalDate.parse(row.get("statement_date"));
            var principal = amount(row.get("principal"));
            var rate = blank(row.get("annual_rate")) == null ? null : new BigDecimal(row.get("annual_rate"));
            var matures = blank(row.get("matures_on")) == null ? null : LocalDate.parse(row.get("matures_on"));
            var match = holdings.heldOn(bank.id(), date).stream().filter(h -> norm(h.reference()).equals(norm(row.get("holding_reference")))).findFirst();
            String status;
            String note = null;
            if (match.isEmpty()) {
                status = "NOT_ON_FILE";
                note = "No investment of this reference is on file for the account on " + date;
            } else {
                var diffs = differences(match.get(), principal, rate, matures);
                status = diffs.isEmpty() ? "AGREES" : "DIFFERS";
                note = diffs.isEmpty() ? null : String.join("; ", diffs);
            }
            jdbc.sql("""
                    INSERT INTO brec.investment_statement_line (public_id, bank_account_id, statement_date, bank_ref, holding_reference, instrument,
                        principal, accrued_interest, interest_paid, annual_rate, matures_on, import_job, investment_id, compare_status, compare_note, created_at)
                    VALUES (:id, :b, :d, :ref, :h, :ins, :p, :ai, :ip, :rate, :mat, :job, :inv, :st, :note, :at)""")
                    .param("id", UUID.randomUUID()).param("b", bank.id()).param("d", date).param("ref", row.get("bank_ref"))
                    .param("h", row.get("holding_reference").trim()).param("ins", blank(row.get("instrument")), Types.NVARCHAR).param("p", dec(principal))
                    .param("ai", dec(amount(row.get("accrued_interest")))).param("ip", dec(amount(row.get("interest_paid"))))
                    .param("rate", rate == null ? new SqlParameterValue(Types.DECIMAL, null) : new SqlParameterValue(Types.DECIMAL, 6, rate))
                    .param("mat", matures, Types.DATE).param("job", ctx.jobId()).param("inv", match.map(h -> h.id().toString()).orElse(null), Types.VARCHAR)
                    .param("st", status).param("note", note, Types.NVARCHAR).param("at", Timestamp.from(clock.now())).update();
        }
    }

    /** What differs between the bank's line and the investment on file, in words. */
    static List<String> differences(InvestmentHoldings.Holding h, BigDecimal principal, BigDecimal rate, LocalDate matures) {
        var out = new ArrayList<String>();
        if (h.faceValue().compareTo(principal) != 0) {
            out.add("principal " + principal.setScale(2, RoundingMode.HALF_UP).toPlainString() + " per bank, face value "
                    + h.faceValue().setScale(2, RoundingMode.HALF_UP).toPlainString() + " on file");
        }
        if (rate != null && h.annualRate().compareTo(rate) != 0) {
            out.add("rate " + rate.stripTrailingZeros().toPlainString() + "% per bank, " + h.annualRate().stripTrailingZeros().toPlainString() + "% on file");
        }
        if (matures != null && !matures.equals(h.maturesOn())) {
            out.add("maturity " + matures + " per bank, " + h.maturesOn() + " on file");
        }
        return out;
    }

    @Override
    public List<Map<String, String>> sampleRows() {
        return List.of(Map.of("bank_account_code", "LBP-GF-INV", "statement_date", "2026-12-10", "bank_ref", "INV-20261210-0001",
                "holding_reference", "TD-2026-0001", "instrument", "Time deposit 90 days (sample)", "principal", "10000000.00",
                "accrued_interest", "41095.89", "interest_paid", "0.00", "annual_rate", "5.000000", "matures_on", "2027-02-01"));
    }

    static String norm(String s) {
        return s == null ? "" : s.trim().toUpperCase(Locale.ROOT);
    }

    private static SqlParameterValue dec(BigDecimal v) {
        return new SqlParameterValue(Types.DECIMAL, 4, v.setScale(4, RoundingMode.HALF_UP));
    }

    private static BigDecimal amount(String v) {
        return v == null || v.isBlank() ? BigDecimal.ZERO : new BigDecimal(v.trim());
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}

/** Reading the investment statements and their comparison with the investments on file (TOR 18.2). */
@Service
class InvestmentStatements {

    private final JdbcClient jdbc;
    private final BankAccountDirectory banks;
    private final InvestmentHoldings holdings;
    private final AccessGuard access;
    private final BusinessClock clock;

    InvestmentStatements(JdbcClient jdbc, BankAccountDirectory banks, InvestmentHoldings holdings, AccessGuard access, BusinessClock clock) {
        this.jdbc = jdbc;
        this.banks = banks;
        this.holdings = holdings;
        this.access = access;
        this.clock = clock;
    }

    record Line(UUID id, LocalDate statementDate, String bankRef, String holdingReference, String instrument, BigDecimal principal,
            BigDecimal accruedInterest, BigDecimal interestPaid, BigDecimal annualRate, LocalDate maturesOn, String status, String note) {
    }

    /** A placement on file the bank did not report on its latest statement. */
    record Unreported(UUID investmentId, String reference, String issuer, String kind, BigDecimal faceValue, LocalDate maturesOn) {
    }

    record Comparison(String bankAccountCode, LocalDate statementDate, List<Line> lines, List<Unreported> unreported, int agree, int differ,
            int notOnFile) {
    }

    /** The account's latest investment statement on or before {@code asOf}, compared with the investments on file. */
    @Transactional(readOnly = true)
    public Comparison compare(UUID bankAccountId, LocalDate asOf) {
        access.requireAny(ReconService.READ);
        var bank = banks.find(bankAccountId).orElseThrow(() -> new Errors.NotFound("Bank account"));
        access.requireRecord(ReconService.READ, bank.orgUnitId(), bank.fundCode(), "Bank account");
        var date = asOf == null ? clock.today() : asOf;
        var latest = jdbc.sql("SELECT MAX(statement_date) FROM brec.investment_statement_line WHERE bank_account_id = :b AND statement_date <= :d")
                .param("b", bank.id()).param("d", date).query(LocalDate.class).optional();
        if (latest.isEmpty()) {
            return new Comparison(bank.code(), null, List.of(), holdings.heldOn(bank.id(), date).stream().map(InvestmentStatements::unreported).toList(),
                    0, 0, 0);
        }
        var lines = jdbc.sql("""
                SELECT public_id, statement_date, bank_ref, holding_reference, instrument, principal, accrued_interest, interest_paid, annual_rate,
                       matures_on, compare_status, compare_note
                FROM brec.investment_statement_line WHERE bank_account_id = :b AND statement_date = :d ORDER BY holding_reference""")
                .param("b", bank.id()).param("d", latest.get())
                .query((rs, n) -> new Line(rs.getObject(1, UUID.class), rs.getObject(2, LocalDate.class), rs.getString(3), rs.getString(4), rs.getString(5),
                        money(rs.getBigDecimal(6)), money(rs.getBigDecimal(7)), money(rs.getBigDecimal(8)), rs.getBigDecimal(9),
                        rs.getObject(10, LocalDate.class), rs.getString(11), rs.getString(12))).list();
        var reported = new HashSet<String>();
        lines.forEach(l -> reported.add(InvestmentStatementImport.norm(l.holdingReference())));
        var unreported = holdings.heldOn(bank.id(), latest.get()).stream().filter(h -> !reported.contains(InvestmentStatementImport.norm(h.reference())))
                .map(InvestmentStatements::unreported).toList();
        return new Comparison(bank.code(), latest.get(), lines, unreported, (int) lines.stream().filter(l -> "AGREES".equals(l.status())).count(),
                (int) lines.stream().filter(l -> "DIFFERS".equals(l.status())).count(),
                (int) lines.stream().filter(l -> "NOT_ON_FILE".equals(l.status())).count());
    }

    private static Unreported unreported(InvestmentHoldings.Holding h) {
        return new Unreported(h.id(), h.reference(), h.issuer(), h.kind(), money(h.faceValue()), h.maturesOn());
    }

    private static BigDecimal money(BigDecimal v) {
        return v == null ? null : v.setScale(2, RoundingMode.HALF_UP);
    }
}
