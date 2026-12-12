package ph.gov.pcso.fas.cashmanagement.internal;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.integrity.RetainedRecords;
import ph.gov.pcso.fas.shared.integrity.RetainedTable;

/**
 * Cash records on the retention schedule (TOR 1.13; NAP GRDS: official receipts, deposit slips, orders of payment,
 * petty cash vouchers, ten years after post-audit and final settlement).
 */
@Configuration(proxyBeanMethods = false)
class CashRetention {

    @Bean
    RetainedRecords receiptRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "RECEIPTS", "Official receipts (collections)", "cash.receipt").module("Cash management")
                .number("t.receipt_no").date("t.receipt_date").amount("t.total_amount").party("t.payor_name")
                .settled("t.deposit_id IS NOT NULL OR t.status IN ('CANCELLED', 'DISHONORED')", "deposited, cancelled or dishonored")
                .child("payments", "cash.receipt_payment", "receipt_id");
    }

    @Bean
    RetainedRecords orderOfPaymentRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "ORDERS_OF_PAYMENT", "Orders of payment", "cash.order_of_payment").module("Cash management")
                .number("t.op_no").date("t.op_date").amount("t.total_amount").party("t.payor_name")
                .settled("t.status IN ('PAID', 'CANCELLED')", "paid or cancelled").child("lines", "cash.order_of_payment_line", "op_id");
    }

    @Bean
    RetainedRecords depositRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "DEPOSITS", "Deposit slips", "cash.deposit").module("Cash management")
                .number("t.deposit_no").date("t.deposit_date").amount("t.total_amount").party("(SELECT b.account_name FROM cash.bank_account b WHERE b.id = t.bank_account_id)")
                .settled("t.cleared_on IS NOT NULL", "cleared against the bank statement");
    }

    @Bean
    RetainedRecords fundTransferRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "FUND_TRANSFERS", "Fund transfers between bank accounts", "cash.fund_transfer").module("Cash management")
                .number("COALESCE(t.reference, CAST(t.id AS NVARCHAR(30)))").date("t.transfer_date").amount("t.amount")
                .settled("t.status IN ('POSTED', 'REJECTED', 'WITHDRAWN')", "posted, rejected or withdrawn");
    }

    @Bean
    RetainedRecords pettyCashRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "PETTY_CASH", "Petty cash vouchers", "cash.petty_cash_voucher").module("Cash management")
                .number("t.pcv_no").date("t.pcv_date").amount("t.amount").party("t.payee")
                .settled("t.status IN ('REPLENISHED', 'CANCELLED')", "replenished or cancelled");
    }

    @Bean
    RetainedRecords dishonoredCheckRetention(JdbcClient jdbc) {
        return RetainedTable.of(jdbc, "DISHONORED_CHECKS", "Notices of dishonored checks", "cash.dishonored_check").module("Cash management")
                .number("t.notice_no").date("t.returned_on").amount("t.amount")
                .settled("t.status = 'REDEEMED'", "redeemed");
    }
}
