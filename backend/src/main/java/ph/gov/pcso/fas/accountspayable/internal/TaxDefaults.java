package ph.gov.pcso.fas.accountspayable.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

/**
 * The accounts payable tax settings (TOR 11.2-11.8) and the defaults taken from public law that apply until PCSO
 * approves its own effective-dated version of a setting. Each default names its source; what PCSO must confirm is in
 * docs/PCSO-questions.md (CL-025, CL-048, CL-050, CL-051).
 */
final class TaxDefaults {

    private TaxDefaults() {
    }

    static final String FUND_PREFIX_KEY = "ap.dv-fund-prefixes";
    static final String DST_KEY = "ap.dst";
    static final String LGU_KEY = "ap.lgu-shares";
    static final String REMITTANCE_KEY = "ap.remittance-agencies";

    /** The basis shown for a setting PCSO (or the demo, increment 101) approved: its own version, not the default from the law. */
    static final String APPROVED_BASIS = "PCSO's approved version, proposed and approved by two people under Settings";

    /** A setting as used on a date: the approved version, or the built-in default with its source. */
    record Used<T>(T value, UUID versionId, LocalDate effectiveFrom, String basis) {

        boolean isDefault() {
            return versionId == null;
        }
    }

    // --- 11.3 withholding taxes ---

    static final String WITHHOLDING_SOURCE = "Built-in default from RR 2-98 Sec. 2.57.2 as amended by RR 11-2018 (TRAIN): government offices withhold "
            + "1% on goods and 2% on services (net of VAT), 5% on rentals, professional fees 5%/10% (individuals, gross up to / over P3M) and 10%/15% "
            + "(juridical, up to / over P720,000); NIRC Sec. 114(C) as amended by RA 10963 and RR 4-2007/RR 4-2021: 5% VAT withheld on payments to "
            + "VAT-registered suppliers; NIRC Sec. 116: 3% percentage tax withheld from non-VAT suppliers. ATCs per BIR Form 1601-EQ/2307. PCSO to "
            + "confirm (CL-025)";

    /** Categories: GOODS, SERVICES, RENTAL (juridical payees), GOODS_IND, SERVICES_IND, RENTAL_IND, PROF_IND(_HIGH), PROF_JUR(_HIGH). */
    static final String WITHHOLDING_TABLE = """
            [{"code":"WC158","name":"EWT 1% goods (top withholding agent)","rate":0.01,"base":"EXCL_VAT","vatRate":0.12,"rounding":"HALF_UP","categories":["GOODS"]},
             {"code":"WI158","name":"EWT 1% goods, individual","rate":0.01,"base":"EXCL_VAT","vatRate":0.12,"rounding":"HALF_UP","categories":["GOODS_IND"]},
             {"code":"WC160","name":"EWT 2% services (top withholding agent)","rate":0.02,"base":"EXCL_VAT","vatRate":0.12,"rounding":"HALF_UP","categories":["SERVICES"]},
             {"code":"WI160","name":"EWT 2% services, individual","rate":0.02,"base":"EXCL_VAT","vatRate":0.12,"rounding":"HALF_UP","categories":["SERVICES_IND"]},
             {"code":"WC100","name":"EWT 5% rentals","rate":0.05,"base":"EXCL_VAT","vatRate":0.12,"rounding":"HALF_UP","categories":["RENTAL"]},
             {"code":"WI100","name":"EWT 5% rentals, individual","rate":0.05,"base":"EXCL_VAT","vatRate":0.12,"rounding":"HALF_UP","categories":["RENTAL_IND"]},
             {"code":"WI010","name":"EWT 5% professional fees, individual up to P3M","rate":0.05,"base":"EXCL_VAT","vatRate":0.12,"rounding":"HALF_UP","categories":["PROF_IND"]},
             {"code":"WI011","name":"EWT 10% professional fees, individual over P3M","rate":0.10,"base":"EXCL_VAT","vatRate":0.12,"rounding":"HALF_UP","categories":["PROF_IND_HIGH"]},
             {"code":"WC010","name":"EWT 10% professional fees, juridical up to P720,000","rate":0.10,"base":"EXCL_VAT","vatRate":0.12,"rounding":"HALF_UP","categories":["PROF_JUR"]},
             {"code":"WC011","name":"EWT 15% professional fees, juridical over P720,000","rate":0.15,"base":"EXCL_VAT","vatRate":0.12,"rounding":"HALF_UP","categories":["PROF_JUR_HIGH"]},
             {"code":"WV010","name":"VAT withheld 5%, goods","rate":0.05,"base":"NET_OF_VAT","vatRate":0.12,"rounding":"HALF_UP","categories":["GOODS","GOODS_IND"],"section":"BUSINESS","vatStatuses":["VAT"]},
             {"code":"WV020","name":"VAT withheld 5%, services","rate":0.05,"base":"NET_OF_VAT","vatRate":0.12,"rounding":"HALF_UP","categories":["SERVICES","SERVICES_IND","RENTAL","RENTAL_IND","PROF_IND","PROF_IND_HIGH","PROF_JUR","PROF_JUR_HIGH"],"section":"BUSINESS","vatStatuses":["VAT"]},
             {"code":"WB080","name":"Percentage tax withheld 3%","rate":0.03,"base":"GROSS","rounding":"HALF_UP","categories":["GOODS","GOODS_IND","SERVICES","SERVICES_IND","RENTAL","RENTAL_IND","PROF_IND","PROF_IND_HIGH","PROF_JUR","PROF_JUR_HIGH"],"section":"BUSINESS","vatStatuses":["NON_VAT"]}]""";

