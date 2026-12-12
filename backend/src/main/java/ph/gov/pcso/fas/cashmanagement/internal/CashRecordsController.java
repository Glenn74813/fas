package ph.gov.pcso.fas.cashmanagement.internal;

import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.organization.ReportingDimensions;

/** The cash records and the breakdown of fund transfers of collections (TOR 10.1.14(11)–(13), 10.1.15), for any period. */
@RestController
@RequestMapping("/api/v1/cash/records")
class CashRecordsController {

    private final CashRecords records;
    private final CollectionTransferBreakdown breakdown;

    CashRecordsController(CashRecords records, CollectionTransferBreakdown breakdown) {
        this.records = records;
        this.breakdown = breakdown;
    }

    /** The Cash Receipts Record (Cash Receipts and Deposits Record) of each collecting officer. */
    @GetMapping("/cash-receipts")
    public CashRecords.ReceiptsRecord cashReceipts(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String fund,
            @RequestParam(required = false) UUID cashierId, @RequestParam(required = false) UUID dimensionUnitId,
            @RequestParam(required = false) String dimensionAsOf) {
        return records.receiptsRecord(from, to, fund, cashierId, new ReportingDimensions.By(dimensionUnitId, dimensionAsOf));
    }

    /** The petty cash funds and cash accounts a Cash Disbursements Record can be run for. */
    @GetMapping("/books")
    public java.util.List<CashRecords.Book> books() {
        return records.books();
    }

    /** The Petty Cash Fund Record of one petty cash fund. */
    @GetMapping("/petty-cash")
    public CashRecords.PettyCashRecord pettyCash(@RequestParam String pettyCashFund,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return records.pettyCashRecord(pettyCashFund, from, to);
    }

    /** The Cash Disbursements Record of the cash on hand vouchers are paid from (one cash account of one fund). */
    @GetMapping("/cash-book")
    public CashRecords.CashBook cashBook(@RequestParam String cashAccount, @RequestParam String fund,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return records.cashBook(cashAccount, fund, from, to);
    }

    /** Breakdown of the fund transfers of collections from the collecting accounts to the funds' accounts. */
    @GetMapping("/collection-transfers")
    public CollectionTransferBreakdown.Breakdown collectionTransfers(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String sourceAccount,
            @RequestParam(required = false) UUID dimensionUnitId, @RequestParam(required = false) String dimensionAsOf) {
        return breakdown.breakdown(from, to, sourceAccount, new ReportingDimensions.By(dimensionUnitId, dimensionAsOf));
    }
}
