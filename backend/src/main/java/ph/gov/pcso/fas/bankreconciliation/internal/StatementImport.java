package ph.gov.pcso.fas.bankreconciliation.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.imports.ImportType;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Bank statement upload (TOR 18.2, 18.3): loaded only after a checker approves the file; on commit each line is
 * matched automatically where it can be. The template is a proposed PCSO format; each bank's own export is mapped
 * to it until the banks' formats are agreed (CL-062).
 *
 * <p>Controls (TOR 1.19): each account's statement states its opening and closing balances; the opening balance plus
 * credits less debits must give the closing balance, every line's running balance must follow from the one before, and
 * the opening balance must be the closing balance of the account's previous statement (no lines missing between
 * statements, none repeated). Any break rejects the file, with the reason in the error report.
 */
@Component
class StatementImport implements ImportType {

    private final BankAccountDirectory banks;
    private final StatementLineRepository lines;
    private final ReconService recon;
    private final BusinessClock clock;
    private final JdbcClient jdbc;
    private final GatewaySettlements settlements;
    private final ph.gov.pcso.fas.checkmanagement.StatementDebitLinks debitLinks; // increment 131: hand-tagged payments linked

    StatementImport(BankAccountDirectory banks, StatementLineRepository lines, ReconService recon, BusinessClock clock, JdbcClient jdbc,
            GatewaySettlements settlements, ph.gov.pcso.fas.checkmanagement.StatementDebitLinks debitLinks) {
        this.debitLinks = debitLinks;
        this.banks = banks;
        this.lines = lines;
        this.recon = recon;
        this.clock = clock;
        this.jdbc = jdbc;
        this.settlements = settlements;
    }

    @Override
    public String code() {
        return "BANK_STATEMENT";
    }

    @Override
    public String name() {
        return "Bank statement";
    }

    @Override
    public String requiredPermission() {
        return ReconService.MATCH;
    }

    @Override
    public List<Column> columns() {
        return List.of(
                new Column("bank_account_code", true, ColumnType.CODE, 30, "FAS bank account code"),
                new Column("txn_date", true, ColumnType.DATE, 10, "Transaction date"),
                new Column("bank_ref", true, ColumnType.TEXT, 100, "The bank's unique reference for the line"),
                new Column("description", false, ColumnType.TEXT, 500, "Narration"),
                new Column("reference", false, ColumnType.TEXT, 60, "Check number for checks paid"),
                new Column("debit", false, ColumnType.DECIMAL, 20, "Withdrawal / check paid"),
                new Column("credit", false, ColumnType.DECIMAL, 20, "Deposit / credit"),
                new Column("balance", true, ColumnType.DECIMAL, 20, "Running balance printed by the bank after the line"),
                new Column("opening_balance", false, ColumnType.DECIMAL, 20,
                        "The statement's opening balance; required on at least one line of each account (the same on every line that has it)"),
                new Column("closing_balance", false, ColumnType.DECIMAL, 20,
                        "The statement's closing balance; required on at least one line of each account (the same on every line that has it)"));
    }

    /** The total of the credits is the statement's control total (with the opening and closing balances). */
    @Override
    public Optional<String> controlTotalColumn() {
        return Optional.of("credit");
    }

    /** The previous statement's closing balance and last date for an account, if it has one on file. */
    record Previous(Long statementId, BigDecimal closing, LocalDate lastDate) {
    }

    Optional<Previous> previous(long bankAccountId) {
        var stmt = jdbc.sql("""
                SELECT TOP 1 id, closing_balance, period_to FROM brec.bank_statement WHERE bank_account_id = :b ORDER BY period_to DESC, id DESC""")
                .param("b", bankAccountId).query((rs, n) -> new Previous(rs.getLong(1), rs.getBigDecimal(2), rs.getObject(3, LocalDate.class))).optional();
        if (stmt.isPresent()) {
            return stmt;
        }
        // statements loaded before the balances were required: their last printed running balance
        return jdbc.sql("""
                SELECT TOP 1 balance, txn_date FROM brec.statement_line WHERE bank_account_id = :b AND balance IS NOT NULL ORDER BY txn_date DESC, id DESC""")
                .param("b", bankAccountId).query((rs, n) -> new Previous(null, rs.getBigDecimal(1), rs.getObject(2, LocalDate.class))).optional();
    }

