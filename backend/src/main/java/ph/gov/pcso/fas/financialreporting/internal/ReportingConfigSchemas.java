package ph.gov.pcso.fas.financialreporting.internal;

import static ph.gov.pcso.fas.systemconfiguration.ConfigSchema.*;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchema;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchemaContributor;

/**
 * Forms of the financial reporting settings (Increment 161), checked by CashAccountsValidator, FundUtilizationSettingValidator,
 * Pfrs18CategoriesValidator, IncomeTaxSettingValidator and RevenueRecognitionValidator.
 */
@Component
class ReportingConfigSchemas implements ConfigSchemaContributor {

    @Override
    public List<ConfigSchema> schemas() {
        return List.of(
                new ConfigSchema("fr.cash-accounts", Group.GL, "Cash and cash equivalents (statement of cash flows)",
                        "Accounts counted as cash and cash equivalents; each includes the accounts below it.",
                        "PAS 7 ¶6-9", "[\"10102020\",\"10101030\"]",
                        list("", "Accounts", pick("", "Account or group", Picker.ACCOUNT_PREFIX).distinct()).req()),
                new ConfigSchema("fr.fund-utilization", Group.GL, "Fund utilization reports",
                        "The income accounts allocated to the funds and each fund's legal share; a fund marked as a ceiling may not use more than its share.",
                        "RA 1169 Sec. 6 as amended by BP 42",
                        "{\"basis\":\"RA 1169 Sec. 6 as amended by BP 42\",\"allocationAccounts\":[\"40202300\"],\"funds\":[{\"fund\":\"PRIZE\",\"legalShare\":0.55},"
                                + "{\"fund\":\"CHARITY\",\"legalShare\":0.30},{\"fund\":\"OPERATING\",\"legalShare\":0.15,\"ceiling\":true}]}",
                        object(
                                longText("basis", "Basis").req(),
                                list("allocationAccounts", "Income accounts allocated", pick("", "Account or group", Picker.ACCOUNT_PREFIX)).req(),
                                table("funds", "Funds",
                                        pick("fund", "Fund", Picker.FUND).req().distinct(),
                                        number("legalShare", "Legal share").req().fraction(),
                                        bool("ceiling", "Share is a ceiling")).req())),
                new ConfigSchema("fr.pfrs18-categories", Group.GL, "PFRS 18 categories of income and expenses",
                        "Income and expense accounts reported as investing or financing; the rest (except income tax) is operating.",
                        "PFRS 18 ¶47-61 (effective 1 January 2027)", "{\"investing\":[\"40202210\"],\"financing\":[\"50301020\"],\"basis\":\"PFRS 18\"}",
                        object(
                                list("investing", "Investing", pick("", "Account or group", Picker.ACCOUNT_PREFIX).distinct()),
                                list("financing", "Financing", pick("", "Account or group", Picker.ACCOUNT_PREFIX).distinct()),
                                longText("basis", "Basis").req())),
                new ConfigSchema("tax.income-tax", Group.GL, "Income tax",
                        "The regular corporate income tax rate and the minimum corporate income tax rate; the tax due is the higher of the two.",
                        "PAS 12; NIRC Sec. 27(A) and (E) as amended by RA 11534 (CREATE)",
                        "{\"rate\":0.25,\"mcitRate\":0.02,\"basis\":\"NIRC Sec. 27 as amended by RA 11534\"}",
                        object(
                                number("rate", "Regular rate").req().fraction(),
                                number("mcitRate", "Minimum corporate income tax rate").req().fraction().help("0 if it does not apply"),
                                longText("basis", "Basis").req())),
                new ConfigSchema("rev.recognition-points", Group.REVENUE, "When each revenue stream is recognised",
                        "The point at which each kind of revenue is recognised in the books.",
                        "PFRS 15 ¶31-38", "[{\"stream\":\"Lotto and digit games\",\"point\":\"ON_DRAW\",\"basis\":\"PFRS 15 38\"}]",
                        table("", "Revenue streams",
                                text("stream", "Revenue stream").req().distinct(),
                                choice("point", "Recognised", "ON_DRAW=On the draw", "ON_SALE=On sale", "ON_INVOICE=On invoicing",
                                        "ON_DELIVERY=On delivery", "ON_COLLECTION=On collection", "OVER_TIME=Over time").req(),
                                longText("basis", "Basis").req()).req()));
    }
}
