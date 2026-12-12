package ph.gov.pcso.fas.revenueallocation.internal;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigPlaceholders;

/**
 * Placeholders for the revenue allocation settings (TOR 19.2–19.13), in FAS's own format. None is in force by itself:
 * each is shown on the Settings screen for a maker to propose, changed or as it is, and another person approves. Values
 * that stand for a law cite it; the rest are marked PLACEHOLDER.
 */
@Component
class RevenuePlaceholders implements ConfigPlaceholders {

    static final String MARK = "PLACEHOLDER — for PCSO to confirm";

    static final String ALLOCATION_RULES = """
            [{"game":"*","rounding":"HALF_UP","deductionsBorneBy":"OPERATING/OPERATING","shares":[\
            {"fund":"PRIZE","category":"PRIZE","rate":0.55},{"fund":"CHARITY","category":"CHARITY","rate":0.30},\
            {"fund":"OPERATING","category":"OPERATING","rate":0.12},{"fund":"OPERATING","category":"PRINTING_COST","rate":0.03}],\
            "basis":"RA 1169 Sec. 6 as amended by BP 42: prize fund 55%, charity fund 30%, operating fund 15% (printing cost 3% within it: PLACEHOLDER)"}]""";

    static final String FUND_DISTRIBUTION = """
            [{"fund":"CHARITY","basis":"PLACEHOLDER: mandated contributions first, the rest to PCSO's charity programs",\
            "parts":[{"code":"MANDATED","name":"Mandated contributions under special laws (placeholder)","rate":0.30},\
            {"code":"MEDICAL","name":"Medical assistance program (placeholder)","rate":0.50},\
            {"code":"OTHER_PROGRAMS","name":"Other charity programs and services (placeholder)","rate":0.20}]},\
            {"fund":"OPERATING","basis":"PLACEHOLDER: the operating fund's approved budget split",\
            "parts":[{"code":"PERSONNEL","name":"Personnel services (placeholder)","rate":0.40},\
            {"code":"MOOE","name":"Maintenance and other operating expenses (placeholder)","rate":0.50},\
            {"code":"CAPITAL","name":"Capital outlay (placeholder)","rate":0.10}]},\
            {"fund":"PRIZE","basis":"RA 1169 Sec. 6: the prize fund pays the prizes",\
            "parts":[{"code":"PRIZE_PAYOUT","name":"Prizes and the prize reserve","rate":1}]}]""";

    @Override
    public Map<String, Placeholder> placeholders() {
        var m = new LinkedHashMap<String, Placeholder>();
        m.put(RevSettings.RULES, new Placeholder(ALLOCATION_RULES,
                "RA 1169 Sec. 6 as amended by BP 42 (55% prize, 30% charity, 15% operating) for every game (\"*\"), so any game, "
                        + "existing or added later, is allocated at once. A game whose Board resolution sets other ratios gets an entry of its own. "
                        + MARK + ": the printing-cost share within the operating fund."));
        m.put(PrizeClaimPeriod.KEY, new Placeholder("365",
                "RA 1169 Sec. 6: prizes not claimed within one year from the draw are forfeited. PCSO to confirm (CL-073)."));
        m.put(ForfeitureTreatment.KEY, new Placeholder("""
                {"fromFund":"PRIZE","toFund":"CHARITY","basis":"RA 1169 Sec. 6: forfeited prizes form part of the charity fund"}""",
                "RA 1169 Sec. 6: forfeited prizes go to the charity fund. Booked with the PRIZE_FORFEITURE posting rules (CL-073)."));
        m.put(FundDistributionRules.KEY, new Placeholder(FUND_DISTRIBUTION,
                MARK + " (TOR 19.9): how each fund is distributed further. The charity and operating splits are illustrative; "
                        + "the prize fund goes whole to prizes."));
        return m;
    }
}
