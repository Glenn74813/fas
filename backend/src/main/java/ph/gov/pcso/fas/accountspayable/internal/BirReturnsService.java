package ph.gov.pcso.fas.accountspayable.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

/**
 * BIR withholding tax returns and reports (TOR 11.7), from the taxes withheld on approved vouchers (same rule as BIR
 * Form 2307: voucher date, approved, paid or awaiting cancellation):
 * <ul>
 * <li>monthly: 0619-E (expanded) and 0619-F (final) for the first two months of a quarter, and 1600-VT/PT (VAT and
 * percentage tax withheld on government money payments, every month); due the 10th of the following month
 * (RR 2-98 Sec. 2.58(A)(2) as amended by RR 11-2018; NIRC Sec. 114(C));</li>
 * <li>quarterly: 1601-EQ and 1601-FQ, less the 0619 remittances of the quarter, with the Quarterly Alphalist of Payees
 * (QAP); due the last day of the month after the quarter;</li>
 * <li>annual: 1604-E with the alphalist of payees, due 1 March (RR 11-2018 Sec. 2.83.3).</li>
 * </ul>
 * The section of each tax (EXPANDED, FINAL, BUSINESS) and its ATC come from the tax table in force. Payees' TINs are
 * masked on screen unless the user holds ap:tax:confidential; alphalist files need it and each download is logged.
 */
@Service
class BirReturnsService {

    static final String CONFIDENTIAL = "ap:tax:confidential";
    private static final String STATUSES = "('APPROVED', 'PAID', 'CANCEL_PENDING')";

    private final JdbcClient jdbc;
    private final ConfigLookup config;
    private final ObjectMapper json;
    private final AccessGuard access;
    private final AuditTrail audit;

    BirReturnsService(JdbcClient jdbc, ConfigLookup config, ObjectMapper json, AccessGuard access, AuditTrail audit) {
        this.jdbc = jdbc;
        this.config = config;
        this.json = json;
        this.access = access;
        this.audit = audit;
    }

    /** One ATC on a return: the income payments (tax base), the rate and the tax withheld, per month of the period. */
    record AtcRow(String atc, String description, BigDecimal rate, BigDecimal base, BigDecimal tax, Map<Integer, BigDecimal> taxByMonth) {
    }

    /**
     * @param form         e.g. 0619-E, 1601-EQ, 1600-VT/PT, 1604-E
     * @param remitted     taxes already remitted in the period on the monthly forms (quarterly returns)
     * @param stillDue     tax withheld less remitted
     */
    record Return(String form, String title, String period, LocalDate from, LocalDate to, LocalDate dueDate, List<AtcRow> rows, BigDecimal totalBase,
            BigDecimal totalTax, BigDecimal remitted, BigDecimal stillDue, String withholdingAgent, String tin, String rdo, List<String> notes) {
    }

    /** A line of an alphalist: one payee and ATC. */
    record AlphalistRow(int seq, String tin, String branch, String payee, boolean individual, String atc, BigDecimal rate, BigDecimal base, BigDecimal tax) {
    }

    record Alphalist(String form, String period, List<AlphalistRow> rows, BigDecimal totalBase, BigDecimal totalTax, boolean tinsMasked) {
    }

    /** A return of the year with its period, due date and the tax on it. */
    record Filing(String form, String period, LocalDate dueDate, BigDecimal tax, String kind, int year, Integer quarter, Integer month) {
    }

    private record Tx(long supplierId, String code, int month, BigDecimal base, BigDecimal tax, String description) {
    }

    private List<Tx> taxes(LocalDate from, LocalDate to) {
        return jdbc.sql("""
                SELECT dv.supplier_id, t.tax_code, MONTH(dv.dv_date), SUM(t.base_amount), SUM(t.amount), MIN(t.description)
                FROM ap.dv_tax t JOIN ap.disbursement_voucher dv ON dv.id = t.dv_id
                WHERE dv.dv_date BETWEEN :from AND :to AND dv.status IN %s AND t.amount > 0
                GROUP BY dv.supplier_id, t.tax_code, MONTH(dv.dv_date)""".formatted(STATUSES)).param("from", from).param("to", to)
                .query((rs, n) -> new Tx(rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getBigDecimal(4), rs.getBigDecimal(5), rs.getString(6))).list();
    }

