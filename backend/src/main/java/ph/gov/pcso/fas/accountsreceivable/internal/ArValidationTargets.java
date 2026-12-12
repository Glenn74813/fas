package ph.gov.pcso.fas.accountsreceivable.internal;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import ph.gov.pcso.fas.systemconfiguration.ValidationTarget;
import ph.gov.pcso.fas.systemconfiguration.ValidationTarget.Field;

/**
 * The receivables records that user-defined validation rules may test (TOR 1.11, 1.12): agents, the receivables
 * recognized from their sales, their remittances, and employees' cash advances and liquidations.
 */
@Configuration
class ArValidationTargets {

    static final String AGENT = "AGENT";
    static final String RECEIVABLE = "AR_RECEIVABLE";
    static final String REMITTANCE = "AGENT_REMITTANCE";
    static final String ADVANCE = "EMPLOYEE_ADVANCE";
    static final String LIQUIDATION = "ADVANCE_LIQUIDATION";

    @Bean
    ValidationTarget agentValidationTarget() {
        return ValidationTarget.of(AGENT, "Agents", "when an agent is created or changed, and on the agent master-file upload",
                Field.text("agencyCode", "Agency code"), Field.text("agencyName", "Agency name"), Field.text("branchCode", "Branch code"),
                Field.text("agentType", "Agent type"), Field.text("bondType", "Bond type"), Field.amount("bondAmount", "Bond amount"),
                Field.date("bondExpiry", "Bond expiry"), Field.date("agreementExpiry", "Agreement expiry"), Field.text("address", "Address"),
                Field.text("email", "E-mail"), Field.text("contactNo", "Contact number"));
    }

    @Bean
    ValidationTarget arReceivableValidationTarget() {
        return ValidationTarget.of(RECEIVABLE, "Receivables from agents", "when the receivables of an agent's sales are recognized",
                Field.text("agencyCode", "Agency code"), Field.text("agencyName", "Agency name"), Field.text("sourceType", "Source document type"),
                Field.text("sourceRef", "Source document number"), Field.date("businessDate", "Business date"), Field.text("gameCode", "Game code"),
                Field.amount("totalAmount", "Total amount"), Field.text("fund", "Fund").onLines(), Field.text("category", "Category").onLines(),
                Field.amount("amount", "Amount").onLines());
    }

    @Bean
    ValidationTarget agentRemittanceValidationTarget() {
        return ValidationTarget.of(REMITTANCE, "Agent remittances", "when the banks' remittance file is uploaded (each row)",
                Field.text("bankAccount", "Bank account code"), Field.date("remittanceDate", "Remittance date"), Field.text("bankRef", "Bank reference"),
                Field.text("agencyCode", "Agency code"), Field.text("agencyName", "Agency name"), Field.text("branchCode", "Branch code"),
                Field.text("paymentMode", "Mode of payment"), Field.amount("amount", "Amount"), Field.date("salesDateTo", "Last sales date covered"));
    }

    @Bean
    ValidationTarget employeeAdvanceValidationTarget() {
        return ValidationTarget.of(ADVANCE, "Employee cash advances", "when the cash advance is requested",
                Field.text("employeeNo", "Employee number"), Field.text("employeeName", "Employee name"), Field.text("fund", "Fund"),
                Field.text("officeCode", "Office code"), Field.text("purpose", "Purpose"), Field.amount("amount", "Amount"),
                Field.date("caDate", "Date"), Field.date("liquidationDue", "Liquidation due"));
    }

    @Bean
    ValidationTarget advanceLiquidationValidationTarget() {
        return ValidationTarget.of(LIQUIDATION, "Liquidations of cash advances", "when the liquidation is submitted",
                Field.text("caNo", "Cash advance number"), Field.text("employeeNo", "Employee number"), Field.date("liquidationDate", "Liquidation date"),
                Field.amount("expenses", "Total expenses"), Field.amount("refundAmount", "Refund"), Field.text("refundReference", "Refund receipt number"),
                Field.text("accountCode", "Account code").onLines(), Field.text("description", "Line description").onLines(),
                Field.text("documentRef", "Supporting document number").onLines(), Field.amount("amount", "Line amount").onLines());
    }
}
