package ph.gov.pcso.fas.billing.internal;

import java.util.ArrayList;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import ph.gov.pcso.fas.systemconfiguration.DataValidation;
import ph.gov.pcso.fas.systemconfiguration.ValidationTarget;
import ph.gov.pcso.fas.systemconfiguration.ValidationTarget.Field;

/** The billing records that user-defined validation rules may test (TOR 1.11, 1.12): customers, bills and customer payments. */
@Configuration
class BillingValidationTargets {

    static final String BILL = "BILL";
    static final String PAYMENT = "CUSTOMER_PAYMENT";
    static final String CUSTOMER = "CUSTOMER";

    @Bean
    ValidationTarget billValidationTarget() {
        return ValidationTarget.of(BILL, "Bills and invoices", "when the bill is finalized (bills raised by other modules included)",
                Field.text("customerNo", "Customer number"), Field.text("customerName", "Customer name"), Field.text("fund", "Fund"),
                Field.text("officeCode", "Office code"), Field.date("billDate", "Bill date"), Field.date("dueDate", "Due date"),
                Field.text("particulars", "Particulars"), Field.text("currency", "Currency (blank for pesos)"), Field.amount("total", "Total"),
                Field.text("kind", "Line kind").onLines(), Field.text("component", "Charge component").onLines(),
                Field.text("revenueCode", "Revenue code").onLines(), Field.text("description", "Line description").onLines(),
                Field.amount("quantity", "Quantity").onLines(), Field.amount("unitPrice", "Unit price").onLines(),
                Field.text("taxCode", "Tax code").onLines(), Field.amount("lineTotal", "Line total").onLines());
    }

    @Bean
    ValidationTarget customerPaymentValidationTarget() {
        return ValidationTarget.of(PAYMENT, "Customer payments", "when the payment is recorded (cash sales included)",
                Field.text("customerNo", "Customer number"), Field.text("customerName", "Customer name"), Field.date("paymentDate", "Payment date"),
                Field.text("method", "Payment method"), Field.text("referenceNo", "Reference number"), Field.amount("amount", "Amount"),
                Field.text("fund", "Fund"), Field.text("officeCode", "Office code"), Field.text("currency", "Currency (blank for pesos)"),
                Field.text("documentKind", "Document issued (E_RECEIPT or E_INVOICE)"));
    }

    @Bean
    ValidationTarget customerValidationTarget() {
        return ValidationTarget.of(CUSTOMER, "Customers", "when a customer is created or changed",
                Field.text("customerNo", "Customer number"), Field.text("name", "Name"), Field.text("customerType", "Customer type"),
                Field.text("tin", "TIN"), Field.text("address", "Address"), Field.text("email", "E-mail"), Field.text("phone", "Telephone"));
    }

    static DataValidation.Subject bill(BillingStatement b, Customer customer, String officeCode) {
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : b.getLines()) {
            lines.add(DataValidation.values("kind", l.getKind(), "component", l.getComponent(), "revenueCode", l.getRevenueCode(), "description",
                    l.getDescription(), "quantity", l.getQuantity(), "unitPrice", l.getUnitPrice(), "taxCode", l.getTaxCode(), "lineTotal", l.getTotal()));
        }
        return new DataValidation.Subject(DataValidation.values("customerNo", customer.getCustomerNo(), "customerName", customer.getName(), "fund",
                b.getFundCode(), "officeCode", officeCode, "billDate", b.getBillDate(), "dueDate", b.getDueDate(), "particulars", b.getParticulars(),
                "currency", b.getCurrencyCode(), "total", b.getTotal()), lines);
    }
}
