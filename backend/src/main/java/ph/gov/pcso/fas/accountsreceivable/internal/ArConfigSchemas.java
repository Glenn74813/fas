package ph.gov.pcso.fas.accountsreceivable.internal;

import static ph.gov.pcso.fas.systemconfiguration.ConfigSchema.*;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchema;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchemaContributor;

/**
 * Forms of the receivables settings (Increment 161), checked by {@link ArConfigValidator} and the impairment validator.
 * The write-off policy ({@code ar.writeoff-policy}, Increment 160) adds its own form through another contributor; it is
 * listed under "AR and write-offs" as soon as its setting exists.
 */
@Component
class ArConfigSchemas implements ConfigSchemaContributor {

    static final Field ROUNDING = choice("rounding", "Rounding", "HALF_UP=Half up (0.5 goes up)", "HALF_EVEN=Half even (to the even centavo)");

    @Override
    public List<ConfigSchema> schemas() {
        return List.of(
                new ConfigSchema("ar.impairment-rates", Group.AR, "Expected credit loss rates of agents' receivables",
                        "The allowance for impairment rate by how many days have passed since the sales date. A receivable takes the rate of the largest "
                                + "\"from days\" it has reached.",
                        "PFRS 9 ¶5.5 simplified approach (provision matrix); rates are a demo until PCSO's study is approved",
                        "[{\"overDays\":0,\"rate\":0.01},{\"overDays\":31,\"rate\":0.05},{\"overDays\":91,\"rate\":0.25},{\"overDays\":181,\"rate\":0.5},{\"overDays\":366,\"rate\":1}]",
                        table("", "Rates by age",
                                integer("overDays", "From days past the sales date").req().range(0, null).unit("days").distinct(),
                                number("rate", "Loss rate").req().fraction()).req()),
                new ConfigSchema("ar.letter-templates", Group.AR, "Dunning and demand letter templates",
                        "The wording of collection letters to agents and employees. Use the placeholders {debtorName}, {debtorCode}, {amountDue}, "
                                + "{oldestDate}, {daysOverdue}, {asOf} and {letterNo} in the subject and body.",
                        "COA Circular 2016-005 (demand letters before a write-off); wording is a demo until PCSO approves its own",
                        "[{\"code\":\"D30\",\"name\":\"First notice\",\"kind\":\"DUNNING\",\"debtorType\":\"AGENT\",\"minDays\":30,"
                                + "\"subject\":\"Notice of unpaid account {letterNo}\",\"body\":\"Dear {debtorName},\\n\\nOur records show {amountDue} unpaid since "
                                + "{oldestDate}. Please remit it within seven days.\"}]",
                        table("", "Templates",
                                text("code", "Code").req().distinct().maxLength(30),
                                text("name", "Name"),
                                choice("kind", "Kind of letter", "DUNNING=Dunning (reminder)", "DEMAND=Demand letter").req(),
                                choice("debtorType", "Sent to", "AGENT=Lotto agents", "EMPLOYEE=Employees").req(),
                                integer("minDays", "Days overdue before it is sent").range(0, null).unit("days").help("Required for dunning letters"),
                                text("subject", "Subject").req().maxLength(200),
                                longText("body", "Body").req())),
                new ConfigSchema("ar.penalty-rules", Group.AR, "Penalties and fees on agents",
                        "Charges added to an agent's account: overdue penalties computed automatically after the grace days, and manual fees such as a "
                                + "returned-check fee.",
                        "PCSO agency agreements (demo values); RA 1169 as amended",
                        "[{\"code\":\"LATE\",\"name\":\"Late remittance penalty\",\"kind\":\"OVERDUE\",\"graceDays\":30,\"method\":\"PERCENT_OF_OPEN\",\"rate\":0.02,"
                                + "\"rounding\":\"HALF_UP\",\"fund\":\"OPERATING\",\"category\":\"PENALTY\"},{\"code\":\"BOUNCE\",\"name\":\"Returned check fee\","
                                + "\"kind\":\"MANUAL\",\"method\":\"FIXED\",\"amount\":500,\"fund\":\"OPERATING\",\"category\":\"FEES\"}]",
                        table("", "Rules",
                                text("code", "Code").req().distinct().maxLength(30),
                                text("name", "Name"),
                                choice("kind", "Kind", "OVERDUE=Overdue penalty (automatic)", "MANUAL=Manual fee").req(),
                                integer("graceDays", "Grace days").range(0, null).unit("days").help("Overdue penalties only"),
                                choice("method", "Computed as", "FIXED=Fixed amount", "PERCENT_OF_OPEN=Rate of the open balance"),
                                number("amount", "Fixed amount").range(0, null).unit("pesos"),
                                number("rate", "Rate").fraction(),
                                ROUNDING,
                                pick("fund", "Fund", Picker.FUND).req(),
                                text("category", "Receivable category").req().help("Where the charge is owed, e.g. PENALTY or FEES"))),
                new ConfigSchema("ar.remittance-allocation", Group.AR, "Distribution of short and excess remittances",
                        "How an agent's short remittance is spread over the funds, and where an excess goes.",
                        "PCSO collection policy (demo); GAM for GCs Vol. I ch. 5",
                        "{\"short\":\"PRO_RATA\",\"fundPriority\":[],\"excess\":\"AGENT_CREDIT\",\"excessFund\":\"OPERATING\"}",
                        object(
                                choice("short", "A short remittance is applied", "PRO_RATA=Pro rata over the funds", "OLDEST_FIRST=Oldest receivable first",
                                        "FUND_PRIORITY=By fund priority").req(),
                                list("fundPriority", "Fund priority (first is paid first)", pick("", "Fund", Picker.FUND).distinct())
                                        .help("Needed when short remittances go by fund priority"),
                                choice("excess", "An excess remittance becomes", "AGENT_CREDIT=A credit of the agent").req(),
                                pick("excessFund", "Fund of the excess", Picker.FUND).req())));
    }
}