    /** Section of each kind: E expanded, F final, B business taxes (VAT and percentage tax withheld). */
    private static String section(String kind) {
        return switch (kind) {
            case "E" -> "EXPANDED";
            case "F" -> "FINAL";
            case "B" -> "BUSINESS";
            default -> throw new Errors.RuleViolation("INVALID_KIND", "The kind is E (expanded), F (final) or B (VAT and percentage tax)");
        };
    }

    private List<AtcRow> rows(List<Tx> txs, String kind, LocalDate asOf) {
        var table = new HashMap<String, WithholdingTaxes.Entry>();
        TaxDefaults.withholding(config, json, asOf).value().forEach(e -> table.put(e.code(), e));
        var section = section(kind);
        var byAtc = new TreeMap<String, Object[]>();
        for (var t : txs) {
            var e = table.get(t.code());
            var s = e == null ? "EXPANDED" : e.sectionOrDefault();
            if (!s.equals(section)) {
                continue;
            }
            var atc = e == null ? t.code() : e.atcOrCode();
            var a = byAtc.computeIfAbsent(atc, k -> new Object[] {e == null ? t.description() : e.name(), e == null ? null : e.rate(), BigDecimal.ZERO,
                    BigDecimal.ZERO, new TreeMap<Integer, BigDecimal>()});
            a[2] = ((BigDecimal) a[2]).add(t.base());
            a[3] = ((BigDecimal) a[3]).add(t.tax());
            @SuppressWarnings("unchecked")
            var m = (TreeMap<Integer, BigDecimal>) a[4];
            m.merge(t.month(), t.tax(), BigDecimal::add);
        }
        var out = new ArrayList<AtcRow>();
        byAtc.forEach((atc, a) -> {
            @SuppressWarnings("unchecked")
            var m = (Map<Integer, BigDecimal>) a[4];
            out.add(new AtcRow(atc, (String) a[0], (BigDecimal) a[1], scale((BigDecimal) a[2]), scale((BigDecimal) a[3]), m));
        });
        return out;
    }

    private Return assemble(String form, String title, String period, LocalDate from, LocalDate to, LocalDate due, List<AtcRow> rows, BigDecimal remitted,
            List<String> notes) {
        var base = scale(rows.stream().map(AtcRow::base).reduce(BigDecimal.ZERO, BigDecimal::add));
        var tax = scale(rows.stream().map(AtcRow::tax).reduce(BigDecimal.ZERO, BigDecimal::add));
        var agent = config.effective(Bir2307Service.AGENT_KEY, to).map(v -> Bir2307Service.parseAgent(v.value(), json)).orElse(null);
        if (agent == null) {
            notes.add("Approve " + Bir2307Service.AGENT_KEY + " (PCSO's TIN, registered name, address and RDO) for the return's header");
        }
        if (TaxDefaults.withholding(config, json, to).isDefault()) {
            notes.add("Sections and ATCs are from the built-in BIR table; PCSO has not approved its own " + VoucherService.TAX_KEY);
        }
        return new Return(form, title, period, from, to, due, rows, base, tax, scale(remitted), scale(tax.subtract(remitted)),
                agent == null ? null : agent.name(), agent == null ? null : Bir2307Service.tin(agent.tin()), agent == null ? null : agent.rdo(), notes);
    }

    /** 0619-E / 0619-F (or 1600-VT/PT for kind B) for a month. */
    @Transactional(readOnly = true)
    public Return monthly(int year, int month, String kind) {
        access.require(VoucherService.READ);
        var ym = yearMonth(year, month);
        var rows = rows(taxes(ym.atDay(1), ym.atEndOfMonth()), kind, ym.atEndOfMonth());
        var notes = new ArrayList<String>();
        var form = switch (kind) {
            case "E" -> "0619-E";
            case "F" -> "0619-F";
            default -> "1600-VT/PT";
        };
        if (!"B".equals(kind) && month % 3 == 0) {
            notes.add("No " + form + " is filed for the third month of a quarter: its tax is remitted with the quarterly return (1601-" + kind + "Q)");
        }
        return assemble(form, switch (kind) {
            case "E" -> "Monthly Remittance Form of Creditable Income Taxes Withheld (Expanded)";
            case "F" -> "Monthly Remittance Form of Final Income Taxes Withheld";
            default -> "Monthly Remittance Return of VAT and Other Percentage Taxes Withheld";
        }, ym.toString(), ym.atDay(1), ym.atEndOfMonth(), ym.plusMonths(1).atDay(10), rows, BigDecimal.ZERO, notes);
    }

