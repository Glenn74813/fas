package ph.gov.pcso.fas.revenueallocation.internal;

import static ph.gov.pcso.fas.systemconfiguration.ConfigSchema.*;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchema;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchemaContributor;

/** Forms of the revenue allocation settings (Increment 161), checked by RevConfigValidator, FundDistributionValidator and ForfeitureTreatmentValidator. */
@Component
class RevConfigSchemas implements ConfigSchemaContributor {

    @Override
    public List<ConfigSchema> schemas() {
        return List.of(
                new ConfigSchema("rev.allocation-rules", Group.REVENUE, "Revenue allocation per game",
                        "How each game's net sales are split among the funds (and categories within a fund, such as printing cost). The rates of a "
                                + "game add up to 1. Use * for every game without its own entry.",
                        "RA 1169 Sec. 6 as amended by BP 42 (55% prize, 30% charity, 15% operating)",
                        "[{\"game\":\"*\",\"rounding\":\"HALF_UP\",\"deductionsBorneBy\":\"OPERATING/OPERATING\",\"shares\":[{\"fund\":\"PRIZE\",\"category\":\"PRIZE\","
                                + "\"rate\":0.55},{\"fund\":\"CHARITY\",\"category\":\"CHARITY\",\"rate\":0.30},{\"fund\":\"OPERATING\",\"category\":\"OPERATING\",\"rate\":0.15}],"
                                + "\"basis\":\"RA 1169 Sec. 6\"}]",
                        table("", "Games",
                                pick("game", "Game", Picker.GAME).req().distinct().help("* for every game without its own entry"),
                                choice("rounding", "Rounding", "HALF_UP=Half up (0.5 goes up)", "HALF_EVEN=Half even (to the even centavo)").req(),
                                text("deductionsBorneBy", "Deductions borne by").req().help("PRO_RATA, or one share written FUND/CATEGORY, e.g. OPERATING/OPERATING"),
                                table("shares", "Shares",
                                        pick("fund", "Fund", Picker.FUND).req(),
                                        text("category", "Category").req().help("e.g. PRIZE, CHARITY, OPERATING, PRINTING_COST; needs its posting rules"),
                                        number("rate", "Rate").req().fraction()).req(),
                                longText("basis", "Basis")).req()),
                new ConfigSchema("rev.forfeiture-treatment", Group.REVENUE, "Forfeited prizes",
                        "The fund forfeited (unclaimed) prizes move from and to; booked with the prize forfeiture posting rules.",
                        "RA 1169 Sec. 6 (forfeited prizes form part of the charity fund)",
                        "{\"fromFund\":\"PRIZE\",\"toFund\":\"CHARITY\",\"basis\":\"RA 1169 Sec. 6\"}",
                        object(
                                pick("fromFund", "From fund", Picker.FUND).req(),
                                pick("toFund", "To fund", Picker.FUND).req(),
                                longText("basis", "Basis"))),
                new ConfigSchema("rev.fund-distribution", Group.REVENUE, "Further distribution of each fund",
                        "How a fund's allocation is further split into programs or parts. The rates of a fund add up to 1.",
                        "TOR 19.9; placeholder split until PCSO approves its own",
                        "[{\"fund\":\"PRIZE\",\"basis\":\"RA 1169 Sec. 6\",\"parts\":[{\"code\":\"PRIZE_PAYOUT\",\"name\":\"Prizes and the prize reserve\",\"rate\":1}]}]",
                        table("", "Funds",
                                pick("fund", "Fund", Picker.FUND).req().distinct(),
                                longText("basis", "Basis"),
                                table("parts", "Parts",
                                        text("code", "Code").req().distinct().pattern("^[A-Z0-9][A-Z0-9_]{0,29}$"),
                                        text("name", "Name").req(),
                                        number("rate", "Rate").req().fraction()).req()).req()));
    }
}
