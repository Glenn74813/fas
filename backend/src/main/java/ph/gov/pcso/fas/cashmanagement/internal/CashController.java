package ph.gov.pcso.fas.cashmanagement.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.organization.ReportingDimensions;

@RestController
@RequestMapping("/api/v1/cash")
class CashController {

    private final BankAccountService banks;
    private final CollectionService collections;
    private final FundTransferService transfers;
    private final PettyCashService pettyCash;
    private final CashReports cashReports;
    private final CashPaymentService cashPayments;

    CashController(BankAccountService banks, CollectionService collections, FundTransferService transfers, PettyCashService pettyCash,
            CashReports cashReports, CashPaymentService cashPayments) {
        this.cashReports = cashReports;
        this.cashPayments = cashPayments;
        this.banks = banks;
        this.collections = collections;
        this.transfers = transfers;
        this.pettyCash = pettyCash;
    }

    // --- petty cash ---

    @GetMapping("/petty-cash/unreplenished")
    public PettyCashService.UnreplenishedListing unreplenished(
            @RequestParam(required = false) @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate asOf) {
        return pettyCash.unreplenished(asOf);
    }

    record CashPay(UUID dvId, LocalDate paymentDate, String receivedBy) {
    }

    /** Pays an approved voucher in cash (the disbursing officer's other cash payments, TOR 10.1.14(13)). */
    @PostMapping("/payments")
    public CashPaymentService.PaymentView payInCash(@RequestBody CashPay b) {
        return cashPayments.pay(b.dvId(), b.paymentDate(), b.receivedBy());
    }

    @GetMapping("/reports/cash-disbursement-record")
    public CashReports.CashDisbursementRecord cashDisbursementRecord(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String fund, @RequestParam(required = false) UUID dimensionUnitId,
            @RequestParam(required = false) String dimensionAsOf) {
        return cashReports.disbursementRecord(from, to, fund, new ReportingDimensions.By(dimensionUnitId, dimensionAsOf));
    }

    @GetMapping("/reports/cash-disbursed")
    public CashReports.CashDisbursed cashDisbursed(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String fund, @RequestParam(required = false) UUID dimensionUnitId,
            @RequestParam(required = false) String dimensionAsOf) {
        return cashReports.cashDisbursed(from, to, fund, new ReportingDimensions.By(dimensionUnitId, dimensionAsOf));
    }

    @GetMapping("/petty-cash/custodians")
    public List<PettyCashService.Custodian> custodians() {
        return pettyCash.custodians();
    }

    @GetMapping("/petty-cash/funds")
    public List<PettyCashService.FundView> pettyCashFunds() {
        return pettyCash.funds();
    }

    @PostMapping("/petty-cash/funds")
    @ResponseStatus(HttpStatus.CREATED)
    public PettyCashService.FundView createPettyCashFund(@RequestBody PettyCashService.FundInput body) {
        return pettyCash.createFund(body);
    }

    @GetMapping("/petty-cash/funds/{id}/balance")
    public PettyCashService.Balance pettyCashBalance(@PathVariable UUID id,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return pettyCash.balance(id, asOf);
    }

    @GetMapping("/petty-cash/funds/{id}/vouchers")
    public List<PettyCashService.VoucherView> pettyCashVouchers(@PathVariable UUID id) {
        return pettyCash.vouchers(id);
    }

    /**
     * {@code kind} EXPENSE (default; paid against receipts: {@code expenses}, or one receipt of the voucher's own payee,
     * account and amount with {@code receiptType}/{@code receiptNo}) or ADVANCE (liquidated later; TOR 17.1).
     */
    record NewPcv(LocalDate pcvDate, @NotBlank @Size(max = 300) String payee, @NotBlank @Size(max = 1000) String purpose,
            @Size(max = 50) String accountCode, @NotNull java.math.BigDecimal amount, @Size(max = 10) String kind, @Size(max = 20) String receiptType,
            @Size(max = 60) String receiptNo, @Size(max = 20) String supplierTin, @Size(max = 50) List<PettyCashService.ExpenseInput> expenses) {
    }

    @PostMapping("/petty-cash/funds/{id}/vouchers")
    @ResponseStatus(HttpStatus.CREATED)
    public PettyCashService.VoucherView issuePcv(@PathVariable UUID id, @Valid @RequestBody NewPcv b) {
        return pettyCash.issue(id, new PettyCashService.IssueInput(b.pcvDate(), b.kind(), b.payee(), b.purpose(), b.accountCode(), b.amount(),
                b.receiptType(), b.receiptNo(), b.supplierTin(), b.expenses()));
    }

    @PostMapping("/petty-cash/vouchers/{id}/cancel")
    public PettyCashService.VoucherView cancelPcv(@PathVariable UUID id, @Valid @RequestBody Reason b) {
        return pettyCash.cancel(id, b.reason());
    }

    /** {@code cashCounted}: the custodian's count of the cash on hand; {@code countNote} explains a difference (TOR 17.2). */
    record Replenish(@Size(max = 1000) String budgetAcknowledgement, java.math.BigDecimal cashCounted, @Size(max = 1000) String countNote) {
    }