    /** The checks of the balances, per account in file order; each problem in words. */
    List<String> balanceProblems(List<Map<String, String>> rows) {
        var errors = new ArrayList<String>();
        var byAccount = new LinkedHashMap<String, List<Map<String, String>>>();
        rows.forEach(r -> byAccount.computeIfAbsent(r.get("bank_account_code"), k -> new ArrayList<>()).add(r));
        for (var e : byAccount.entrySet()) {
            var code = e.getKey();
            var opening = one(e.getValue(), "opening_balance", code, errors);
            var closing = one(e.getValue(), "closing_balance", code, errors);
            if (opening == null || closing == null) {
                continue;
            }
            var running = opening;
            var debits = BigDecimal.ZERO;
            var credits = BigDecimal.ZERO;
            for (var r : e.getValue()) {
                running = running.add(amount(r.get("credit"))).subtract(amount(r.get("debit")));
                debits = debits.add(amount(r.get("debit")));
                credits = credits.add(amount(r.get("credit")));
                var printed = amount(r.get("balance"));
                if (printed.compareTo(running) != 0) {
                    errors.add(code + " line " + r.get("bank_ref") + ": the bank's running balance " + printed.toPlainString()
                            + " does not follow from the previous balance (expected " + running.toPlainString() + ")");
                    running = printed; // report each break once
                }
            }
            var computed = opening.add(credits).subtract(debits);
            if (computed.compareTo(closing) != 0) {
                errors.add(code + ": opening balance " + opening.toPlainString() + " + credits " + credits.toPlainString() + " - debits "
                        + debits.toPlainString() + " = " + computed.toPlainString() + ", not the closing balance " + closing.toPlainString());
            }
            var bank = banks.findByCode(code);
            if (bank.isPresent()) {
                var prev = previous(bank.get().id());
                if (prev.isPresent()) {
                    if (prev.get().closing().compareTo(opening) != 0) {
                        errors.add(code + ": the opening balance " + opening.toPlainString() + " is not the closing balance of the previous statement ("
                                + prev.get().closing().toPlainString() + " on " + prev.get().lastDate() + "): lines are missing or repeated");
                    }
                    var first = e.getValue().stream().map(r -> LocalDate.parse(r.get("txn_date"))).min(LocalDate::compareTo).orElseThrow();
                    if (first.isBefore(prev.get().lastDate())) {
                        errors.add(code + ": the statement starts on " + first + ", before the end of the previous statement (" + prev.get().lastDate() + ")");
                    }
                }
            }
        }
        return errors;
    }

    private static BigDecimal one(List<Map<String, String>> rows, String column, String code, List<String> errors) {
        BigDecimal found = null;
        for (var r : rows) {
            var v = r.getOrDefault(column, "");
            if (v == null || v.isEmpty()) {
                continue;
            }
            var b = new BigDecimal(v);
            if (found != null && found.compareTo(b) != 0) {
                errors.add(code + ": the " + column.replace('_', ' ') + " differs between lines (" + found.toPlainString() + " and " + b.toPlainString() + ")");
                return null;
            }
            found = b;
        }
        if (found == null) {
            errors.add(code + ": the statement's " + column.replace('_', ' ') + " is required (on at least one line of the account)");
        }
        return found;
    }

    @Override
    public List<String> validateFile(List<Map<String, String>> rows) {
        return balanceProblems(rows);
    }

    /** The lines the upload loaded and their credits, read back after commit. */
    @Override
    public Optional<Reconciliation> reconcile(String jobId) {
        return Optional.of(jdbc.sql("SELECT COUNT(*), COALESCE(SUM(credit), 0) FROM brec.statement_line WHERE import_job = :j").param("j", jobId)
                .query((rs, n) -> new Reconciliation(rs.getLong(1), rs.getBigDecimal(2))).single());
    }

