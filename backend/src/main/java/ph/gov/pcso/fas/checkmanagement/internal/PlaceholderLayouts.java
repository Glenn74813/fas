package ph.gov.pcso.fas.checkmanagement.internal;

import java.util.List;

/**
 * The placeholder bank file layouts and check stock shipped with FAS (TOR 15.14, 15.15, 15.19), each labelled
 * "Placeholder layout" and documented field by field in docs/technical/bank-file-layouts.md. They are complete
 * specifications FAS can produce and read today; each bank's own specification replaces them through a new version of
 * its bank interface profile (proposed and approved by another person), with no code change. Only the real bank
 * connections and credentials stay outside FAS.
 */
public final class PlaceholderLayouts {

    private PlaceholderLayouts() {
    }

    static final String LABEL = "Placeholder layout";

    /** One placeholder: {@code layout} is the JSON put in a profile (or, for check stock, the text of the stock). */
    public record Placeholder(String code, String kind, String name, String format, String layout, String description) {
    }

    static final String CHECK_STOCK = "Placeholder layout CS-BLK-01: blank check stock 8 x 3 in, E-13B MICR line 3/16 in from the bottom";

    /** The check stock specification (also printed by the CHECK placeholder template). */
    static final String CHECK_STOCK_SPEC = """
            {"label":"Placeholder layout CS-BLK-01: blank check stock with MICR line","paper":"Blank check stock (security paper), 203.2 x 76.2 mm (8 x 3 in)",
             "origin":"top-left corner of the check, before the profile's print offset",
             "fields":[{"field":"bankName","topMm":5,"leftMm":8},{"field":"checkNo","topMm":5,"rightMm":8},
                       {"field":"checkDate","topMm":14,"rightMm":8,"format":"MM/dd/yyyy"},
                       {"field":"payee","topMm":26,"leftMm":40,"widthMm":110},{"field":"amount","topMm":26,"rightMm":8,"widthMm":40},
                       {"field":"amountInWords","topMm":36,"leftMm":20,"widthMm":170},
                       {"field":"signatures","topMm":48,"rightMm":8,"widthMm":120}],
             "micr":{"font":"E-13B (magnetic ink toner)","clearBandMm":15.9,"baselineFromBottomMm":4.8,"rightMarginMm":7.9,"pitchCharsPerInch":8,
                     "order":"check number (on-us symbol each side), BRSTN (transit symbols each side), account number, on-us symbol",
                     "brstn":"setting checks.micr-brstn (per bank account); 000000000 until set"}}""";

    static List<Placeholder> all() {
        return List.of(
                new Placeholder("PP-CSV-01", "POSITIVE_PAY", "Positive pay, CSV", "CSV", BankFileLayouts.DEMO_POSITIVE_PAY,
                        "Header line, one record per issued or voided check (account, check number, issue date, amount, payee, I/V), trailer TOTAL,count,total"),
                new Placeholder("PP-FIX-01", "POSITIVE_PAY", "Positive pay, fixed width", "FIXED", BankFileLayouts.PLACEHOLDER_POSITIVE_PAY_FIXED,
                        "84-character records (account 12, check number 10, date 8, amount in centavos 13, I/V 1, payee 40) and a 25-character trailer"),
                new Placeholder("ST-CSV-01", "STATEMENT", "Bank statement, CSV", "CSV", BankFileLayouts.DEMO_STATEMENT,
                        "One header line; date, bank reference, narration, PCSO's reference, debit, credit, running balance"),
                new Placeholder("ST-940-01", "STATEMENT", "Bank statement, MT940 style", "MT940", BankFileLayouts.PLACEHOLDER_STATEMENT_MT940,
                        "Tagged lines :20: :25: :28C: :60F: (opening) :61: and :86: per transaction, :62F: (closing, checked)"),
                new Placeholder("CS-BLK-01", "CHECK_STOCK", "Blank check stock with MICR line", "CHECK", CHECK_STOCK_SPEC,
                        "8 x 3 in blank stock; field positions in mm; E-13B MICR line in the bottom 5/8 in clear band; printed by the CHECK placeholder template"));
    }
}
