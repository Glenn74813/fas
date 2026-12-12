package ph.gov.pcso.fas.billing.internal;

import static ph.gov.pcso.fas.systemconfiguration.ConfigSchema.*;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchema;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchemaContributor;

/** Forms of the billing settings (Increment 161), checked by BillConfigValidator and the statement validators. */
@Component
class BillingConfigSchemas implements ConfigSchemaContributor {

    @Override
    public List<ConfigSchema> schemas() {
        return List.of(
                new ConfigSchema("bill.cashier-tax-codes", Group.BILLING, "Tax on cashier collections",
                        "The tax code (from the taxes on bills) of each nature of collection; the collected amount includes the tax. A nature not "
                                + "listed is VAT-exempt.",
                        "NIRC Sec. 106-108; RR 16-2005 (VAT on sale of services and lease)", "{\"RENT\":\"VAT\"}",
                        map("", "Tax by nature of collection", pick("", "Nature of collection", Picker.COLLECTION_NATURE), pick("", "Tax", Picker.TAX_CODE))),
                new ConfigSchema("bill.late-payment-penalty", Group.BILLING, "Penalty and fees on overdue bills",
                        "The monthly penalty on the unpaid principal of an overdue bill, the grace days, and other fees charged on overdue bills.",
                        "Civil Code Art. 2209 (interest on delay); placeholder rate until PCSO approves its own",
                        "{\"ratePerMonth\":0.005,\"graceDays\":0,\"revenueCode\":\"PENALTY\",\"fees\":[]}",
                        object(
                                number("ratePerMonth", "Rate per month or part").req().fraction(),
                                integer("graceDays", "Grace days").range(0, 365).unit("days"),
                                text("revenueCode", "Revenue code of the penalty").req().help("A BILLING / REVENUE posting rule subtype"),
                                table("fees", "Other fees",
                                        text("code", "Code").req().distinct().pattern("^[A-Z0-9][A-Z0-9_-]{0,29}$"),
                                        text("name", "Name").req().maxLength(200),
                                        text("revenueCode", "Revenue code").req(),
                                        number("amount", "Fixed amount").range(0, null).unit("pesos").help("Give a fixed amount or a rate, not both"),
                                        number("rate", "Rate").fraction()))),
                new ConfigSchema("bill.payment-priority", Group.BILLING, "Order in which a payment settles charges",
                        "Drag the charges into the order a payment settles them; each appears once.",
                        "Civil Code Art. 1253 (interest before principal)", "[\"PENALTY\",\"INTEREST\",\"PRINCIPAL\"]",
                        list("", "Order", choice("", "Charge", "PRINCIPAL=Principal", "INTEREST=Interest", "PENALTY=Penalty").distinct()).req()),
                new ConfigSchema("bill.seller", Group.BILLING, "PCSO as seller on e-invoices",
                        "PCSO's details as registered with the BIR, printed on invoices and sent with e-invoices.",
                        "RR 7-2024 (invoicing requirements); RR 8-2022 (EIS)",
                        "{\"tin\":\"000-000-000-00000\",\"name\":\"Philippine Charity Sweepstakes Office\",\"branchCode\":\"00000\",\"vatRegistered\":true}",
                        object(
                                text("tin", "TIN").req(),
                                text("name", "Registered name").req(),
                                text("businessName", "Business name"),
                                text("address", "Registered address"),
                                text("branchCode", "Branch code"),
                                text("email", "E-mail"),
                                text("ptiNumber", "Permit to use (PTU/PTI) no."),
                                bool("vatRegistered", "VAT-registered"))),
                new ConfigSchema("bill.statement-email-monthly", Group.BILLING, "Monthly e-mail of statements of account",
                        "On the day given, the statement of the previous month goes to every customer with an e-mail address and at least the "
                                + "minimum balance.",
                        "PCSO policy (placeholder schedule)", "{\"enabled\":true,\"dayOfMonth\":5,\"delinquentOnly\":false,\"minBalance\":0.01}",
                        object(
                                bool("enabled", "Send every month").req(),
                                integer("dayOfMonth", "Day of the month").req().range(1, 28),
                                bool("delinquentOnly", "Only customers with overdue bills"),
                                number("minBalance", "Minimum balance").range(0, null).unit("pesos"))),
                new ConfigSchema("bill.tax-rates", Group.BILLING, "Taxes on bills",
                        "Taxes that bill lines may carry, with their rates and whether prices include them.",
                        "NIRC Sec. 106-108 as amended by RA 10963 (VAT 12%)", "[{\"code\":\"VAT\",\"name\":\"Value-added tax 12%\",\"rate\":0.12,\"inclusive\":false}]",
                        table("", "Taxes",
                                text("code", "Code").req().distinct().pattern("^[A-Z][A-Z0-9_]{0,29}$"),
                                text("name", "Name").req(),
                                number("rate", "Rate").req().fraction(),
                                bool("inclusive", "Prices include the tax"))));
    }
}