    static Used<List<WithholdingTaxes.Entry>> withholding(ConfigLookup config, ObjectMapper json, LocalDate date) {
        return config.effective(VoucherService.TAX_KEY, date)
                .map(v -> new Used<>(WithholdingTaxes.parse(v.value(), json), v.versionId(), v.effectiveFrom(), APPROVED_BASIS))
                .orElseGet(() -> new Used<>(WithholdingTaxes.parse(WITHHOLDING_TABLE, json), null, null, WITHHOLDING_SOURCE));
    }

    // --- 11.2 voucher numbers per fund ---

    static final String FUND_PREFIX_SOURCE = "Built-in default prefixes CF, PF and OF for the Charity, Prize and Operating Funds (RA 1169 Sec. 6); "
            + "PCSO to confirm its prescribed format (CL-019)";

    static Map<String, String> fundPrefixes(ConfigLookup config, ObjectMapper json, LocalDate date) {
        return config.effective(FUND_PREFIX_KEY, date).map(v -> parse(json, v.value(), new TypeReference<Map<String, String>>() {
        }, FUND_PREFIX_KEY)).orElse(Map.of("CHARITY", "CF", "PRIZE", "PF", "OPERATING", "OF"));
    }

    // --- 11.4 documentary stamp tax ---

    /**
     * @param rate         tax on a ticket costing up to {@code perPeso}, and again on every further {@code perPeso} or fraction
     * @param ticketPrices the dutiable cost of one ticket per product line or game code (a game code wins)
     * @param dueDays      days after the close of the month by which BIR Form 2000 is filed and the tax paid
     */
    record DstSetting(BigDecimal rate, BigDecimal perPeso, Map<String, BigDecimal> ticketPrices, Integer dueDays, String fund,
            String expenseAccount, String payeeSupplierCode, String basis) {
    }

    static final String DST_SOURCE = "Built-in default: NIRC Sec. 190 as amended by RA 10963 (TRAIN) Sec. 52, P0.20 on each lotto ticket or other "
            + "authorized number game ticket costing P1.00, plus P0.20 on every further P1.00 or fraction; filed on BIR Form 2000 and paid within five "
            + "days after the close of the month (NIRC Sec. 200(B)). Ticket prices are PCSO's published bet prices; PCSO to confirm the receipts "
            + "covered and the dutiable price (CL-050)";

    static final String DST_DEFAULT = """
            {"rate":0.20,"perPeso":1.00,"ticketPrices":{"LOTTO":20,"DIGIT":12,"KENO":12,"STL":10},"dueDays":5,"fund":"OPERATING",
             "expenseAccount":"50215010","payeeSupplierCode":"BIR"}""";

    static Used<DstSetting> dst(ConfigLookup config, ObjectMapper json, LocalDate date) {
        return config.effective(DST_KEY, date).map(v -> new Used<>(dst(json, v.value()), v.versionId(), v.effectiveFrom(), APPROVED_BASIS))
                .orElseGet(() -> new Used<>(dst(json, DST_DEFAULT), null, null, DST_SOURCE));
    }

    static DstSetting dst(ObjectMapper json, String value) {
        var s = parse(json, value, new TypeReference<DstSetting>() {
        }, DST_KEY);
        if (s.rate() == null || s.rate().signum() <= 0 || s.perPeso() == null || s.perPeso().signum() <= 0 || s.ticketPrices() == null
                || s.ticketPrices().isEmpty() || s.ticketPrices().values().stream().anyMatch(p -> p == null || p.signum() <= 0) || s.fund() == null
                || s.expenseAccount() == null || s.payeeSupplierCode() == null) {
            throw new Errors.RuleViolation("SETTING_INVALID", DST_KEY + " needs rate, perPeso, ticketPrices (each above zero), fund, expenseAccount and "
                    + "payeeSupplierCode");
        }
        return s;
    }

