package ph.gov.pcso.fas.bankreconciliation.internal;

import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.accounting.LedgerApi;
import ph.gov.pcso.fas.accounting.PeriodCloseCheck;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Closing checklist (TOR 5.2): every active bank account with a book balance or a bank statement up to the month end
 * has an approved bank reconciliation as of the month end or later.
 */
@Component
class BankReconCloseCheck implements PeriodCloseCheck {

    private static final String NAME = "Bank accounts are reconciled to the month end";

    private final BankAccountDirectory banks;
    private final LedgerApi ledger;
    private final JdbcClient jdbc;
    private final BusinessClock clock;

    BankReconCloseCheck(BankAccountDirectory banks, LedgerApi ledger, JdbcClient jdbc, BusinessClock clock) {
        this.banks = banks;
        this.ledger = ledger;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public List<Item> check(Period p) {
        if (p.adjustment()) {
            return List.of();
        }
        if (!p.endDate().isBefore(clock.today())) {
            return List.of(new Item("BANK_RECONCILED", NAME, Status.NOT_APPLICABLE, "The period has not ended"));
        }
        var missing = new ArrayList<String>();
        var checked = 0;
        for (var b : banks.all()) {
            if (!b.active()) {
                continue;
            }
            long statements = jdbc.sql("SELECT COUNT(*) FROM brec.statement_line WHERE bank_account_id = :b AND txn_date <= :e")
                    .param("b", b.id()).param("e", p.endDate()).query(Long.class).single();
            if (statements == 0 && ledger.bookBalanceAsOf(b.glAccountCode(), b.fundCode(), p.endDate()).signum() == 0) {
                continue;
            }
            checked++;
            long approved = jdbc.sql("SELECT COUNT(*) FROM brec.reconciliation WHERE bank_account_id = :b AND status = 'APPROVED' AND as_of >= :e")
                    .param("b", b.id()).param("e", p.endDate()).query(Long.class).single();
            if (approved == 0) {
                missing.add(b.code() + " (" + b.bankName() + ")");
            }
        }
        if (checked == 0) {
            return List.of(new Item("BANK_RECONCILED", NAME, Status.NOT_APPLICABLE, "No bank account with a balance or statement"));
        }
        return List.of(missing.isEmpty() ? new Item("BANK_RECONCILED", NAME, Status.PASS, null)
                : new Item("BANK_RECONCILED", NAME, Status.FAIL, "No approved reconciliation as of " + p.endDate() + ": "
                        + String.join(", ", missing.stream().limit(10).toList()) + (missing.size() > 10 ? " and " + (missing.size() - 10) + " more" : "")));
    }
}
