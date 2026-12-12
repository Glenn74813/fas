package ph.gov.pcso.fas.accountspayable.internal;

import static ph.gov.pcso.fas.systemconfiguration.ConfigSchema.*;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchema;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchemaContributor;

/**
 * Forms of the payables and tax settings (Increment 161), checked by ApConfigValidator, TaxSettingsValidator,
 * MatchToleranceValidator, PenaltyRuleValidator and WithholdingConfigValidator.
 */
@Component
class ApConfigSchemas implements ConfigSchemaContributor {

    private static final Field ROUNDING = choice("rounding", "Rounding", "HALF_UP=Half up (0.5 goes up)", "HALF_EVEN=Half even (to the even centavo)");

    @Override
    public List<ConfigSchema> schemas() {
        return List.of(
                new ConfigSchema("ap.budget-exempt-accounts", Group.AP, "Accounts vouchers may charge without a budget line",
                        "Accounts such as advances to officers and employees, which are not charged against an allotment.",
                        "GAM for GCs Vol. I; PCSO budget policy (demo)", "[\"19901040\"]",
                        list("", "Accounts", pick("", "Account", Picker.ACCOUNT).distinct())),
                new ConfigSchema("ap.claim-types", Group.AP, "Kinds of claim and their supporting documents",
                        "Each kind of claim and the documents a voucher of that kind needs before it is submitted. Once a list is approved every voucher "
                                + "names its kind of claim.",
                        "COA Circular 2012-001 (documentary requirements for common government transactions)",
                        "[{\"code\":\"SERVICES\",\"name\":\"Payment for services\",\"documents\":[\"Statement of account\",\"Certificate of service rendered\"]}]",
                        table("", "Kinds of claim",
                                text("code", "Code").req().distinct().pattern("^[A-Z][A-Z0-9_]{0,29}$").help("Capital letters, digits and _"),
                                text("name", "Name").req(),
                                list("documents", "Supporting documents", text("", "Document").maxLength(200))).req()),
                new ConfigSchema("ap.dst", Group.AP, "Documentary stamp tax on retail receipts",
                        "The DST due on each ticket sold: the rate for every peso (or part) of the ticket price, the price per game or product line, "
                                + "when it is due and how it is paid.",
                        "NIRC Sec. 190 as amended by RA 10963 (TRAIN)",
                        "{\"rate\":0.20,\"perPeso\":1.00,\"ticketPrices\":{\"LOTTO\":20,\"DIGIT\":12,\"KENO\":12,\"STL\":10},\"dueDays\":5,\"fund\":\"OPERATING\","
                                + "\"expenseAccount\":\"50215010\",\"payeeSupplierCode\":\"BIR\"}",
                        object(
                                number("rate", "Tax").req().range(0, null).unit("pesos").help("Pesos of tax for every \"per\" amount below"),
                                number("perPeso", "For every").req().range(0, null).unit("pesos"),
                                map("ticketPrices", "Ticket price per game or product line", pick("", "Game or product line", Picker.GAME),
                                        number("", "Price").range(0, null).unit("pesos")).req(),
                                integer("dueDays", "Due within").range(0, 366).unit("days"),
                                pick("fund", "Fund that pays it", Picker.FUND).req(),
                                pick("expenseAccount", "Expense account", Picker.ACCOUNT).req(),
                                pick("payeeSupplierCode", "Paid to", Picker.SUPPLIER).req(),
                                text("basis", "Basis"))),
                new ConfigSchema("ap.dv-fund-prefixes", Group.AP, "Fund prefixes in voucher numbers",
                        "The prefix of each fund in disbursement voucher numbers ({FUNDPREFIX} in the voucher number format).",
                        "COA Circular 2001-004 numbering of DVs; prefixes are PCSO's choice",
                        "{\"CHARITY\":\"CF\",\"PRIZE\":\"PF\",\"OPERATING\":\"OF\"}",
                        map("", "Prefixes", pick("", "Fund", Picker.FUND), text("", "Prefix").pattern("[A-Z0-9]{1,10}"))),
                new ConfigSchema("ap.late-delivery-penalty", Group.AP, "Penalty on late delivery",
                        "Liquidated damages on deliveries made after the delivery date: the rate per day late, the grace days, the cap and the point "
                                + "at which the contract may be rescinded.",
                        "IRR of RA 12009 (New Government Procurement Act) Sec. 71.1.4, formerly RA 9184 IRR Sec. 68: 1/10 of 1% per day; rescission at 10%",
                        "{\"ratePerDay\":0.001,\"graceDays\":0,\"maxRatio\":0.10,\"rescissionRatio\":0.10}",
                        object(
                                number("ratePerDay", "Rate per day late").req().fraction().help("Of the value of the late delivery; 0.001 = 0.1%"),
                                integer("graceDays", "Grace days").range(0, 365).unit("days"),
                                number("maxRatio", "Cap (of the PO total)").req().fraction(),
                                number("rescissionRatio", "Rescission point (of the contract)").fraction())),
                new ConfigSchema("ap.lgu-shares", Group.AP, "LGU shares of the Charity Fund",
                        "The share of the cities, municipalities and provinces where the games are played, by product line.",
                        "EO 357 s. 1996 (lotto); 2020 STL Revised IRR Sec. 39",
                        "{\"base\":\"NET_SHARE\",\"fund\":\"CHARITY\",\"expenseAccount\":\"50214030\",\"rules\":[{\"productLines\":[\"LOTTO\"],\"city\":0.05,"
                                + "\"municipality\":0.03,\"provinceOfMunicipality\":0.02,\"provinceOfCity\":0,\"source\":\"EO 357 s. 1996\"}]}",
                        object(
                                choice("base", "Computed on", "NET_SHARE=Net share", "GROSS_SHARE=Gross share").req(),
                                pick("fund", "Fund", Picker.FUND).req(),
                                pick("expenseAccount", "Expense account", Picker.ACCOUNT).req(),
                                table("rules", "Shares by product line",
                                        list("productLines", "Product lines or games", pick("", "Game", Picker.GAME)).req(),
                                        number("city", "City").fraction(),
                                        number("municipality", "Municipality").fraction(),
                                        number("provinceOfMunicipality", "Province (of a municipality)").fraction(),
                                        number("provinceOfCity", "Province (of a city)").fraction(),
                                        text("source", "Source")).req())),
                new ConfigSchema("ap.match-tolerances", Group.AP, "Three-way match tolerances",
                        "How far an invoice may differ from the purchase order and the inspection report. Leave both price limits empty to require "
                                + "the PO price exactly. Quantities above what was accepted are never tolerated.",
                        "COA Circular 2012-001; PCSO policy (demo values)", "{\"priceAmount\":1.00,\"pricePercent\":5}",
                        object(
                                number("priceAmount", "Price difference per unit").range(0, null).unit("pesos"),
                                number("pricePercent", "Price difference").range(0, 100).unit("percent"),
                                number("totalAmount", "Difference between the stated total and the lines").range(0, null).unit("pesos"))),
                new ConfigSchema("ap.remittance-agencies", Group.AP, "Remittance reports per agency",
                        "The agencies taxes and contributions withheld are remitted to, the liability accounts of each, the columns of its report and "
                                + "the day of the month it is due.",
                        "NIRC Sec. 58; RA 8291; RA 9679; RA 11223; RA 11199",
                        "[{\"code\":\"BIR\",\"name\":\"Bureau of Internal Revenue\",\"accounts\":[\"20201010\"],\"columns\":[\"tin\",\"payee\",\"dvNo\",\"date\","
                                + "\"description\",\"amount\"],\"dueDay\":10,\"basis\":\"NIRC Sec. 58\"}]",
                        table("", "Agencies",
                                text("code", "Code").req().distinct(),
                                text("name", "Name").req(),
                                list("accounts", "Liability accounts", pick("", "Account", Picker.ACCOUNT)).req(),
                                list("columns", "Report columns", choice("", "Column", "tin=TIN", "idNo=ID number", "payee=Payee", "dvNo=Voucher no.",
                                        "journalNo=Journal no.", "date=Date", "description=Description", "fund=Fund", "amount=Amount")).req(),
                                integer("dueDay", "Due on day").range(1, 31),
                                text("basis", "Basis"))),
                new ConfigSchema("ap.withholding-agent", Group.AP, "PCSO as withholding agent (BIR Form 2307)",
                        "PCSO's registered details and the signatory printed on certificates of creditable tax withheld.",
                        "RR 2-98 Sec. 2.58; BIR Form 2307", "{\"tin\":\"000000000000\",\"name\":\"Philippine Charity Sweepstakes Office\",\"address\":\"Mandaluyong City\"}",
                        object(
                                text("tin", "TIN with branch code").req(),
                                text("name", "Registered name").req(),
                                text("address", "Registered address").req(),
                                text("zip", "ZIP code"),
                                text("rdo", "RDO code"),
                                text("signatoryName", "Signatory"),
                                text("signatoryTin", "Signatory's TIN"),
                                text("signatoryTitle", "Signatory's title"))),
                new ConfigSchema("ap.withholding-taxes", Group.AP, "Withholding taxes by supplier tax category",
                        "Each withholding tax: its ATC, rate, base and the supplier tax categories it applies to.",
                        "RR 2-98 as amended (incl. RR 11-2018); NIRC Secs. 57 and 114(C)",
                        "[{\"code\":\"WC158\",\"name\":\"EWT 1% goods (top withholding agent)\",\"rate\":0.01,\"base\":\"EXCL_VAT\",\"vatRate\":0.12,"
                                + "\"rounding\":\"HALF_UP\",\"categories\":[\"GOODS\"]}]",
                        table("", "Taxes",
                                text("code", "Code").req().distinct(),
                                text("name", "Name"),
                                text("atc", "ATC").help("Defaults to the code"),
                                choice("section", "Kind", "EXPANDED=Expanded withholding", "BUSINESS=Business tax withheld", "FINAL=Final withholding"),
                                number("rate", "Rate").req().fraction(),
                                choice("base", "Base", "GROSS=Gross amount", "NET_OF_VAT=Net of VAT", "EXCL_VAT=Excluding VAT").req(),
                                number("vatRate", "VAT rate").fraction().help("Needed when the base is net of or excluding VAT"),
                                ROUNDING.req(),
                                list("categories", "Supplier tax categories", text("", "Category"))
                                        .help("e.g. GOODS, SERVICES, RENTAL, GOODS_IND, PROF_IND, PROF_JUR").req(),
                                list("vatStatuses", "Supplier VAT status (empty: all)", choice("", "Status", "VAT=VAT-registered", "NON_VAT=Non-VAT",
                                        "EXEMPT=VAT-exempt")))));
    }
}
