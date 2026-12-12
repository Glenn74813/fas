package ph.gov.pcso.fas.cashmanagement.internal;

import static ph.gov.pcso.fas.systemconfiguration.ConfigSchema.*;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchema;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchemaContributor;

/**
 * Forms of the cash settings (Increment 161), checked by CollectionRulesValidator, InvestmentEclRatesValidator,
 * PettyCashRulesValidator and ReceiptNumberingValidator.
 */
@Component
class CashConfigSchemas implements ConfigSchemaContributor {

    @Override
    public List<ConfigSchema> schemas() {
        return List.of(
                new ConfigSchema("cash.collection-rules", Group.CASH, "Collections at the counter",
                        "Natures of collection that print as acknowledgment receipts, when a check is stale, and whether postdated checks are accepted.",
                        "COA Circular 2001-004; GAM for GCs Vol. I ch. 5", "{\"acknowledgmentNatures\":[\"BID_SECURITY\"],\"staleCheckDays\":180,\"acceptPostdatedChecks\":false}",
                        object(
                                list("acknowledgmentNatures", "Natures printed as acknowledgment receipts", pick("", "Nature of collection", Picker.COLLECTION_NATURE).distinct()),
                                integer("staleCheckDays", "A check is stale after").range(1, 366).unit("days"),
                                bool("acceptPostdatedChecks", "Accept postdated checks"))),
                new ConfigSchema("cash.investment-ecl-rates", Group.CASH, "Expected credit loss rates of investments",
                        "Loss rates per kind of investment: stage 1 is the 12-month rate, stages 2 and 3 are lifetime rates.",
                        "PFRS 9 ¶5.5 (demo rates until PCSO's study is approved)",
                        "{\"rates\":[{\"kind\":\"TIME_DEPOSIT\",\"stage1\":0.001,\"stage2\":0.02,\"stage3\":0.45}],\"basis\":\"Demo: PFRS 9 5.5.17\"}",
                        object(
                                table("rates", "Rates by kind of investment",
                                        choice("kind", "Kind", "TIME_DEPOSIT=Time deposit", "TREASURY_BILL=Treasury bill", "TREASURY_BOND=Treasury bond",
                                                "OTHER=Other").req().distinct(),
                                        number("stage1", "Stage 1 (12 months)").req().fraction(),
                                        number("stage2", "Stage 2 (lifetime)").req().fraction(),
                                        number("stage3", "Stage 3 (lifetime, credit-impaired)").req().fraction()).req(),
                                longText("basis", "Basis").req())),
                new ConfigSchema("cash.petty-cash-liquidation", Group.CASH, "Petty cash advances and replenishment",
                        "Whether petty cash may be paid as advances, the days to liquidate them, when the fund is due for replenishment and the cash "
                                + "count difference accepted without an explanation.",
                        "GAM for GCs Vol. I ch. 6; COA Circular 97-002 (TOR 17)",
                        "{\"advancesAllowed\":true,\"liquidateWithinDays\":5,\"replenishAtPercent\":25,\"countTolerance\":0.00,\"certificationMax\":300.00}",
                        object(
                                bool("advancesAllowed", "Advances allowed"),
                                integer("liquidateWithinDays", "Liquidate within").range(1, 365).unit("days"),
                                number("replenishAtPercent", "Replenish when cash on hand is at or below").range(0, 100).unit("percent"),
                                number("countTolerance", "Cash count difference accepted").range(0, null).unit("pesos"),
                                number("certificationMax", "Most paid on a certification instead of a receipt").range(0, null).unit("pesos"))),
                new ConfigSchema("cash.petty-cash-rules", Group.CASH, "Petty cash limits",
                        "The most one petty cash voucher may pay, the days in which vouchers to the same payee for the same account count together "
                                + "(no splitting), and the accounts petty cash may not be charged to.",
                        "GAM for GCs Vol. I ch. 6 (demo limit)", "{\"maxPerVoucher\":15000.00,\"splitWindowDays\":1,\"excludedAccounts\":[\"50101010\"]}",
                        object(
                                number("maxPerVoucher", "Most per voucher").range(0.01, null).unit("pesos"),
                                integer("splitWindowDays", "Splitting window").range(0, 31).unit("days"),
                                list("excludedAccounts", "Accounts not paid from petty cash", pick("", "Account", Picker.ACCOUNT).distinct()))),
                new ConfigSchema("cash.receipt-numbering", Group.CASH, "Receipt numbers of a collecting office",
                        "The numbering series of the office's official receipts and the code of each cashier in the number.",
                        "COA Circular 2001-004; GAM for GCs Vol. I ch. 5 (accountable forms)",
                        "{\"series\":\"CASH_RECEIPT\",\"cashierCodes\":{},\"basis\":\"COA Circular 2001-004\"}",
                        object(
                                pick("series", "Numbering series", Picker.SERIES).req(),
                                map("cashierCodes", "Cashier codes", pick("", "Cashier (sign-in name)", Picker.USER),
                                        text("", "Code").pattern("[A-Z0-9-]{1,10}").distinct()),
                                longText("basis", "Basis"))));
    }
}
