package ph.gov.pcso.fas.cashmanagement.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.ReportDocuments;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The COA cash forms printed through PCSO's approved templates (GAM Vol. II): the Report of Collections and Deposits
 * (App. 26) for a period, the Petty Cash Voucher (App. 48) and the Report of Paid Petty Cash Vouchers (App. 49).
 */
@Component
class CashDocuments extends ReportDocuments {

    private final CollectionService collections;
    private final PettyCashService pettyCash;
    private final PettyCashFundRepository funds;
    private final PettyCashVoucherRepository vouchers;
    private final UserDirectory users;
    private final AccessGuard access;
    private final BusinessClock clock;

    CashDocuments(CollectionService collections, PettyCashService pettyCash, PettyCashFundRepository funds, PettyCashVoucherRepository vouchers,
            UserDirectory users, AccessGuard access, BusinessClock clock) {
        this.collections = collections;
        this.pettyCash = pettyCash;
        this.funds = funds;
        this.vouchers = vouchers;
        this.users = users;
        this.access = access;
        this.clock = clock;
    }

    @Override
    protected LocalDate today() {
        return clock.today();
    }

    @Override
    protected List<Report> reports() {
        return List.of(
                new Report("REPORT_OF_COLLECTIONS", "Report of Collections and Deposits (RCD)", "a period (from:to); fund= to limit to a fund",
                        List.of("period", "fundCluster", "receipts[orNo, date, payor, nature, cash, check, amount, status]",
                                "deposits[depositNo, date, bankAccount, amount]", "collected", "deposited", "undeposited", "copyLabel", "printedBy", "printedAt"),
                        this::collectionsAndDeposits),
                new Report("PETTY_CASH_VOUCHER", "Petty Cash Voucher (PCV)", "the voucher's ID",
                        List.of("pcvNo", "date", "fundName", "fundCluster", "payee", "purpose", "accountCode", "amount", "amountInWords", "custodian", "status",
                                "copyLabel", "printedBy", "printedAt"),
                        this::pcv),
                new Report("PAID_PETTY_CASH_VOUCHERS", "Report of Paid Petty Cash Vouchers (RPPCV)", "a period (from:to); fund= the petty cash fund code",
                        List.of("period", "fundName", "fundCluster", "custodian", "rows[date, pcvNo, payee, purpose, accountCode, amount]", "total", "imprest",
                                "balance", "copyLabel", "printedBy", "printedAt"),
                        this::paidPcvs));
    }

    private Map<String, Object> collectionsAndDeposits(Request r) {
        var p = r.period();
        var fund = r.param("fund");
        var reg = collections.register(p[0], p[1]);
        var receipts = reg.receipts().stream().filter(x -> fund == null || fund.equalsIgnoreCase(x.fundCode()))
                .map(x -> row("orNo", x.receiptNo(), "date", date(x.receiptDate()), "payor", x.payorName(),
                        "nature", x.natures().stream().map(n -> n.description() == null ? words(n.nature()) : n.description()).reduce((a, b) -> a + "; " + b).orElse(""),
                        "cash", amountOrBlank(x.cash()), "check", amountOrBlank(x.check()),
                        "amount", "CANCELLED".equals(x.status()) ? "Cancelled" : amount(x.totalAmount()), "status", words(x.status()))).toList();
        var deposits = reg.deposits().stream().filter(x -> fund == null || fund.equalsIgnoreCase(x.fundCode()))
                .map(x -> row("depositNo", x.depositNo(), "date", date(x.depositDate()), "bankAccount", x.bankAccountCode(), "amount", amount(x.totalAmount()))).toList();
        var totals = reg.totalsByFund().stream().filter(t -> fund == null || fund.equalsIgnoreCase(t.fundCode())).toList();
        var m = new HashMap<String, Object>();
        m.put("period", periodLabel(p));
        m.put("fundCluster", fund == null ? "All funds" : fund.toUpperCase());
        m.put("receipts", receipts);
        m.put("deposits", deposits);
        m.put("collected", amount(sum(totals.stream().map(CollectionService.RegisterTotals::collected).toList())));
        m.put("deposited", amount(sum(totals.stream().map(CollectionService.RegisterTotals::deposited).toList())));
        m.put("undeposited", amount(sum(totals.stream().map(CollectionService.RegisterTotals::undeposited).toList())));
        return m;
    }

    private Map<String, Object> pcv(Request r) {
        access.require(CollectionService.REPORT);
        var v = vouchers.findByPublicId(r.id("Petty cash voucher")).orElseThrow(() -> new Errors.NotFound("Petty cash voucher"));
        var f = funds.findById(v.getFundId()).orElseThrow();
        var m = new HashMap<String, Object>();
        m.put("pcvNo", v.getPcvNo());
        m.put("date", date(v.getPcvDate()));
        m.put("fundName", f.getName());
        m.put("fundCluster", f.getFundCode());
        m.put("payee", v.getPayee());
        m.put("purpose", v.getPurpose());
        m.put("accountCode", v.getAccountCode());
        m.put("amount", amount(v.getAmount()));
        m.put("amountInWords", ph.gov.pcso.fas.documents.DocumentFormat.pesosInWords(v.getAmount()));
        m.put("custodian", users.find(f.getCustodianId()).map(UserDirectory.UserRef::displayName).orElse(""));
        m.put("status", words(v.getStatus().name()));
        return m;
    }

    private Map<String, Object> paidPcvs(Request r) {
        access.require(CollectionService.REPORT);
        var p = r.period();
        var code = r.param("fund");
        if (code == null) {
            throw new Errors.RuleViolation("REQUIRED", "Give the petty cash fund code (fund=)");
        }
        var f = funds.findByCode(code).orElseThrow(() -> new Errors.NotFound("Petty cash fund " + code));
        var paid = vouchers.findByFundIdOrderByPcvDateAscIdAsc(f.getId()).stream()
                .filter(v -> v.getStatus() != PettyCashVoucher.Status.CANCELLED && !v.getPcvDate().isBefore(p[0]) && !v.getPcvDate().isAfter(p[1])).toList();
        var rows = paid.stream().map(v -> row("date", date(v.getPcvDate()), "pcvNo", v.getPcvNo(), "payee", v.getPayee(), "purpose", v.getPurpose(),
                "accountCode", v.getAccountCode(), "amount", amount(v.getAmount()))).toList();
        var total = sum(paid.stream().map(PettyCashVoucher::getAmount).toList());
        var balance = pettyCash.balance(f.getPublicId(), p[1]);
        var m = new HashMap<String, Object>();
        m.put("period", periodLabel(p));
        m.put("fundName", f.getName());
        m.put("fundCluster", f.getFundCode());
        m.put("custodian", users.find(f.getCustodianId()).map(UserDirectory.UserRef::displayName).orElse(""));
        m.put("rows", rows);
        m.put("total", amount(total));
        m.put("imprest", amount(f.getImprestAmount()));
        m.put("balance", amount(balance.balance()));
        return m;
    }

}
