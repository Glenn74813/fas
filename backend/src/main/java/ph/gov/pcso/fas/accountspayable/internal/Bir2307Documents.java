package ph.gov.pcso.fas.accountspayable.internal;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.DocumentDataSource;
import ph.gov.pcso.fas.documents.DocumentFormat;
import ph.gov.pcso.fas.shared.error.Errors;

/**
 * BIR Form 2307 as a printed document, so its layout is PCSO's approved template (Document templates) rather than
 * built into the screens. One certificate per payee and quarter: the reference is {@code <supplier ID>:<year>-Q<quarter>},
 * so each quarter's certificate has its own original and reprints. The figures come from {@link Bir2307Service}.
 */
@Component
class Bir2307Documents implements DocumentDataSource {

    static final String TYPE = "BIR_2307";
    static final String FINAL_TYPE = "BIR_2306";
    /** Lines printed in each part of the form; rows the payee has none for are left blank, as on the paper form. */
    static final int EXPANDED_LINES = 10;
    static final int BUSINESS_LINES = 8;
    static final int FINAL_LINES = 24;

    private final Bir2307Service service;

    Bir2307Documents(Bir2307Service service) {
        this.service = service;
    }

    @Override
    public List<DocumentType> documentTypes() {
        return List.of(new DocumentType(TYPE, "BIR Form 2307 (Certificate of Creditable Tax Withheld at Source)",
                "<supplier ID>:<year>-Q<quarter> for a payee's quarter, or dv:<voucher ID> for one voucher", List.of("fromMonth", "fromDay", "fromYear", "fromYyyy",
                        "toMonth", "toDay", "toYear", "toYyyy", "payeeTin[part]", "payeeTin1", "payeeTin2", "payeeTin3", "payeeBranch", "payeeName", "payeeAddress", "payeeZip", "payeeForeignAddress",
                        "payorTin[part]", "payorTin1", "payorTin2", "payorTin3", "payorBranch", "payorName", "payorAddress", "payorZip",
                        "expanded[description, atc, month1, month2, month3, total, taxWithheld]", "expandedTotal{month1, month2, month3, total, taxWithheld}",
                        "business[description, atc, month1, month2, month3, total, taxWithheld]", "businessTotal{…}", "expandedTotalRow[atc, month1, month2, month3, total, taxWithheld]",
                        "businessTotalRow[atc, month1, month2, month3, total, taxWithheld]", "signatoryName", "signatoryTin",
                        "signatoryTitle", "copyLabel", "printedBy", "printedAt")),
                new DocumentType(FINAL_TYPE, "BIR Form 2306 (Certificate of Final Tax Withheld at Source)",
                        "<supplier ID>:<year>-Q<quarter> for a payee's quarter, or dv:<voucher ID> for one voucher", List.of("fromMonth", "fromDay", "fromYear", "fromYyyy",
                                "toMonth", "toDay", "toYear", "toYyyy", "payeeTin[part]", "payeeTin1", "payeeTin2", "payeeTin3", "payeeBranch", "payeeName", "payeeAddress", "payeeZip", "payeeForeignAddress",
                                "payorTin[part]", "payorTin1", "payorTin2", "payorTin3", "payorBranch", "payorName", "payorAddress", "payorZip",
                                "payeeNameNonIndividual", "payeeNameIndividual", "payorNameNonIndividual", "payorNameIndividual", "payeeIcrNo",
                                "finals[description, atc, total, taxWithheld]", "finalsTotal{total, taxWithheld}", "finalsTotalRow[atc, total, taxWithheld]",
                                "signatoryName", "signatoryTin", "signatoryTitle", "copyLabel", "printedBy", "printedAt")));
    }

    @Override
    public Map<String, Object> data(String documentType, String ref, Map<String, String> params) {
        if (ref.trim().startsWith("dv:")) {
            // the certificate issued with one voucher (TOR 11.6): dv:<voucher ID>
            UUID dv;
            try {
                dv = UUID.fromString(ref.trim().substring(3));
            } catch (RuntimeException e) {
                throw new Errors.NotFound("Certificate " + ref);
            }
            var c = service.voucherCertificate(dv);
            return FINAL_TYPE.equals(documentType) ? finalFields(c) : fields(c);
        }
        var m = ref.trim().split(":");
        var p = m.length == 2 ? m[1].split("-Q") : new String[0];
        UUID supplier;
        int year;
        int quarter;
        try {
            supplier = UUID.fromString(m[0]);
            year = Integer.parseInt(p[0]);
            quarter = Integer.parseInt(p[1]);
        } catch (RuntimeException e) {
            throw new Errors.NotFound("Certificate " + ref);
        }
        var c = service.certificate(supplier, year, quarter);
        return FINAL_TYPE.equals(documentType) ? finalFields(c) : fields(c);
    }

    static Map<String, Object> fields(Bir2307Service.Certificate c) {
        var m = new HashMap<String, Object>();
        period(m, "from", c.periodFrom());
        period(m, "to", c.periodTo());
        party(m, "payee", c.payee());
        party(m, "payor", c.payor());
        m.put("expanded", lines(c.expanded(), EXPANDED_LINES));
        m.put("expandedTotal", row(c.expandedTotal()));
        m.put("business", lines(c.business(), BUSINESS_LINES));
        m.put("businessTotal", row(c.businessTotal()));
        // the totals as one-line lists, printed in the form's own Total rows (the form prints the word "Total")
        m.put("expandedTotalRow", List.of(totalRow(c.expandedTotal())));
        m.put("businessTotalRow", List.of(totalRow(c.businessTotal())));
        m.put("signatoryName", text(c.signatoryName()));
        m.put("signatoryTin", text(c.signatoryTin()));
        m.put("signatoryTitle", text(c.signatoryTitle()));
        return m;
    }

