package ph.gov.pcso.fas.accountspayable.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.suppliers.SupplierDirectory;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/**
 * BIR Form 2307, Certificate of Creditable Tax Withheld at Source, laid out as the template PCSO supplied (BIR Form No.
 * 2307, September 2005 ENCS). One certificate per payee and quarter:
 * <ul>
 * <li>Part I: the payee from the supplier master, and the payor (PCSO as withholding agent) from {@code ap.withholding-agent};</li>
 * <li>Part II: per ATC, the income payments of each month of the quarter, their total and the tax withheld. Taxes whose
 * table entry is marked {@code section: BUSINESS} go under money payments subject to withholding of business tax.</li>
 * </ul>
 * Income payments are the bases of the withholding taxes on vouchers dated in the quarter that were approved (paid or
 * not); cancelled, rejected and draft vouchers do not count. Which date governs (voucher, approval or payment) is to be
 * confirmed by PCSO (CL-084).
 */
@Service
class Bir2307Service {

    static final String AGENT_KEY = "ap.withholding-agent";

    private final JdbcClient jdbc;
    private final SupplierDirectory suppliers;
    private final ConfigLookup config;
    private final ObjectMapper json;
    private final AccessGuard access;

    Bir2307Service(JdbcClient jdbc, SupplierDirectory suppliers, ConfigLookup config, ObjectMapper json, AccessGuard access) {
        this.jdbc = jdbc;
        this.suppliers = suppliers;
        this.config = config;
        this.json = json;
        this.access = access;
    }

    /** PCSO as withholding agent, as registered with BIR, and the authorized signatory of its certificates. */
    record Agent(String tin, String name, String address, String zip, String signatoryName, String signatoryTin, String signatoryTitle, String rdo) {

        Agent(String tin, String name, String address, String zip, String signatoryName, String signatoryTin, String signatoryTitle) {
            this(tin, name, address, zip, signatoryName, signatoryTin, signatoryTitle, null);
        }
    }

    /** A party to the certificate; {@code individual} for a person or sole proprietor (Form 2306 prints their name on its own line). */
    record Party(String tin, String name, String registeredAddress, String zip, String foreignAddress, boolean individual) {

        Party(String tin, String name, String registeredAddress, String zip, String foreignAddress) {
            this(tin, name, registeredAddress, zip, foreignAddress, false);
        }
    }

    record Row(String description, String atc, BigDecimal month1, BigDecimal month2, BigDecimal month3, BigDecimal total, BigDecimal taxWithheld) {
    }

    record Certificate(int year, int quarter, LocalDate periodFrom, LocalDate periodTo, Party payee, Party payor, List<Row> expanded, Row expandedTotal,
            List<Row> business, Row businessTotal, String signatoryName, String signatoryTin, String signatoryTitle, List<String> notes, List<Row> finals,
            Row finalsTotal) {
    }

    record Payee(UUID supplierId, String code, String name, String tin, BigDecimal incomePayments, BigDecimal taxWithheld) {
    }

    private static final String STATUSES = "('APPROVED', 'PAID', 'CANCEL_PENDING')";

    /** Payees with creditable tax (EXPANDED and BUSINESS) withheld in the quarter, for printing their BIR Form 2307. */
    @Transactional(readOnly = true)
    public List<Payee> payees(int year, int quarter) {
        return payees(year, quarter, false);
    }