    // --- 11.5 LGU shares ---

    /** A share rule: for the product lines (or game codes) listed, the share of the Charity Fund base of each kind of LGU. */
    record LguRule(List<String> productLines, BigDecimal city, BigDecimal municipality, BigDecimal provinceOfMunicipality, BigDecimal provinceOfCity,
            String source) {

        BigDecimal rate(String role) {
            var r = switch (role) {
                case "CITY" -> city;
                case "MUNICIPALITY" -> municipality;
                case "PROVINCE_OF_MUNICIPALITY" -> provinceOfMunicipality;
                default -> provinceOfCity;
            };
            return r == null ? BigDecimal.ZERO : r;
        }
    }

    /** @param base NET_SHARE (the Charity Fund's share after deductions) or GROSS_SHARE (before) */
    record LguSetting(String base, String fund, String expenseAccount, List<LguRule> rules) {
    }

    static final String LGU_SOURCE = "Built-in default: lotto, EO 357 s. 1996 (5% of the Lotto Charity Fund to the LGUs where the tickets are sold: a "
            + "city takes the 5%, a municipality 3% and its province 2%); STL, 2020 STL Revised IRR Sec. 39 as reported by PCSO (10% of the STL "
            + "Charity Fund to the city or municipality and 5% to the province). PCSO to confirm the base, the games and the rates (CL-048)";

    static final String LGU_DEFAULT = """
            {"base":"NET_SHARE","fund":"CHARITY","expenseAccount":"50214030","rules":[
             {"productLines":["LOTTO"],"city":0.05,"municipality":0.03,"provinceOfMunicipality":0.02,"provinceOfCity":0,"source":"EO 357 s. 1996"},
             {"productLines":["STL"],"city":0.10,"municipality":0.10,"provinceOfMunicipality":0.05,"provinceOfCity":0.05,"source":"2020 STL Revised IRR Sec. 39"}]}""";

    static Used<LguSetting> lgu(ConfigLookup config, ObjectMapper json, LocalDate date) {
        return config.effective(LGU_KEY, date).map(v -> new Used<>(lgu(json, v.value()), v.versionId(), v.effectiveFrom(), APPROVED_BASIS))
                .orElseGet(() -> new Used<>(lgu(json, LGU_DEFAULT), null, null, LGU_SOURCE));
    }

    static LguSetting lgu(ObjectMapper json, String value) {
        var s = parse(json, value, new TypeReference<LguSetting>() {
        }, LGU_KEY);
        if (s.fund() == null || s.expenseAccount() == null || s.rules() == null || s.rules().isEmpty()
                || !List.of("NET_SHARE", "GROSS_SHARE").contains(s.base() == null ? "" : s.base())) {
            throw new Errors.RuleViolation("SETTING_INVALID", LGU_KEY + " needs base (NET_SHARE or GROSS_SHARE), fund, expenseAccount and rules");
        }
        for (var r : s.rules()) {
            for (var role : List.of("CITY", "MUNICIPALITY", "PROVINCE_OF_MUNICIPALITY", "PROVINCE_OF_CITY")) {
                if (r.rate(role).signum() < 0 || r.rate(role).compareTo(BigDecimal.ONE) >= 0) {
                    throw new Errors.RuleViolation("SETTING_INVALID", LGU_KEY + ": every share rate is from 0 to below 1");
                }
            }
            if (r.productLines() == null || r.productLines().isEmpty()) {
                throw new Errors.RuleViolation("SETTING_INVALID", LGU_KEY + ": every rule names its productLines");
            }
        }
        return s;
    }

    // --- 11.8 remittance reports ---

    /** @param columns the report's columns in the agency's order, from {@link RemittanceReports#COLUMNS} */
    record Agency(String code, String name, List<String> accounts, List<String> columns, Integer dueDay, String basis) {
    }

    static final String REMITTANCE_SOURCE = "Built-in default agencies: BIR (NIRC Sec. 58, RR 2-98), GSIS (RA 8291 Sec. 6), Pag-IBIG (RA 9679 Sec. 7), "
            + "PhilHealth (RA 11223 Sec. 10), SSS for contract-of-service workers (RA 11199), LGUs, other NGAs and cooperatives/loans; liability "
            + "accounts per the Revised Chart of Accounts for GOCCs (COA Circular 2020-002). PCSO to confirm the agencies and their formats (CL-051)";

