package ph.gov.pcso.fas.accountspayable.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

/**
 * Remittance reports for agencies (TOR 11.8): for a month, what was withheld or deducted for an agency, i.e. the credits
 * posted to its liability accounts (Due to BIR, GSIS, Pag-IBIG, PhilHealth, SSS, LGUs, NGAs, other payables), each with
 * its payee and voucher, in the agency's columns from the approved {@code ap.remittance-agencies} (or the built-in
 * default set); with what was remitted (debits) and the balance still to remit. TINs and member numbers are masked
 * unless the user holds ap:tax:confidential; the file download needs it and is logged.
 */
@Service
class RemittanceReports {

    /** The columns an agency's format may use, in any order. */
    static final List<String> COLUMNS = List.of("tin", "idNo", "payee", "dvNo", "journalNo", "date", "description", "fund", "amount");

    private final JdbcClient jdbc;
    private final ConfigLookup config;
    private final ObjectMapper json;
    private final AccessGuard access;
    private final AuditTrail audit;

    RemittanceReports(JdbcClient jdbc, ConfigLookup config, ObjectMapper json, AccessGuard access, AuditTrail audit) {
        this.jdbc = jdbc;
        this.config = config;
        this.json = json;
        this.access = access;
        this.audit = audit;
    }

    record AgencyView(String code, String name, List<String> accounts, List<String> columns, Integer dueDay, String basis, boolean legalDefault,
            String settingBasis) {
    }

    record Row(Map<String, String> values, BigDecimal amount) {
    }

    record Report(String agency, String agencyName, String month, List<String> columns, List<Row> rows, BigDecimal withheld, BigDecimal remitted,
            BigDecimal openingBalance, BigDecimal closingBalance, LocalDate dueDate, String basis, boolean masked, List<String> notes) {
    }

    @Transactional(readOnly = true)
    public List<AgencyView> agencies(LocalDate date) {
        access.require(VoucherService.READ);
        var used = TaxDefaults.agencies(config, json, date);
        return used.value().stream().map(a -> new AgencyView(a.code(), a.name(), a.accounts(), a.columns(), a.dueDay(), a.basis(), used.isDefault(),
                used.basis())).toList();
    }

    @Transactional(readOnly = true)
    public Report report(String agency, String month) {
        access.require(VoucherService.READ);
        return report(agency, YearMonth.parse(month), access.can(BirReturnsService.CONFIDENTIAL, AccessGuard.Scope.ANY));
    }