    /**
     * Payees with tax withheld in the quarter: creditable tax for BIR Form 2307, or final tax (tax table entries with
     * {@code section: FINAL}) for BIR Form 2306 (RMC 5-2021 Annex B item 9).
     */
    @Transactional(readOnly = true)
    public List<Payee> payees(int year, int quarter, boolean finalTax) {
        access.require(VoucherService.READ);
        var q = quarter(year, quarter);
        var table = new HashMap<String, WithholdingTaxes.Entry>();
        TaxDefaults.withholding(config, json, q[1]).value().forEach(e -> table.put(e.code(), e));
        var rows = jdbc.sql("""
                SELECT dv.supplier_id, t.tax_code, SUM(t.base_amount), SUM(t.amount)
                FROM ap.dv_tax t JOIN ap.disbursement_voucher dv ON dv.id = t.dv_id
                WHERE dv.dv_date BETWEEN :from AND :to AND dv.status IN %s
                GROUP BY dv.supplier_id, t.tax_code
                """.formatted(STATUSES)).param("from", q[0]).param("to", q[1])
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getBigDecimal(3), rs.getBigDecimal(4)}).list();
        var sums = new java.util.LinkedHashMap<Long, BigDecimal[]>();
        for (var r : rows) {
            var entry = table.get((String) r[1]);
            var isFinal = entry != null && "FINAL".equals(entry.sectionOrDefault());
            if (isFinal == finalTax) {
                var a = sums.computeIfAbsent((Long) r[0], k -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
                a[0] = a[0].add((BigDecimal) r[2]);
                a[1] = a[1].add((BigDecimal) r[3]);
            }
        }
        var out = new ArrayList<Payee>();
        sums.forEach((id, a) -> {
            var s = suppliers.findAsOf(id, q[1]).orElseThrow(); // TOR 12.8: as registered at the quarter's end
            out.add(new Payee(s.publicId(), s.code(), s.name(), tin(s.tin()), a[0], a[1]));
        });
        out.sort(java.util.Comparator.comparing(Payee::name));
        return out;
    }

    @Transactional(readOnly = true)
    public Certificate certificate(UUID supplierId, int year, int quarter) {
        access.require(VoucherService.READ); // all of the supplier's vouchers of the quarter: head office (one TIN)
        return certificate(supplierId, year, quarter, null);
    }

    /**
     * The certificate of one voucher (TOR 11.6): issued with every voucher that withholds tax, for the income payment
     * of that voucher only, in its month of the quarter. The quarterly certificate above sums all of them.
     */
    @Transactional(readOnly = true)
    public Certificate voucherCertificate(UUID voucherId) {
        access.requireAny(VoucherService.READ);
        var dv = jdbc.sql("""
                SELECT dv.id, s.public_id, dv.dv_date, dv.dv_no, dv.status, dv.org_unit_id, dv.fund_code FROM ap.disbursement_voucher dv
                JOIN sup.supplier s ON s.id = dv.supplier_id
                WHERE dv.public_id = :id""").param("id", voucherId).query((rs, n) -> new Object[] {rs.getLong(1), rs.getObject(2, UUID.class),
                rs.getObject(3, LocalDate.class), rs.getString(4), rs.getString(5), rs.getLong(6), rs.getString(7)}).optional()
                .orElseThrow(() -> new Errors.NotFound("Voucher"));
        access.requireRecord(VoucherService.READ, (Long) dv[5], (String) dv[6], "Voucher"); // one voucher's certificate: its office (Inc 165)
        var date = (LocalDate) dv[2];
        if (!STATUSES.contains("'" + dv[4] + "'")) {
            throw new Errors.RuleViolation("VOUCHER_NOT_APPROVED", "A certificate is issued for an approved voucher");
        }
        var c = certificate((UUID) dv[1], date.getYear(), (date.getMonthValue() - 1) / 3 + 1, (Long) dv[0]);
        var notes = new ArrayList<String>(c.notes());
        notes.add(0, "Certificate for voucher " + dv[3] + " of " + date + " only; the quarterly certificate sums every voucher of the quarter");
        return new Certificate(c.year(), c.quarter(), c.periodFrom(), c.periodTo(), c.payee(), c.payor(), c.expanded(), c.expandedTotal(), c.business(),
                c.businessTotal(), c.signatoryName(), c.signatoryTin(), c.signatoryTitle(), notes, c.finals(), c.finalsTotal());
    }

    private Certificate certificate(UUID supplierId, int year, int quarter, Long voucherId) {
        var q = quarter(year, quarter);
        var supplier = suppliers.findAsOf(supplierId, q[1]).orElseThrow(() -> new Errors.NotFound("Supplier")); // TOR 12.8
        var agent = config.effective(AGENT_KEY, q[1]).map(v -> parseAgent(v.value(), json)).orElseThrow(() -> new Errors.RuleViolation(
                "WITHHOLDING_AGENT_NOT_SET", "Approve " + AGENT_KEY + " (PCSO's TIN, registered name and address as withholding agent) first"));
        var table = new HashMap<String, WithholdingTaxes.Entry>();
        TaxDefaults.withholding(config, json, q[1]).value().forEach(e -> table.put(e.code(), e));
        var notes = new ArrayList<String>();
        // per tax code: [month1, month2, month3, tax]
        var sums = new TreeMap<String, BigDecimal[]>();
        var names = new HashMap<String, String>();
        jdbc.sql("""
                SELECT t.tax_code, MIN(t.description), MONTH(dv.dv_date), SUM(t.base_amount), SUM(t.amount)
                FROM ap.dv_tax t JOIN ap.disbursement_voucher dv ON dv.id = t.dv_id
                WHERE dv.supplier_id = :s AND dv.dv_date BETWEEN :from AND :to AND dv.status IN %s AND (:dv IS NULL OR dv.id = :dv)
                GROUP BY t.tax_code, MONTH(dv.dv_date)
                """.formatted(STATUSES)).param("s", supplier.id()).param("from", q[0]).param("to", q[1]).param("dv", voucherId).query((rs, n) -> {
                    var code = rs.getString(1);
                    names.putIfAbsent(code, rs.getString(2));
                    var a = sums.computeIfAbsent(code, k -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
                    var i = rs.getInt(3) - q[0].getMonthValue();
                    a[i] = a[i].add(rs.getBigDecimal(4));
                    a[3] = a[3].add(rs.getBigDecimal(5));
                    return Boolean.TRUE;
                }).list();
        var expanded = new ArrayList<Row>();
        var business = new ArrayList<Row>();
        var finals = new ArrayList<Row>();
        sums.forEach((code, a) -> {
            var entry = table.get(code);
            if (entry == null) {
                notes.add("Tax code " + code + " is not in the tax table in force at the end of the quarter; it is shown under expanded withholding with "
                        + "the code as its ATC");
            }
            var row = new Row(names.get(code), entry == null ? code : entry.atcOrCode(), scale(a[0]), scale(a[1]), scale(a[2]),
                    scale(a[0].add(a[1]).add(a[2])), scale(a[3]));
            var section = entry == null ? "EXPANDED" : entry.sectionOrDefault();
            (section.equals("FINAL") ? finals : section.equals("BUSINESS") ? business : expanded).add(row);
        });
        if (expanded.isEmpty() && business.isEmpty() && finals.isEmpty()) {
            notes.add("No tax was withheld from this payee in the quarter");
        }
        if (supplier.tin() == null || supplier.tin().isBlank()) {
            notes.add("The payee has no TIN in the supplier master");
        }
        notes.add("ZIP codes and foreign addresses are not kept in the supplier master yet; fill them in by hand if they apply");
        return new Certificate(year, quarter, q[0], q[1],
                new Party(tin(supplier.tin()), supplier.name(), supplier.address(), null, null,
                        "INDIVIDUAL".equals(supplier.supplierType()) || "SOLE_PROPRIETOR".equals(supplier.supplierType())),
                new Party(tin(agent.tin()), agent.name(), agent.address(), agent.zip(), null),
                expanded, total(expanded), business, total(business), agent.signatoryName(), tin(agent.signatoryTin()), agent.signatoryTitle(), notes,
                finals, total(finals));
    }

    private static Row total(List<Row> rows) {
        java.util.function.Function<java.util.function.Function<Row, BigDecimal>, BigDecimal> sum = f -> rows.stream().map(f).reduce(BigDecimal.ZERO,
                BigDecimal::add).setScale(2);
        return new Row("Total", null, sum.apply(Row::month1), sum.apply(Row::month2), sum.apply(Row::month3), sum.apply(Row::total),
                sum.apply(Row::taxWithheld));
    }

    private static BigDecimal scale(BigDecimal v) {
        return v.setScale(2, java.math.RoundingMode.HALF_UP);
    }

    static LocalDate[] quarter(int year, int quarter) {
        if (quarter < 1 || quarter > 4 || year < 2000 || year > 2200) {
            throw new Errors.RuleViolation("INVALID_QUARTER", "Give the year and a quarter from 1 to 4");
        }
        var from = LocalDate.of(year, quarter * 3 - 2, 1);
        return new LocalDate[] {from, from.plusMonths(3).minusDays(1)};
    }

    /** The TIN in its printed groups: 123-456-789-00000 (digits beyond nine are the branch code). */
    static String tin(String raw) {
        if (raw == null) {
            return null;
        }
        var d = raw.replaceAll("\\D", "");
        if (d.length() < 9) {
            return raw;
        }
        var branch = d.substring(9);
        return d.substring(0, 3) + "-" + d.substring(3, 6) + "-" + d.substring(6, 9) + (branch.isEmpty() ? "" : "-" + branch);
    }

    static Agent parseAgent(String value, ObjectMapper json) {
        try {
            var a = json.readValue(value, Agent.class);
            if (a.tin() == null || a.tin().replaceAll("\\D", "").length() < 9 || a.name() == null || a.name().isBlank() || a.address() == null
                    || a.address().isBlank()) {
                throw new IllegalArgumentException("The withholding agent needs its TIN (9 digits and branch code), registered name and address");
            }
            return a;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("Give a JSON object {\"tin\", \"name\", \"address\", \"zip\", \"signatoryName\", \"signatoryTin\", "
                    + "\"signatoryTitle\"}");
        }
    }
}

/** Checks the withholding agent and the withholding tax table when proposed and at approval. */
@Component
class WithholdingConfigValidator implements ConfigValueValidator {

    private final ObjectMapper json;

    WithholdingConfigValidator(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public boolean supports(String key) {
        return Bir2307Service.AGENT_KEY.equals(key) || VoucherService.TAX_KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        try {
            if (Bir2307Service.AGENT_KEY.equals(key)) {
                Bir2307Service.parseAgent(value, json);
            } else {
                WithholdingTaxes.parse(value, json);
            }
            return List.of();
        } catch (IllegalArgumentException e) {
            return List.of(e.getMessage());
        } catch (Errors.RuleViolation e) {
            return List.of(e.getMessage());
        }
    }
}