    static final String REMITTANCE_DEFAULT = """
            [{"code":"BIR","name":"Bureau of Internal Revenue","accounts":["20201010"],"columns":["tin","payee","dvNo","date","description","amount"],"dueDay":10,"basis":"NIRC Sec. 58; RR 2-98 Sec. 2.58"},
             {"code":"GSIS","name":"Government Service Insurance System","accounts":["20201020"],"columns":["idNo","payee","dvNo","date","description","amount"],"dueDay":10,"basis":"RA 8291 Sec. 6"},
             {"code":"PAGIBIG","name":"Home Development Mutual Fund (Pag-IBIG)","accounts":["20201030"],"columns":["idNo","payee","dvNo","date","description","amount"],"dueDay":15,"basis":"RA 9679 Sec. 7"},
             {"code":"PHILHEALTH","name":"Philippine Health Insurance Corporation","accounts":["20201040"],"columns":["idNo","payee","dvNo","date","description","amount"],"dueDay":15,"basis":"RA 11223 Sec. 10"},
             {"code":"SSS","name":"Social Security System","accounts":["20201110"],"columns":["idNo","payee","dvNo","date","description","amount"],"dueDay":15,"basis":"RA 11199"},
             {"code":"LGU","name":"Local government units","accounts":["20201070"],"columns":["payee","dvNo","date","description","amount"],"dueDay":20,"basis":"RA 7160"},
             {"code":"NGA","name":"Other national government agencies","accounts":["20201050"],"columns":["payee","dvNo","date","description","amount"],"dueDay":10,"basis":"COA Circular 2020-002"},
             {"code":"OTHERS","name":"Cooperatives and employee loans","accounts":["29999990"],"columns":["payee","dvNo","date","description","amount"],"dueDay":15,"basis":"Payroll deduction authorities"}]""";

    static Used<List<Agency>> agencies(ConfigLookup config, ObjectMapper json, LocalDate date) {
        return config.effective(REMITTANCE_KEY, date).map(v -> new Used<>(agencies(json, v.value()), v.versionId(), v.effectiveFrom(), APPROVED_BASIS))
                .orElseGet(() -> new Used<>(agencies(json, REMITTANCE_DEFAULT), null, null, REMITTANCE_SOURCE));
    }

    static List<Agency> agencies(ObjectMapper json, String value) {
        var list = parse(json, value, new TypeReference<List<Agency>>() {
        }, REMITTANCE_KEY);
        for (var a : list) {
            if (a.code() == null || a.name() == null || a.accounts() == null || a.accounts().isEmpty() || a.columns() == null
                    || !RemittanceReports.COLUMNS.containsAll(a.columns())) {
                throw new Errors.RuleViolation("SETTING_INVALID", REMITTANCE_KEY + ": every agency needs code, name, accounts and columns from "
                        + RemittanceReports.COLUMNS);
            }
        }
        return list;
    }

    static <T> T parse(ObjectMapper json, String value, TypeReference<T> type, String key) {
        try {
            return json.readValue(value, type);
        } catch (Exception e) {
            throw new Errors.RuleViolation("SETTING_INVALID", "The " + key + " setting is not valid JSON of the expected shape");
        }
    }
}

/** Checks the accounts payable tax settings when proposed and at approval. */
@org.springframework.stereotype.Component
class TaxSettingsValidator implements ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator {

    private final ObjectMapper json;

    TaxSettingsValidator(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public boolean supports(String key) {
        return List.of(TaxDefaults.FUND_PREFIX_KEY, TaxDefaults.DST_KEY, TaxDefaults.LGU_KEY, TaxDefaults.REMITTANCE_KEY).contains(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        try {
            switch (key) {
                case TaxDefaults.DST_KEY -> TaxDefaults.dst(json, value);
                case TaxDefaults.LGU_KEY -> TaxDefaults.lgu(json, value);
                case TaxDefaults.REMITTANCE_KEY -> TaxDefaults.agencies(json, value);
                default -> {
                    var m = TaxDefaults.parse(json, value, new TypeReference<Map<String, String>>() {
                    }, key);
                    if (m.values().stream().anyMatch(p -> p == null || !p.matches("[A-Z0-9]{1,10}"))) {
                        return List.of("Each fund's prefix is 1 to 10 letters or digits (A-Z, 0-9)");
                    }
                }
            }
            return List.of();
        } catch (Errors.RuleViolation e) {
            return List.of(e.getMessage());
        }
    }
}
