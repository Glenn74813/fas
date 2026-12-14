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
    private final ph.gov.pcso.fas.billing.EInvoicing einvoicing;
    private CollectionRules collectionRules;

    /** TOR 10.2.3: which natures of collection print as an Acknowledgment Receipt (setting cash.collection-rules). */
    @org.springframework.beans.factory.annotation.Autowired
    void setCollectionRules(CollectionRules collectionRules) {
        this.collectionRules = collectionRules;
    }

    CashDocuments(ph.gov.pcso.fas.billing.EInvoicing einvoicing, CollectionService collections, PettyCashService pettyCash, PettyCashFundRepository funds, PettyCashVoucherRepository vouchers,
            UserDirectory users, AccessGuard access, BusinessClock clock) {
        this.collections = collections;
        this.einvoicing = einvoicing;
        this.pettyCash = pettyCash;
        this.funds = funds;
        this.vouchers = vouchers;
        this.users = users;
        this.access = access;
        this.clock = clock;
    }

    /** Readers of the cash screens see the history of these documents (TOR 1.8); pseudo-types without a workflow show the audit trail. */
    @Override
    public Map<String, String> timelinePermissions() {
        return Map.of("CASH_FUND_TRANSFER", CollectionService.REPORT, "CASH_INVESTMENT", CollectionService.REPORT, "CASH_RECEIPT_CANCEL", CollectionService.REPORT,
                "CASH_BANK_ACCOUNT", "cash:bank:read", "CASH_RECEIPT", CollectionService.REPORT, "CASH_PCV", CollectionService.REPORT, "CASH_DEPOSIT", CollectionService.REPORT);
    }

    @Override
    protected LocalDate today() {
        return clock.today();
    }

    @Override
    protected List<Report> reports() {
        return List.of(
                new Report("REPORT_OF_COLLECTIONS", "Report of Collections and Deposits (RCD)",
                        "a period (from:to); fund= to limit to a fund; dimensionUnitId= (and dimensionAsOf=REPORT_DATE or CURRENT) for the offices under a sector, region, branch …",
                        List.of("period", "coverage", "fundCluster", "receipts[orNo, date, payor, nature, cash, check, amount, status]",
                                "deposits[depositNo, date, bankAccount, amount]", "collected", "deposited", "undeposited", "copyLabel", "printedBy", "printedAt"),
                        this::collectionsAndDeposits),
                new Report("CASH_RECEIPT_BIR", "Invoice (cashier receipt, BIR format)", "the receipt's ID",
                        List.of("title", "docNo", "date", "sellerName", "sellerAddress", "sellerTin", "buyerName", "buyerAddress", "buyerTin", "status",
                                "isCancelled", "lines[description, amount]", "vatableSales", "vatAmount", "vatExemptSales", "zeroRatedSales", "total",
                                "amountInWords", "opNo", "cash", "check", "checks", "otherPayments", "ptiNumber", "viewUrl", "qrImage", "copyLabel", "printedBy",
                                "printedAt", "barcodeImage"),
                        this::receipt),
                new Report("PETTY_CASH_VOUCHER", "Petty Cash Voucher (PCV)", "the voucher's ID",
                        List.of("pcvNo", "date", "fundName", "fundCluster", "payee", "purpose", "accountCode", "amount", "amountInWords", "custodian", "status",
                                "kind", "hasReceipts", "receipts[receiptType, receiptNo, expenseDate, supplierName, supplierTin, particulars, accountCode, amount]",
                                "receiptsTotal", "isLiquidated", "liquidatedOn", "hasRefund", "refundAmount", "hasAdditional", "additionalAmount", "toLiquidate",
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
        var reg = collections.register(p[0], p[1], ph.gov.pcso.fas.organization.ReportingDimensions.By.of(r.param("dimensionUnitId"), r.param("dimensionAsOf")));
        var receipts = reg.receipts().stream().filter(x -> fund == null || fund.equalsIgnoreCase(x.fundCode()))
                .map(x -> row("orNo", x.receiptNo(), "date", date(x.receiptDate()), "payor", x.payorName(),
                        "nature", x.natures().stream().map(n -> n.description() == null ? words(n.nature()) : n.description()).reduce((a, b) -> a + "; " + b).orElse(""),
                        "cash", amountOrBlank(x.cash()), "check", amountOrBlank(x.check()),
                        "amount", "CANCELLED".equals(x.status()) ? "Cancelled" : amount(x.totalAmount()), "status", words(x.status()))).toList();
        var deposits = reg.deposits().stream().filter(x -> fund == null || fund.equalsIgnoreCase(x.fundCode()))
                .map(x -> row("depositNo", x.depositNo(), "date", date(x.depositDate()), "bankAccount", x.bankAccountCode(), "amount", amount(x.totalAmount()))).toList();
        var totals = reg.totalsByFund().stream().filter(t -> fund == null || fund.equalsIgnoreCase(t.fundCode())).toList();
        var m = new HashMap<String, Object>();
        // the heading names the reporting dimension covered (TOR 1.2)
        m.put("period", reg.coverage().isEmpty() ? periodLabel(p) : periodLabel(p) + " · " + reg.coverage());
        m.put("coverage", reg.coverage());
        m.put("fundCluster", fund == null ? "All funds" : fund.toUpperCase());
        m.put("receipts", receipts);
        m.put("deposits", deposits);
        m.put("collected", amount(sum(totals.stream().map(CollectionService.RegisterTotals::collected).toList())));
        m.put("deposited", amount(sum(totals.stream().map(CollectionService.RegisterTotals::deposited).toList())));
        m.put("undeposited", amount(sum(totals.stream().map(CollectionService.RegisterTotals::undeposited).toList())));
        return m;
    }

    /**
     * The cashier's receipt with what the BIR requires on an invoice (RR 7-2024; RMC 5-2021 Annex B item 1): seller and
     * buyer with their TINs, what was paid for, VATable, VAT-exempt and zero-rated sales and the VAT, and, as an
     * electronic invoice (RMC 98-2026), the Permit to Issue number and the QR code of the payor's online copy.
     */
    private Map<String, Object> receipt(Request r) {
        var x = collections.receipt(r.id("Receipt"));
        var m = new HashMap<String, Object>(einvoicing.printFields(x.id(), x.receiptDate()));
        // RA 11976, RR 7-2024: an invoice for sales of goods or services; an acknowledgment receipt for other collections
        m.put("title", collectionRules != null && collectionRules.on(x.receiptDate()).acknowledgment(x.natures().stream()
                .map(CollectionService.OpLineInput::nature).toList()) ? "ACKNOWLEDGMENT RECEIPT" : "INVOICE");
        m.put("docNo", x.receiptNo());
        // the receipt number as a Code 128 barcode; the scan field opens the receipt (Increment 150)
        m.put("barcodeImage", ph.gov.pcso.fas.shared.reference.Barcodes.code128(x.receiptNo()));
        m.put("date", date(x.receiptDate()));
        m.put("buyerName", text(x.payorName()));
        m.put("buyerAddress", text(x.payorAddress()));
        m.put("buyerTin", text(x.payorTin()));
        m.put("status", words(x.status()));
        m.put("isCancelled", "CANCELLED".equals(x.status()) || "DISHONORED".equals(x.status()));
        m.put("lines", padded(x.natures().stream().map(n -> row("description", n.description() == null ? words(n.nature()) : n.description(), "amount",
                amount(n.amount()))).toList(), 6));
        m.put("total", amount(x.totalAmount()));
        m.put("amountInWords", ph.gov.pcso.fas.documents.DocumentFormat.pesosInWords(x.totalAmount()));
        m.put("opNo", x.opNo());
        m.put("cash", amountOrBlank(x.cash()));
        m.put("check", amountOrBlank(x.check()));
        m.put("checks", x.payments().stream().filter(p -> "CHECK".equals(p.method())).map(p -> p.checkBank() + " " + p.checkNo() + " dated " + date(p.checkDate()))
                .reduce((a, b) -> a + "; " + b).orElse(""));
        // card (brand and last four digits only) and bank-transfer payments (CL-021 demo)
        m.put("otherPayments", x.payments().stream().filter(p -> "CARD".equals(p.method()) || "BANK_TRANSFER".equals(p.method()))
                .map(p -> "CARD".equals(p.method())
                        ? "Card " + words(p.cardBrand()) + " ending " + p.cardLast4() + ", approval " + p.approvalCode() + ": " + amount(p.amount())
                        : "Bank transfer " + p.transferRef() + " from " + p.transferBank() + " to " + p.creditedAccountCode() + ": " + amount(p.amount()))
                .reduce((a, b) -> a + "; " + b).orElse(""));
        return m;
    }

    private Map<String, Object> pcv(Request r) {
        access.requireAny(CollectionService.REPORT);
        var v = vouchers.findByPublicId(r.id("Petty cash voucher")).orElseThrow(() -> new Errors.NotFound("Petty cash voucher"));
        var f = funds.findById(v.getFundId()).orElseThrow();
        access.requireRecord(CollectionService.REPORT, f.getOrgUnitId(), f.getFundCode(), "Petty cash voucher");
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
        // TOR 17.1: the receipts matched to the voucher by its PCV number, and the liquidation of an advance
        var receipts = pettyCash.receipts(v);
        m.put("kind", v.getKind() == PettyCashVoucher.Kind.ADVANCE ? "Cash advance" : "Paid against receipts");
        m.put("hasReceipts", !receipts.isEmpty());
        m.put("receipts", receipts.stream().map(x -> row("receiptType", words(x.receiptType()), "receiptNo", text(x.receiptNo()), "expenseDate",
                date(x.expenseDate()), "supplierName", x.supplierName(), "supplierTin", text(x.supplierTin()), "particulars", x.particulars(),
                "accountCode", x.accountCode(), "amount", amount(x.amount()))).toList());
        m.put("receiptsTotal", amount(sum(receipts.stream().map(PettyCashService.ExpenseView::amount).toList())));
        m.put("isLiquidated", v.getKind() == PettyCashVoucher.Kind.ADVANCE && v.liquidated());
        m.put("liquidatedOn", v.getLiquidatedOn() == null ? "" : date(v.getLiquidatedOn()));
        m.put("hasRefund", v.getRefundAmount() != null && v.getRefundAmount().signum() > 0);
        m.put("refundAmount", v.getRefundAmount() == null ? "" : amount(v.getRefundAmount()));
        m.put("hasAdditional", v.getAdditionalAmount() != null && v.getAdditionalAmount().signum() > 0);
        m.put("additionalAmount", v.getAdditionalAmount() == null ? "" : amount(v.getAdditionalAmount()));
        m.put("toLiquidate", v.getKind() == PettyCashVoucher.Kind.ADVANCE && !v.liquidated() && v.getStatus() != PettyCashVoucher.Status.CANCELLED);
        return m;
    }

    private Map<String, Object> paidPcvs(Request r) {
        access.requireAny(CollectionService.REPORT);
        var p = r.period();
        var code = r.param("fund");
        if (code == null) {
            throw new Errors.RuleViolation("REQUIRED", "Give the petty cash fund code (fund=)");
        }
        var f = funds.findByCode(code).orElseThrow(() -> new Errors.NotFound("Petty cash fund " + code));
        access.requireRecord(CollectionService.REPORT, f.getOrgUnitId(), f.getFundCode(), "Petty cash fund " + code);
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