    /** 1601-EQ / 1601-FQ for a quarter, less the 0619 remittances of its first two months. */
    @Transactional(readOnly = true)
    public Return quarterly(int year, int quarter, String kind) {
        access.require(VoucherService.READ);
        if ("B".equals(kind)) {
            throw new Errors.RuleViolation("INVALID_KIND", "VAT and percentage tax withheld are remitted monthly on BIR Form 1600-VT/PT");
        }
        var q = Bir2307Service.quarter(year, quarter);
        var rows = rows(taxes(q[0], q[1]), kind, q[1]);
        var first = q[0].getMonthValue();
        var remitted = rows.stream().map(r -> r.taxByMonth().getOrDefault(first, BigDecimal.ZERO).add(r.taxByMonth().getOrDefault(first + 1, BigDecimal.ZERO)))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        var notes = new ArrayList<String>();
        notes.add("Remittances are the taxes withheld in the quarter's first two months, as computed for 0619-" + kind + "; match them with the "
                + "remittances actually paid before filing");
        var due = YearMonth.from(q[1]).plusMonths(1).atEndOfMonth();
        return assemble("1601-" + kind + "Q", "E".equals(kind) ? "Quarterly Remittance Return of Creditable Income Taxes Withheld (Expanded)"
                : "Quarterly Remittance Return of Final Income Taxes Withheld", year + "-Q" + quarter, q[0], q[1], due, rows, remitted, notes);
    }

    /** 1604-E: the year's expanded withholding by ATC, with the alphalist of payees. */
    @Transactional(readOnly = true)
    public Return annual(int year) {
        access.require(VoucherService.READ);
        var from = LocalDate.of(year, 1, 1);
        var to = LocalDate.of(year, 12, 31);
        var rows = rows(taxes(from, to), "E", to);
        return assemble("1604-E", "Annual Information Return of Creditable Income Taxes Withheld (Expanded)/Income Payments Exempt from Withholding Tax",
                String.valueOf(year), from, to, LocalDate.of(year + 1, 3, 1), rows, BigDecimal.ZERO, new ArrayList<>(List.of(
                        "Attach the alphalist of payees (Alphalist tab) for the year; payees with an approved exemption are listed under Tax exemptions")));
    }

    /** Alphalist of payees for a quarter (QAP, with 1601-EQ/FQ) or, without a quarter, the year (with 1604-E). */
    @Transactional(readOnly = true)
    public Alphalist alphalist(int year, Integer quarter, String kind) {
        access.require(VoucherService.READ);
        return alphalist(year, quarter, kind, access.can(CONFIDENTIAL, AccessGuard.Scope.ANY));
    }