    @PostMapping("/petty-cash/funds/{id}/replenish")
    public java.util.Map<String, UUID> replenish(@PathVariable UUID id, @Valid @RequestBody(required = false) Replenish b) {
        return java.util.Map.of("dvId", pettyCash.replenish(id, b == null ? null : b.budgetAcknowledgement(),
                b == null ? null : b.cashCounted(), b == null ? null : b.countNote()));
    }

    record Reason(@NotBlank @Size(max = 1000) String reason) {
    }

    // --- bank accounts ---

    @GetMapping("/bank-accounts")
    public List<BankAccountService.View> bankAccounts() {
        return banks.list();
    }

    @GetMapping("/bank-account-requests")
    public List<BankAccountService.RequestView> bankAccountRequests() {
        return banks.pending();
    }

    record OpenAccount(@NotNull BankAccountService.Spec account, @NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/bank-accounts")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public BankAccountService.RequestView openAccount(@Valid @RequestBody OpenAccount b) {
        return banks.requestOpen(b.account(), b.reason());
    }

    @PostMapping("/bank-accounts/{code}/close")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public BankAccountService.RequestView closeAccount(@PathVariable String code, @Valid @RequestBody Reason b) {
        return banks.requestClose(code, b.reason());
    }

    // --- orders of payment ---

    @GetMapping("/natures")
    public List<String> natures() {
        return collections.natures();
    }

    @GetMapping("/orders")
    public List<CollectionService.OpView> orders(@RequestParam(required = false) String status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return collections.orders(status, from, to);
    }

    @GetMapping("/orders/{opNo}")
    public CollectionService.OpView order(@PathVariable String opNo) {
        return collections.order(opNo);
    }

    @PostMapping("/orders")
    @ResponseStatus(HttpStatus.CREATED)
    public CollectionService.OpView issueOrder(@RequestBody CollectionService.OpInput body) {
        return collections.issueOrder(body);
    }

    @PostMapping("/orders/{id}/cancel")
    public CollectionService.OpView cancelOrder(@PathVariable UUID id, @Valid @RequestBody Reason b) {
        return collections.cancelOrder(id, b.reason());
    }

    // --- receipts ---

    /** {@code cashTendered}: the cash handed over, when change is due (optional). */
    record IssueReceipt(@NotBlank String opNo, @NotEmpty List<CollectionService.PaymentInput> payments, java.math.BigDecimal cashTendered) {
    }

    @PostMapping("/receipts")
    @ResponseStatus(HttpStatus.CREATED)
    public CollectionService.ReceiptView issueReceipt(@Valid @RequestBody IssueReceipt b) {
        return collections.issueReceipt(b.opNo(), b.payments(), b.cashTendered());
    }

    @GetMapping("/receipts/{id}")
    public CollectionService.ReceiptView receipt(@PathVariable UUID id) {
        return collections.receipt(id);
    }

    @GetMapping("/receipts/undeposited")
    public List<CollectionService.ReceiptView> undeposited(@RequestParam(required = false) String fund) {
        return collections.undeposited(fund);
    }

    record SendReceipt(@jakarta.validation.constraints.Size(max = 254) String email) {
    }

    /** E-mails the payor the receipt's private link. */
    @PostMapping("/receipts/{id}/send")
    public CollectionService.ReceiptView sendReceipt(@PathVariable UUID id, @Valid @RequestBody(required = false) SendReceipt b) {
        return collections.send(id, b == null ? null : b.email());
    }

    @PostMapping("/receipts/{id}/cancel")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public CollectionService.ReceiptView cancelReceipt(@PathVariable UUID id, @Valid @RequestBody Reason b) {
        return collections.requestCancel(id, b.reason());
    }

    // --- deposits ---

    /** {@code denominations}: the cash deposited by bill and coin, as on the slip (optional). */
    record NewDeposit(@NotNull UUID bankAccountId, LocalDate depositDate, @NotEmpty List<UUID> receiptIds, List<CollectionDesk.Pieces> denominations) {
    }

    @PostMapping("/deposits")
    @ResponseStatus(HttpStatus.CREATED)
    public CollectionService.DepositView deposit(@Valid @RequestBody NewDeposit b) {
        return collections.deposit(b.bankAccountId(), b.depositDate(), b.receiptIds(), b.denominations());
    }

    @GetMapping("/register")
    public CollectionService.Register register(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) UUID dimensionUnitId,
            @RequestParam(required = false) String dimensionAsOf) {
        return collections.register(from, to, new ReportingDimensions.By(dimensionUnitId, dimensionAsOf));
    }

    // --- fund transfers ---

    @GetMapping("/transfers")
    public List<FundTransferService.TransferView> transfers() {
        return transfers.list();
    }

    @PostMapping("/transfers")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public FundTransferService.TransferView requestTransfer(@RequestBody FundTransferService.TransferInput body) {
        return transfers.request(body);
    }
}