    /** BIR Form 2306: the final taxes withheld from the payee in the quarter (tax table entries with section FINAL). */
    static Map<String, Object> finalFields(Bir2307Service.Certificate c) {
        var m = fields(c);
        m.remove("expanded");
        m.remove("expandedTotal");
        m.remove("business");
        m.remove("businessTotal");
        m.put("finals", lines(c.finals(), FINAL_LINES));
        m.put("payeeIcrNo", "");
        m.put("finalsTotal", row(c.finalsTotal()));
        m.put("finalsTotalRow", List.of(totalRow(c.finalsTotal())));
        m.remove("expandedTotalRow");
        m.remove("businessTotalRow");
        return m;
    }

    private static void period(Map<String, Object> m, String prefix, java.time.LocalDate d) {
        m.put(prefix + "Month", String.format("%02d", d.getMonthValue()));
        m.put(prefix + "Day", String.format("%02d", d.getDayOfMonth()));
        m.put(prefix + "Year", String.format("%02d", d.getYear() % 100));
        m.put(prefix + "Yyyy", String.valueOf(d.getYear())); // the January 2018 (ENCS) forms ask for MM/DD/YYYY
    }

    /** The TIN in the form's boxes: three groups of three digits, then the branch code. */
    private static void party(Map<String, Object> m, String prefix, Bir2307Service.Party p) {
        var digits = p.tin() == null ? "" : p.tin().replaceAll("\\D", "");
        var parts = new ArrayList<Map<String, Object>>();
        for (int i = 0; i < 9; i += 3) {
            parts.add(Map.of("part", digits.length() >= i + 3 ? digits.substring(i, i + 3) : ""));
        }
        m.put(prefix + "Tin", parts);
        for (int i = 0; i < 3; i++) { // each group on its own, for templates that place them on a scanned form
            m.put(prefix + "Tin" + (i + 1), parts.get(i).get("part"));
        }
        m.put(prefix + "Branch", digits.length() > 9 ? digits.substring(9) : "");
        m.put(prefix + "Name", text(p.name()));
        m.put(prefix + "Address", text(p.registeredAddress()));
        m.put(prefix + "Zip", text(p.zip()));
        m.put(prefix + "ForeignAddress", text(p.foreignAddress()));
        // Form 2306 asks for the name of a non-individual and of an individual on separate lines
        m.put(prefix + "NameNonIndividual", p.individual() ? "" : text(p.name()));
        m.put(prefix + "NameIndividual", p.individual() ? text(p.name()) : "");
    }

    private static List<Map<String, Object>> lines(List<Bir2307Service.Row> rows, int printed) {
        var out = new ArrayList<Map<String, Object>>();
        rows.forEach(r -> out.add(row(r)));
        while (out.size() < printed) {
            out.add(Map.of("description", "", "atc", "", "month1", "", "month2", "", "month3", "", "total", "", "taxWithheld", ""));
        }
        return out;
    }

    private static Map<String, Object> row(Bir2307Service.Row r) {
        return Map.of("description", text(r.description()), "atc", text(r.atc()), "month1", amount(r.month1()), "month2", amount(r.month2()),
                "month3", amount(r.month3()), "total", amount(r.total()), "taxWithheld", amount(r.taxWithheld()));
    }

    private static Map<String, Object> totalRow(Bir2307Service.Row r) {
        var m = new HashMap<String, Object>(row(r));
        m.put("description", "");
        return m;
    }

    /** Blank instead of 0.00, as the form is filled by hand. */
    private static String amount(BigDecimal v) {
        return v == null || v.signum() == 0 ? "" : DocumentFormat.amount(v);
    }

    private static String text(String v) {
        return v == null ? "" : v;
    }

    @Override
    public Map<String, Object> sample(String documentType) {
        var z = BigDecimal.ZERO;
        var row = new Bir2307Service.Row("Income payment made by the government to suppliers of goods (sample)", "WC-SAMPLE", new BigDecimal("5600.00"),
                new BigDecimal("3360.00"), z, new BigDecimal("8960.00"), new BigDecimal("80.00"));
        var today = java.time.LocalDate.of(2026, 7, 1);
        var c = new Bir2307Service.Certificate(2026, 3, today, today.plusMonths(3).minusDays(1),
                new Bir2307Service.Party("123-456-789-00000", "Sample Supplies Trading", "123 Sample St., Mandaluyong City", "1550", null),
                new Bir2307Service.Party("000-000-000-00000", "Philippine Charity Sweepstakes Office", "Sun Plaza Building, 571 Shaw Blvd. (corner Princeton St.), Mandaluyong City, Metro Manila", "1552", null),
                List.of(row), row, List.of(), new Bir2307Service.Row("Total", null, z, z, z, z, z), "Sample Signatory", "000-000-000-00000",
                "Chief Accountant (sample)", List.of(), List.of(row), row);
        return FINAL_TYPE.equals(documentType) ? finalFields(c) : fields(c);
    }
}
