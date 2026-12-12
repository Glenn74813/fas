package ph.gov.pcso.fas.cashmanagement.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import ph.gov.pcso.fas.systemconfiguration.DataValidation;
import ph.gov.pcso.fas.systemconfiguration.ValidationTarget;
import ph.gov.pcso.fas.systemconfiguration.ValidationTarget.Field;

/**
 * The cash documents that user-defined validation rules may test (TOR 1.11, 1.12): orders of payment and official
 * receipts, petty cash vouchers and their replenishment, and transfers between bank accounts.
 */
@Configuration
class CashValidationTargets {

    static final String RECEIPT = "CASH_RECEIPT";
    static final String PETTY_CASH = "PETTY_CASH_VOUCHER";
    static final String REPLENISHMENT = "PETTY_CASH_REPLENISHMENT";
    static final String TRANSFER = "FUND_TRANSFER";

    @Bean
    ValidationTarget cashReceiptValidationTarget() {
        return ValidationTarget.of(RECEIPT, "Orders of payment and official receipts",
                "when the order of payment is issued, and again when the official receipt is issued",
                Field.text("fund", "Fund"), Field.text("officeCode", "Office code"), Field.text("payorName", "Payor"),
                Field.text("payorAddress", "Payor's address"), Field.text("payorTin", "Payor's TIN"), Field.text("payorEmail", "Payor's e-mail"),
                Field.text("reference", "Reference"), Field.date("documentDate", "Date"), Field.amount("totalAmount", "Total amount"),
                Field.text("nature", "Nature of collection").onLines(), Field.text("description", "Line description").onLines(),
                Field.amount("amount", "Line amount").onLines());
    }

    @Bean
    ValidationTarget pettyCashVoucherValidationTarget() {
        return ValidationTarget.of(PETTY_CASH, "Petty cash vouchers", "when the petty cash voucher is issued",
                Field.text("pettyCashFund", "Petty cash fund code"), Field.text("fund", "Fund"), Field.text("officeCode", "Office code"),
                Field.date("pcvDate", "Voucher date"), Field.text("payee", "Payee"), Field.text("purpose", "Purpose"),
                Field.text("accountCode", "Account code"), Field.amount("amount", "Amount"));
    }

    @Bean
    ValidationTarget pettyCashReplenishmentValidationTarget() {
        return ValidationTarget.of(REPLENISHMENT, "Petty cash replenishments", "when the replenishment voucher is requested",
                Field.text("pettyCashFund", "Petty cash fund code"), Field.text("fund", "Fund"), Field.text("officeCode", "Office code"),
                Field.date("requestDate", "Request date"), Field.amount("voucherCount", "Number of vouchers"), Field.amount("totalAmount", "Total amount"),
                Field.text("pcvNo", "Petty cash voucher number").onLines(), Field.text("payee", "Payee").onLines(),
                Field.text("purpose", "Purpose").onLines(), Field.text("accountCode", "Account code").onLines(), Field.amount("amount", "Amount").onLines());
    }

    @Bean
    ValidationTarget fundTransferValidationTarget() {
        return ValidationTarget.of(TRANSFER, "Fund transfers between bank accounts", "when the transfer is requested",
                Field.text("fromAccount", "From bank account code"), Field.text("fromFund", "From fund"), Field.text("toAccount", "To bank account code"),
                Field.text("toFund", "To fund"), Field.amount("amount", "Amount"), Field.date("transferDate", "Transfer date"),
                Field.text("reference", "Reference"), Field.text("reason", "Purpose"));
    }

    /** An order of payment (or the receipt issued on it) as the rules see it. */
    static DataValidation.Subject receipt(String fund, String officeCode, String payorName, String payorAddress, String payorTin, String payorEmail,
            String reference, LocalDate date, List<Map<String, Object>> lines) {
        var total = lines.stream().map(l -> l.get("amount")).filter(BigDecimal.class::isInstance).map(BigDecimal.class::cast)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new DataValidation.Subject(DataValidation.values("fund", fund, "officeCode", officeCode, "payorName", payorName, "payorAddress",
                payorAddress, "payorTin", payorTin, "payorEmail", payorEmail, "reference", reference, "documentDate", date, "totalAmount", total), lines);
    }

    static DataValidation.Subject receipt(OrderOfPayment op, String officeCode, LocalDate date) {
        var lines = new ArrayList<Map<String, Object>>();
        op.getLines().forEach(l -> lines.add(DataValidation.values("nature", l.getNature(), "description", l.getDescription(), "amount", l.getAmount())));
        return receipt(op.getFundCode(), officeCode, op.getPayorName(), op.getPayorAddress(), op.getPayorTin(), op.getPayorEmail(), op.getReference(),
                date, lines);
    }
}