    @Override
    public List<String> validate(Map<String, String> row, ValidationContext ctx) {
        var errors = new ArrayList<String>();
        var bank = banks.findByCode(row.get("bank_account_code"));
        if (bank.isEmpty()) {
            errors.add("Unknown bank account " + row.get("bank_account_code"));
        }
        var d = amount(row.get("debit"));
        var c = amount(row.get("credit"));
        if ((d.signum() > 0) == (c.signum() > 0) || d.signum() < 0 || c.signum() < 0) {
            errors.add("Each line is either a debit or a credit, with a positive amount");
        }
        if (LocalDate.parse(row.get("txn_date")).isAfter(clock.today())) {
            errors.add("The transaction date is in the future");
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
        return banks.findByCode(key.substring(0, i))
                .map(b -> lines.existsByBankAccountIdAndBankRef(b.id(), key.substring(i + 1))).orElse(false);
    }

    @Override
    public void commit(List<Map<String, String>> rows, CommitContext ctx) {
        // another statement may have been loaded since this one was validated: the continuity is checked again
        var problems = balanceProblems(rows);
        if (!problems.isEmpty()) {
            throw new ph.gov.pcso.fas.shared.error.Errors.Conflict("STATEMENT_CONTINUITY", String.join("; ", problems));
        }
        var byAccount = new LinkedHashMap<String, List<Map<String, String>>>();
        rows.forEach(r -> byAccount.computeIfAbsent(r.get("bank_account_code"), k -> new ArrayList<>()).add(r));
        for (var e : byAccount.entrySet()) {
            var bank = banks.findByCode(e.getKey()).orElseThrow();
            var list = e.getValue();
            var opening = list.stream().map(r -> r.getOrDefault("opening_balance", "")).filter(v -> !v.isEmpty()).findFirst().map(BigDecimal::new).orElseThrow();
            var closing = list.stream().map(r -> r.getOrDefault("closing_balance", "")).filter(v -> !v.isEmpty()).findFirst().map(BigDecimal::new).orElseThrow();
            var debits = list.stream().map(r -> amount(r.get("debit"))).reduce(BigDecimal.ZERO, BigDecimal::add);
            var credits = list.stream().map(r -> amount(r.get("credit"))).reduce(BigDecimal.ZERO, BigDecimal::add);
            var dates = list.stream().map(r -> LocalDate.parse(r.get("txn_date"))).sorted().toList();
            var prev = previous(bank.id());
            jdbc.sql("""
                    INSERT INTO brec.bank_statement (public_id, bank_account_id, import_job, period_from, period_to, opening_balance, total_debits,
                        total_credits, closing_balance, line_count, previous_statement_id, created_at)
                    VALUES (:id, :b, :j, :f, :t, :o, :d, :c, :cl, :n, :p, :at)""").param("id", UUID.randomUUID()).param("b", bank.id())
                    .param("j", ctx.jobId()).param("f", dates.get(0)).param("t", dates.get(dates.size() - 1)).param("o", dec(opening))
                    .param("d", dec(debits)).param("c", dec(credits)).param("cl", dec(closing)).param("n", list.size())
                    .param("p", prev.map(Previous::statementId).orElse(null), java.sql.Types.BIGINT)
                    .param("at", java.sql.Timestamp.from(clock.now())).update();
        }
        for (var row : rows) {
            var bank = banks.findByCode(row.get("bank_account_code")).orElseThrow();
            var l = lines.saveAndFlush(new StatementLine(bank.id(), LocalDate.parse(row.get("txn_date")), blank(row.get("description")),
                    blank(row.get("reference")), amount(row.get("debit")), amount(row.get("credit")),
                    row.get("balance").isEmpty() ? null : new BigDecimal(row.get("balance")), row.get("bank_ref"), ctx.jobId(),
                    clock.now()));
            recon.autoMatch(l);
            if (l.isUnmatchedCredit()) {
                settlements.matchStatementLine(l); // a gateway payout credited to the account
            }
        }
        lines.flush();
        debitLinks.statementLoaded(ctx.jobId()); // TOR 15.5: debits of payments tagged paid by hand, linked without posting again
    }

    private static org.springframework.jdbc.core.SqlParameterValue dec(BigDecimal v) {
        return new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.DECIMAL, 4, v.setScale(4, java.math.RoundingMode.HALF_UP));
    }

    private static BigDecimal amount(String v) {
        return v == null || v.isEmpty() ? BigDecimal.ZERO : new BigDecimal(v);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
