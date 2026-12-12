package ph.gov.pcso.fas.bankreconciliation.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.TreeMap;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.cashmanagement.DepositClearing;
import ph.gov.pcso.fas.checkmanagement.CheckClearing;
import ph.gov.pcso.fas.shared.reporting.SubsidiaryLedger;

/**
 * Cash in bank against the outstanding checks (TOR 1.5; GAM bank reconciliation): per bank account, the bank's balance on
 * its last statement line on or before the date, less the checks issued and not yet cleared then, plus the deposits in
 * transit, against the book balance of its cash-in-bank account. A difference is a bank item not yet booked (charges,
 * interest, errors): prepare its adjusting journal in Bank reconciliation. Bank accounts without a statement are left out.
 */
@Component
class CashInBankSubledger implements SubsidiaryLedger {

    private final StatementLineRepository lines;
    private final BankAccountDirectory banks;
    private final CheckClearing checks;
    private final DepositClearing deposits;

    CashInBankSubledger(StatementLineRepository lines, BankAccountDirectory banks, CheckClearing checks, DepositClearing deposits) {
        this.lines = lines;
        this.banks = banks;
        this.checks = checks;
        this.deposits = deposits;
    }

    @Override
    public String code() {
        return "CASH_IN_BANK";
    }

    @Override
    public String name() {
        return "Cash in bank: bank balance less outstanding checks plus deposits in transit";
    }

    @Override
    public String permission() {
        return ReconService.READ;
    }

    @Override
    public String basis() {
        return "Bank balance on the last statement line on or before the date, adjusted for the checks and deposits not cleared by then";
    }

    @Override
    public List<Balance> balances(LocalDate asOf) {
        var out = new TreeMap<String, BigDecimal>();
        for (var bank : banks.all()) {
            var last = lines.withBalance(bank.id(), asOf, PageRequest.of(0, 1)).stream().findFirst();
            if (last.isEmpty()) {
                continue;
            }
            var outstanding = checks.outstanding(bank.id(), asOf).stream().map(CheckClearing.Outstanding::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
            var transit = deposits.inTransit(bank.id(), asOf).stream().map(DepositClearing.InTransit::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
            out.merge(bank.fundCode() + "|" + bank.glAccountCode(), last.get().getBalance().subtract(outstanding).add(transit), BigDecimal::add);
        }
        return out.entrySet().stream().map(e -> new Balance(e.getKey().split("\\|")[0], e.getKey().split("\\|")[1], e.getValue())).toList();
    }
}