    private Alphalist alphalist(int year, Integer quarter, String kind, boolean unmasked) {
        LocalDate[] p = quarter == null ? new LocalDate[] {LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31)} : Bir2307Service.quarter(year, quarter);
        var table = new HashMap<String, WithholdingTaxes.Entry>();
        TaxDefaults.withholding(config, json, p[1]).value().forEach(e -> table.put(e.code(), e));
        var section = section(kind);
        var sums = new TreeMap<String, Object[]>();
        var payees = new HashMap<Long, Object[]>();
        jdbc.sql("SELECT s.id, s.tin, s.name, s.supplier_type FROM sup.supplier s WHERE s.id IN (SELECT DISTINCT dv.supplier_id FROM ap.disbursement_voucher dv "
                + "WHERE dv.dv_date BETWEEN :from AND :to)").param("from", p[0]).param("to", p[1]).query((rs, n) -> {
                    payees.put(rs.getLong(1), new Object[] {rs.getString(2), rs.getString(3), rs.getString(4)});
                    return Boolean.TRUE;
                }).list();
        for (var t : taxes(p[0], p[1])) {
            var e = table.get(t.code());
            if (!(e == null ? "EXPANDED" : e.sectionOrDefault()).equals(section)) {
                continue;
            }
            var atc = e == null ? t.code() : e.atcOrCode();
            var py = payees.get(t.supplierId());
            var key = py[1] + "\u0000" + t.supplierId() + "\u0000" + atc;
            var a = sums.computeIfAbsent(key, k -> new Object[] {py, atc, e == null ? null : e.rate(), BigDecimal.ZERO, BigDecimal.ZERO});
            a[3] = ((BigDecimal) a[3]).add(t.base());
            a[4] = ((BigDecimal) a[4]).add(t.tax());
        }
        var rows = new ArrayList<AlphalistRow>();
        for (var a : sums.values()) {
            var py = (Object[]) a[0];
            var digits = py[0] == null ? "" : ((String) py[0]).replaceAll("\\D", "");
            var tin = digits.length() >= 9 ? digits.substring(0, 9) : digits;
            var branch = digits.length() > 9 ? digits.substring(9) : "0000";
            var type = (String) py[2];
            rows.add(new AlphalistRow(rows.size() + 1, unmasked ? tin : mask(tin), branch, (String) py[1], "INDIVIDUAL".equals(type) || "SOLE_PROPRIETOR".equals(type),
                    (String) a[1], (BigDecimal) a[2], scale((BigDecimal) a[3]), scale((BigDecimal) a[4])));
        }
        var form = quarter == null ? "1604-E" : "1601-" + kind + "Q";
        return new Alphalist(form, quarter == null ? String.valueOf(year) : year + "-Q" + quarter, rows,
                scale(rows.stream().map(AlphalistRow::base).reduce(BigDecimal.ZERO, BigDecimal::add)),
                scale(rows.stream().map(AlphalistRow::tax).reduce(BigDecimal.ZERO, BigDecimal::add)), !unmasked);
    }

    record File(String name, String contentType, byte[] content) {
    }

    /**
     * The alphalist as a file: DAT in the BIR Alphalist Data Entry and Validation Module layout (header H, details D,
     * control C; comma-separated, names in quotes) for eFPS/eBIRForms attachment, or CSV. Needs ap:tax:confidential;
     * each download is logged.
     */
    @Transactional
    public File alphalistFile(int year, Integer quarter, String kind, String format) {
        access.require(VoucherService.READ);
        access.require(CONFIDENTIAL);
        var a = alphalist(year, quarter, kind, true);
        var agent = config.effective(Bir2307Service.AGENT_KEY, LocalDate.of(year, 12, 31)).map(v -> Bir2307Service.parseAgent(v.value(), json))
                .orElseThrow(() -> new Errors.RuleViolation("WITHHOLDING_AGENT_NOT_SET", "Approve " + Bir2307Service.AGENT_KEY + " first: the file's header carries PCSO's TIN"));
        var agentTin = agent.tin().replaceAll("\\D", "");
        var tin9 = agentTin.substring(0, 9);
        var branch = agentTin.length() > 9 ? agentTin.substring(9) : "0000";
        var form = a.form().replace("-", "");
        var sb = new StringBuilder();
        String name;
        if ("csv".equalsIgnoreCase(format)) {
            sb.append("Seq,TIN,Branch,Payee,ATC,Rate,Income payment,Tax withheld\r\n");
            for (var r : a.rows()) {
                sb.append(r.seq()).append(',').append(r.tin()).append(',').append(r.branch()).append(",\"").append(r.payee().replace("\"", "\"\"")).append("\",")
                        .append(r.atc()).append(',').append(r.rate() == null ? "" : r.rate().multiply(BigDecimal.valueOf(100)).stripTrailingZeros().toPlainString())
                        .append(',').append(r.base().toPlainString()).append(',').append(r.tax().toPlainString()).append("\r\n");
            }
            name = form + "-" + a.period() + ".csv";
        } else {
            sb.append(alphalistDat(form, tin9, branch, agent.name(), agent.rdo(), year, quarter, a.rows(), a.totalBase(), a.totalTax()));
            name = alphalistDatName(form, tin9, branch, year, quarter);
        }
        audit.record(AuditEntry.of(VoucherService.MODULE, "bir-returns", "ALPHALIST_DOWNLOADED").object("Alphalist", a.form() + " " + a.period())
                .severity(AuditEntry.Severity.MEDIUM).after(Map.of("payees", String.valueOf(a.rows().size()), "format", name)).build());
        return new File(name, "csv".equalsIgnoreCase(format) ? "text/csv" : "text/plain", sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** The year's returns with their due dates and amounts (TOR 11.7): the BIR calendar of the withholding agent. */
    @Transactional(readOnly = true)
    public List<Filing> calendar(int year) {
        access.require(VoucherService.READ);
        var out = new ArrayList<Filing>();
        for (int m = 1; m <= 12; m++) {
            for (var kind : List.of("E", "F")) {
                if (m % 3 != 0) {
                    var r = monthly(year, m, kind);
                    out.add(new Filing(r.form(), r.period(), r.dueDate(), r.totalTax(), kind, year, null, m));
                }
            }
            var b = monthly(year, m, "B");
            out.add(new Filing(b.form(), b.period(), b.dueDate(), b.totalTax(), "B", year, null, m));
            var dst = jdbc.sql("SELECT amount, due_date FROM ap.tax_computation WHERE kind = 'DST' AND period_month = :m AND status <> 'REJECTED'")
                    .param("m", LocalDate.of(year, m, 1)).query((rs, n) -> new Object[] {rs.getBigDecimal(1), rs.getObject(2, LocalDate.class)}).optional();
            var ym = YearMonth.of(year, m);
            out.add(new Filing("2000", ym.toString(), dst.map(x -> (LocalDate) x[1]).orElse(ym.atEndOfMonth().plusDays(5)),
                    dst.map(x -> scale((BigDecimal) x[0])).orElse(null), "DST", year, null, m));
            if (m % 3 == 0) {
                for (var kind : List.of("E", "F")) {
                    var q = quarterly(year, m / 3, kind);
                    out.add(new Filing(q.form(), q.period(), q.dueDate(), q.totalTax(), kind, year, m / 3, null));
                }
            }
        }
        var a = annual(year);
        out.add(new Filing(a.form(), a.period(), a.dueDate(), a.totalTax(), "E", year, null, null));
        out.sort(java.util.Comparator.comparing(Filing::dueDate).thenComparing(Filing::form));
        return out;
    }

    /**
     * The alphalist DAT in the BIR Alphalist Data Entry and Validation Module layout (RMC 7-2021 Annex A, module v7.0;
     * checked 2026-12-12, Increment 150). Comma-delimited, one record per line (CRLF), names in double quotes without
     * commas or quotes, upper case, cut to the module's widths (registered name 50, last/first/middle 30); rates
     * {@code 9(2).99} and amounts with two decimals, no thousands separators.
     * <ul>
     * <li>1601-EQ (QAP): {@code HQAP,H1601EQ,TIN,BRANCH,"NAME",MM/YYYY,RDO}; {@code D1,1601EQ,SEQ,TIN,BRANCH,"REGISTERED NAME","LAST","FIRST",
     * "MIDDLE",MM/YYYY,ATC,RATE,INCOME PAYMENT,TAX WITHHELD}; {@code C1,1601EQ,TIN,BRANCH,MM/YYYY,TOTAL INCOME,TOTAL TAX}.</li>
     * <li>1601-FQ (QAP): the same header and control; in {@code D1} the sequence comes after the return period:
     * {@code D1,1601FQ,TIN,BRANCH,"REGISTERED NAME","LAST","FIRST","MIDDLE",MM/YYYY,SEQ,ATC,RATE,INCOME PAYMENT,TAX WITHHELD}.</li>
     * <li>1604-E (annual): {@code H1604E,TIN,BRANCH,12/31/YYYY}; {@code D3,1604E,TIN,BRANCH,12/31/YYYY,SEQ,PAYEE TIN,PAYEE BRANCH,
     * "REGISTERED NAME","LAST","FIRST","MIDDLE",ATC,INCOME PAYMENT,RATE,TAX WITHHELD} (rate after the income payment);
     * {@code C3,1604E,TIN,BRANCH,12/YYYY,TOTAL TAX} (the annex prints MM/YYYY in the control record).</li>
     * </ul>
     * A corporation's name goes in the registered name, an individual's in last/first/middle ("LAST, FIRST MIDDLE"
     * splits at the comma; otherwise the whole name is the last name).
     *
     * @param form 1601EQ, 1601FQ or 1604E
     */
    static String alphalistDat(String form, String tin9, String branch, String agentName, String rdo, int year, Integer quarter, List<AlphalistRow> rows,
            BigDecimal totalBase, BigDecimal totalTax) {
        var sb = new StringBuilder();
        if ("1604E".equals(form)) {
            var asOf = "12/31/" + year;
            sb.append("H1604E,").append(tin9).append(',').append(branch).append(',').append(asOf).append("\r\n");
            for (var r : rows) {
                sb.append("D3,1604E,").append(tin9).append(',').append(branch).append(',').append(asOf).append(',').append(r.seq()).append(',')
                        .append(r.tin()).append(',').append(r.branch()).append(',').append(names(r)).append(',').append(r.atc()).append(',')
                        .append(r.base().toPlainString()).append(',').append(rate(r.rate())).append(',').append(r.tax().toPlainString()).append("\r\n");
            }
            sb.append("C3,1604E,").append(tin9).append(',').append(branch).append(",12/").append(year).append(',').append(totalTax.toPlainString())
                    .append("\r\n");
            return sb.toString();
        }
        var period = String.format("%02d/%d", quarter * 3, year);
        sb.append("HQAP,H").append(form).append(',').append(tin9).append(',').append(branch).append(",\"").append(dat(agentName, 50)).append("\",")
                .append(period).append(',').append(rdo == null ? "" : rdo).append("\r\n");
        for (var r : rows) {
            sb.append("D1,").append(form).append(',');
            if ("1601FQ".equals(form)) {
                sb.append(r.tin()).append(',').append(r.branch()).append(',').append(names(r)).append(',').append(period).append(',').append(r.seq());
            } else {
                sb.append(r.seq()).append(',').append(r.tin()).append(',').append(r.branch()).append(',').append(names(r)).append(',').append(period);
            }
            sb.append(',').append(r.atc()).append(',').append(rate(r.rate())).append(',').append(r.base().toPlainString()).append(',')
                    .append(r.tax().toPlainString()).append("\r\n");
        }
        sb.append("C1,").append(form).append(',').append(tin9).append(',').append(branch).append(',').append(period).append(',')
                .append(totalBase.toPlainString()).append(',').append(totalTax.toPlainString()).append("\r\n");
        return sb.toString();
    }

    /** The DAT's file name (RMC 7-2021 Annex B): TIN, branch, MMYYYY (quarter's last month) or MMDDYYYY (1604-E), form. */
    static String alphalistDatName(String form, String tin9, String branch, int year, Integer quarter) {
        return tin9 + branch + ("1604E".equals(form) ? "1231" + year : String.format("%02d", quarter * 3) + year) + form + ".DAT";
    }

    private static String names(AlphalistRow r) {
        if (!r.individual()) {
            return "\"" + dat(r.payee(), 50) + "\",\"\",\"\",\"\"";
        }
        var full = r.payee() == null ? "" : r.payee();
        var comma = full.indexOf(',');
        var last = comma > 0 ? full.substring(0, comma) : full;
        var rest = comma > 0 ? full.substring(comma + 1).trim() : "";
        return "\"\",\"" + dat(last, 30) + "\",\"" + dat(rest, 30) + "\",\"\"";
    }

    private static String rate(BigDecimal rate) {
        return rate == null ? "0.00" : rate.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String dat(String s, int width) {
        var t = dat(s).trim();
        return t.length() > width ? t.substring(0, width).trim() : t;
    }

    static String mask(String tin) {
        if (tin == null || tin.length() < 4) {
            return tin;
        }
        return "*".repeat(tin.length() - 3) + tin.substring(tin.length() - 3);
    }

    private static String dat(String s) {
        return s == null ? "" : s.replace("\"", "").replace(",", " ").toUpperCase();
    }

    private static YearMonth yearMonth(int year, int month) {
        if (year < 2000 || year > 2200 || month < 1 || month > 12) {
            throw new Errors.RuleViolation("INVALID_MONTH", "Give the year and a month from 1 to 12");
        }
        return YearMonth.of(year, month);
    }

    private static BigDecimal scale(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }
}