    private Report report(String code, YearMonth month, boolean unmasked) {
        var used = TaxDefaults.agencies(config, json, month.atEndOfMonth());
        var a = used.value().stream().filter(x -> x.code().equals(code)).findFirst()
                .orElseThrow(() -> new Errors.NotFound("Agency " + code));
        var from = month.atDay(1);
        var to = month.atEndOfMonth();
        var accounts = String.join(",", a.accounts().stream().map(x -> "'" + x.replace("'", "") + "'").toList());
        var rows = jdbc.sql("""
                SELECT j.posting_date, j.journal_no, l.description, l.fund_code, l.credit, l.subledger_type, l.subledger_ref,
                       dv.dv_no, s.tin, COALESCE(s.name, dv.payee_name)
                FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account ac ON ac.id = l.account_id
                LEFT JOIN acct.posting_link pl ON pl.journal_id = j.id AND pl.source_type = 'DISBURSEMENT_VOUCHER'
                LEFT JOIN ap.disbursement_voucher dv ON dv.dv_no = pl.source_ref
                LEFT JOIN sup.supplier s ON s.id = dv.supplier_id
                WHERE ac.code IN (%s) AND l.credit > 0 AND j.status = 'POSTED' AND j.journal_type <> 'REVERSAL' AND j.posting_date BETWEEN :from AND :to
                ORDER BY j.posting_date, j.journal_no, l.line_no""".formatted(accounts)).param("from", from).param("to", to).query((rs, n) -> {
                    var tin = rs.getString(9) == null ? "" : rs.getString(9).replaceAll("\\D", "");
                    var id = rs.getString(7) == null || "SUPPLIER".equals(rs.getString(6)) ? "" : rs.getString(7);
                    var payee = rs.getString(10) != null ? rs.getString(10) : id;
                    var values = new java.util.LinkedHashMap<String, String>();
                    values.put("tin", unmasked ? Bir2307Service.tin(tin) : BirReturnsService.mask(tin));
                    values.put("idNo", unmasked ? id : BirReturnsService.mask(id));
                    values.put("payee", payee == null ? "" : payee);
                    values.put("dvNo", rs.getString(8) == null ? "" : rs.getString(8));
                    values.put("journalNo", rs.getString(2) == null ? "" : rs.getString(2));
                    values.put("date", rs.getObject(1, LocalDate.class).toString());
                    values.put("description", rs.getString(3) == null ? "" : rs.getString(3));
                    values.put("fund", rs.getString(4));
                    var amount = rs.getBigDecimal(5).setScale(2, RoundingMode.HALF_UP);
                    values.put("amount", amount.toPlainString());
                    return new Row(values, amount);
                }).list();
        var withheld = rows.stream().map(Row::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        var remitted = sum(accounts, "CASE WHEN j.status = 'POSTED' AND j.journal_type <> 'REVERSAL' THEN l.debit ELSE 0 END", from, to);
        var opening = sum(accounts, "l.credit - l.debit", LocalDate.of(2000, 1, 1), from.minusDays(1));
        var notes = new ArrayList<String>();
        if (used.isDefault()) {
            notes.add("Columns and accounts are the built-in default for " + a.name() + "; PCSO has not approved its own " + TaxDefaults.REMITTANCE_KEY);
        }
        var closing = sum(accounts, "l.credit - l.debit", LocalDate.of(2000, 1, 1), to);
        return new Report(a.code(), a.name(), month.toString(), a.columns(), rows, withheld, remitted, opening, closing,
                a.dueDay() == null ? null : month.plusMonths(1).atDay(Math.min(a.dueDay(), month.plusMonths(1).lengthOfMonth())), a.basis(), !unmasked, notes);
    }

    private BigDecimal sum(String accounts, String expr, LocalDate from, LocalDate to) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(%s), 0) FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account ac ON ac.id = l.account_id
                WHERE ac.code IN (%s) AND j.status IN ('POSTED', 'REVERSED') AND j.posting_date BETWEEN :from AND :to""".formatted(expr, accounts))
                .param("from", from).param("to", to).query(BigDecimal.class).single().setScale(2, RoundingMode.HALF_UP);
    }

    /** The report as a CSV file in the agency's columns, with full TINs and member numbers; needs ap:tax:confidential and is logged. */
    @Transactional
    public BirReturnsService.File file(String agency, String month) {
        access.require(VoucherService.READ);
        access.require(BirReturnsService.CONFIDENTIAL);
        var r = report(agency, YearMonth.parse(month), true);
        var sb = new StringBuilder(String.join(",", r.columns())).append("\r\n");
        for (var row : r.rows()) {
            sb.append(String.join(",", r.columns().stream().map(c -> {
                var v = row.values().getOrDefault(c, "");
                return v.contains(",") || v.contains("\"") ? "\"" + v.replace("\"", "\"\"") + "\"" : v;
            }).toList())).append("\r\n");
        }
        audit.record(AuditEntry.of(VoucherService.MODULE, "remittance", "REMITTANCE_REPORT_DOWNLOADED").object("RemittanceReport", agency + " " + month)
                .severity(AuditEntry.Severity.MEDIUM).after(Map.of("rows", String.valueOf(r.rows().size()))).build());
        return new BirReturnsService.File("remittance-" + agency + "-" + month + ".csv", "text/csv", sb.toString().getBytes(StandardCharsets.UTF_8));
    }
}
