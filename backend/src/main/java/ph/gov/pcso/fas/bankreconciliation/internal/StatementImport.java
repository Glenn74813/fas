package ph.gov.pcso.fas.bankreconciliation.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.imports.ImportType;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Bank statement upload (TOR 18.2, 18.3): loaded only after a checker approves the file; on commit each line is
 * matched automatically where it can be. The template is a proposed PCSO format; each bank's own export is mapped
 * to it until the banks' formats are agreed (CL-062).
 */
@Component
class StatementImport implements ImportType {

    private final BankAccountDirectory banks;
    private final StatementLineRepository lines;
    private final ReconService recon;
    private final BusinessClock clock;

    StatementImport(BankAccountDirectory banks, StatementLineRepository lines, ReconService recon, BusinessClock clock) {
        this.banks = banks;
        this.lines = lines;
        this.recon = recon;
        this.clock = clock;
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
                new Column("balance", false, ColumnType.DECIMAL, 20, "Running balance printed by the bank"));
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
        for (var row : rows) {
            var bank = banks.findByCode(row.get("bank_account_code")).orElseThrow();
            var l = lines.saveAndFlush(new StatementLine(bank.id(), LocalDate.parse(row.get("txn_date")), blank(row.get("description")),
                    blank(row.get("reference")), amount(row.get("debit")), amount(row.get("credit")),
                    row.get("balance").isEmpty() ? null : new BigDecimal(row.get("balance")), row.get("bank_ref"), ctx.jobId(),
                    clock.now()));
            recon.autoMatch(l);
        }
    }

    private static BigDecimal amount(String v) {
        return v == null || v.isEmpty() ? BigDecimal.ZERO : new BigDecimal(v);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
