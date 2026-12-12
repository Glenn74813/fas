package ph.gov.pcso.fas.checkmanagement.internal;

import static ph.gov.pcso.fas.systemconfiguration.ConfigSchema.*;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchema;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchemaContributor;

/** Forms of the check and cash requirement settings (Increment 161), checked by CashRequirementSettingsValidator. */
@Component
class CheckConfigSchemas implements ConfigSchemaContributor {

    @Override
    public List<ConfigSchema> schemas() {
        return List.of(
                new ConfigSchema("checks.cash-requirement.buckets", Group.CASH, "Cash requirement report: due buckets",
                        "The columns of the cash requirement report, in days from today (negative: overdue). The first has no \"from\", the last no "
                                + "\"to\", and each starts the day after the one before.",
                        "TOR 15.1 (placeholder buckets until PCSO decides)",
                        "[{\"code\":\"OVERDUE\",\"label\":\"Overdue\",\"to\":-1},{\"code\":\"DUE_0_30\",\"label\":\"Due within 30 days\",\"from\":0,\"to\":30},"
                                + "{\"code\":\"DUE_LATER\",\"label\":\"Due after 30 days\",\"from\":31}]",
                        table("", "Buckets",
                                text("code", "Code").req().distinct().pattern("[A-Z0-9_]{1,30}"),
                                text("label", "Column title").req().maxLength(80),
                                integer("from", "From day").range(-3650, 3650).unit("days"),
                                integer("to", "To day").range(-3650, 3650).unit("days")).req()),
                new ConfigSchema("checks.cash-requirement.due-date-rule", Group.CASH, "Cash requirement report: due date of a voucher",
                        "How a voucher's due date is worked out for the cash requirement report.",
                        "TOR 15.1 (placeholder rule until PCSO decides)", "{\"basis\":\"BILLING_RECEIVED_PLUS_TERMS\",\"defaultTermsDays\":0}",
                        object(
                                choice("basis", "Due date", "BILLING_RECEIVED_PLUS_TERMS=Billing received plus payment terms",
                                        "INVOICE_DATE_PLUS_TERMS=Invoice date plus payment terms", "VOUCHER_DATE_PLUS_TERMS=Voucher date plus payment terms",
                                        "VOUCHER_DATE_PLUS_FIXED_DAYS=Voucher date plus fixed days").req(),
                                integer("fixedDays", "Fixed days").range(0, 365).unit("days").help("Only with \"voucher date plus fixed days\""),
                                integer("defaultTermsDays", "Terms of suppliers without payment terms").range(0, 365).unit("days"))),
                new ConfigSchema("checks.fund-sources.cash-accounts", Group.CASH, "Sources and application of funds: cash accounts",
                        "The accounts counted as cash in the sources and application of funds report; each takes the accounts below it.",
                        "TOR 15.2 (placeholder until PCSO decides)", "{\"accounts\":[\"101\"],\"includeBankAccounts\":true}",
                        object(
                                list("accounts", "Cash accounts or account groups", pick("", "Account or group", Picker.ACCOUNT_PREFIX).distinct()),
                                bool("includeBankAccounts", "Add every bank account's cash account"))),
                new ConfigSchema("checks.micr-brstn", Group.CASH, "MICR routing numbers (BRSTN) of bank accounts",
                        "The 9-digit bank routing number printed on the MICR line of checks on blank stock, per bank account. An account not listed "
                                + "prints 000000000.",
                        "TOR 15.19; PCHC check standards (CICS)", "{}",
                        map("", "Routing numbers", pick("", "Bank account", Picker.BANK_ACCOUNT), text("", "BRSTN").pattern("\\d{9}"))));
    }
}
