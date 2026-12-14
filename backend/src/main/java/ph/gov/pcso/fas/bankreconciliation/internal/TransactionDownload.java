package ph.gov.pcso.fas.bankreconciliation.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.ConfigPlaceholders;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/**
 * Download of bank transactions for several bank accounts at once in PCSO's required format (TOR 18.3). The format is
 * the approved setting {@value #KEY}: the delimiter, the date format, whether a title line is written, and the columns
 * in order. Until PCSO's format is approved the built-in FAS layout is used, and the Settings screen offers a
 * placeholder of PCSO's format to propose. Each download is audited (who, which accounts, the period, the lines).
 */
@Service
class TransactionDownload {

    static final String KEY = "brec.download-format";

    /** The fields a column may take. Account numbers leave the system only as their last four digits. */
    static final Map<String, String> FIELDS = fields();

    private static Map<String, String> fields() {
        var m = new LinkedHashMap<String, String>();
        m.put("BANK_ACCOUNT_CODE", "FAS bank account code");
        m.put("BANK_NAME", "Bank");
        m.put("ACCOUNT_NAME", "Account name");
        m.put("ACCOUNT_NO_LAST4", "Last four digits of the account number");
        m.put("FUND", "Fund");
        m.put("CURRENCY", "Currency");
        m.put("TXN_DATE", "Transaction date");
        m.put("BANK_REF", "Bank reference");
        m.put("DESCRIPTION", "Narration");
        m.put("CHECK_NO", "Check or reference number");
        m.put("DEBIT", "Debit (withdrawal)");
        m.put("CREDIT", "Credit (deposit)");
        m.put("SIGNED_AMOUNT", "Amount, credits positive and debits negative");
        m.put("BALANCE", "Running balance per bank");
        m.put("MATCH_STATUS", "Matched or unmatched");
        m.put("MATCHED_TO", "What the line was matched to");
        return java.util.Collections.unmodifiableMap(m);
    }

    record Column(String field, String title) {
    }

    record Format(String name, String delimiter, String dateFormat, Boolean header, List<Column> columns) {
    }

    /** The format in use and where it comes from: APPROVED (PCSO's setting) or BUILT_IN. */
    record FormatInUse(String source, Format format, Map<String, String> fields) {
    }

    record DownloadInput(List<UUID> bankAccountIds, LocalDate from, LocalDate to) {
    }

    /** The built-in FAS layout, used until PCSO's format is approved. */
    static final Format BUILT_IN = new Format("FAS bank transactions (built-in layout)", ",", "yyyy-MM-dd", true, List.of(
            new Column("BANK_ACCOUNT_CODE", "Bank account"), new Column("FUND", "Fund"), new Column("CURRENCY", "Currency"),
            new Column("TXN_DATE", "Date"), new Column("BANK_REF", "Bank reference"), new Column("DESCRIPTION", "Description"),
            new Column("CHECK_NO", "Check / reference no."), new Column("DEBIT", "Debit"), new Column("CREDIT", "Credit"),
            new Column("BALANCE", "Balance"), new Column("MATCH_STATUS", "Status"), new Column("MATCHED_TO", "Matched to")));

    private final JdbcClient jdbc;
    private final BankAccountDirectory banks;
    private final ConfigLookup config;
    private final ObjectMapper json;
    private final AccessGuard access;
    private final BusinessClock clock;
    private final AuditTrail audit;

    TransactionDownload(JdbcClient jdbc, BankAccountDirectory banks, ConfigLookup config, ObjectMapper json, AccessGuard access, BusinessClock clock,
            AuditTrail audit) {
        this.jdbc = jdbc;
        this.banks = banks;
        this.config = config;
        this.json = json;
        this.access = access;
        this.clock = clock;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public FormatInUse format() {
        access.requireAny(ReconService.READ);
        return inUse();
    }

    private FormatInUse inUse() {
        return config.effective(KEY, clock.today()).map(v -> new FormatInUse("APPROVED", parse(v.value(), json), FIELDS))
                .orElse(new FormatInUse("BUILT_IN", BUILT_IN, FIELDS));
    }

    /** A file of the accounts' statement lines dated in the period, account by account in date order. */
    @Transactional
    public byte[] download(DownloadInput in) {
        access.requireAny(ReconService.READ);
        if (in == null || in.bankAccountIds() == null || in.bankAccountIds().isEmpty()) {
            throw new Errors.RuleViolation("ACCOUNTS_REQUIRED", "Choose the bank accounts");
        }
        var to = in.to() == null ? clock.today() : in.to();
        var from = in.from() == null ? to : in.from();
        if (from.isAfter(to)) {
            throw new Errors.RuleViolation("PERIOD", "The period starts after it ends");
        }
        if (from.plusYears(1).isBefore(to)) {
            throw new Errors.RuleViolation("PERIOD", "Download at most a year at a time");
        }
        var use = inUse();
        var f = use.format();
        var dates = DateTimeFormatter.ofPattern(f.dateFormat());
        var d = f.delimiter();
        var out = new StringBuilder();
        if (!Boolean.FALSE.equals(f.header())) {
            out.append(String.join(d, f.columns().stream().map(c -> cell(c.title(), d)).toList())).append("\r\n");
        }
        int lines = 0;
        var codes = new ArrayList<String>();
        for (var id : in.bankAccountIds()) {
            var bank = banks.find(id).orElseThrow(() -> new Errors.NotFound("Bank account"));
            access.requireRecord(ReconService.READ, bank.orgUnitId(), bank.fundCode(), "Bank account"); // every account named must be the user's (Inc 164)
            codes.add(bank.code());
            var rows = jdbc.sql("""
                    SELECT txn_date, bank_ref, description, reference, debit, credit, balance, status, match_kind, match_note
                    FROM brec.statement_line WHERE bank_account_id = :b AND txn_date BETWEEN :f AND :t ORDER BY txn_date, id""")
                    .param("b", bank.id()).param("f", from).param("t", to).query((rs, n) -> {
                        var m = new LinkedHashMap<String, String>();
                        m.put("BANK_ACCOUNT_CODE", bank.code());
                        m.put("BANK_NAME", bank.bankName());
                        m.put("ACCOUNT_NAME", bank.accountName());
                        var no = bank.accountNumber() == null ? "" : bank.accountNumber().replaceAll("\\D", "");
                        m.put("ACCOUNT_NO_LAST4", no.length() <= 4 ? no : no.substring(no.length() - 4));
                        m.put("FUND", bank.fundCode());
                        m.put("CURRENCY", bank.currency() == null ? "PHP" : bank.currency());
                        m.put("TXN_DATE", rs.getObject(1, LocalDate.class).format(dates));
                        m.put("BANK_REF", rs.getString(2));
                        m.put("DESCRIPTION", rs.getString(3));
                        m.put("CHECK_NO", rs.getString(4));
                        var debit = rs.getBigDecimal(5);
                        var credit = rs.getBigDecimal(6);
                        m.put("DEBIT", debit.signum() == 0 ? "" : plain(debit));
                        m.put("CREDIT", credit.signum() == 0 ? "" : plain(credit));
                        m.put("SIGNED_AMOUNT", plain(credit.subtract(debit)));
                        m.put("BALANCE", rs.getBigDecimal(7) == null ? "" : plain(rs.getBigDecimal(7)));
                        m.put("MATCH_STATUS", "MATCHED".equals(rs.getString(8)) ? "Matched" : "Unmatched");
                        var kind = rs.getString(9);
                        var note = rs.getString(10);
                        m.put("MATCHED_TO", kind == null ? "" : switch (kind) {
                            case "CHECK" -> "Check";
                            case "DEPOSIT" -> "Deposit";
                            default -> "Booked";
                        } + (note == null ? "" : ": " + note));
                        return m;
                    }).list();
            for (var r : rows) {
                out.append(String.join(d, f.columns().stream().map(c -> cell(r.get(c.field()), d)).toList())).append("\r\n");
            }
            lines += rows.size();
        }
        var joined = String.join(",", codes);
        audit.record(AuditEntry.of("bankreconciliation", "download", "BANK_TRANSACTIONS_DOWNLOADED").object("BankTransactions", from + ".." + to)
                .transactionRef(joined.length() <= 100 ? joined : joined.substring(0, 97) + "...")
                .after(Map.of("accounts", String.join(",", codes), "from", from.toString(), "to", to.toString(), "lines", Integer.toString(lines),
                        "format", use.source() + ": " + f.name()))
                .build());
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }

    static Format parse(String text, ObjectMapper json) {
        try {
            return json.readValue(text, Format.class);
        } catch (Exception e) {
            throw new IllegalStateException("The approved download format is not valid", e);
        }
    }

    /** Problems with a proposed format, in words. */
    static List<String> problems(String text, ObjectMapper json) {
        var out = new ArrayList<String>();
        Format f;
        try {
            f = json.readValue(text, Format.class);
        } catch (Exception e) {
            return List.of("The format is not valid JSON of a download format (name, delimiter, dateFormat, header, columns)");
        }
        if (f.name() == null || f.name().isBlank()) {
            out.add("Name the format");
        }
        if (f.delimiter() == null || f.delimiter().isEmpty() || f.delimiter().length() > 2) {
            out.add("The delimiter is one or two characters (e.g. a comma, a pipe or a tab)");
        }
        try {
            DateTimeFormatter.ofPattern(f.dateFormat() == null ? "" : f.dateFormat()).format(LocalDate.of(2026, 12, 31));
            if (f.dateFormat() == null || f.dateFormat().isBlank()) {
                out.add("Give the date format (e.g. MM/dd/yyyy)");
            }
        } catch (IllegalArgumentException e) {
            out.add("The date format " + f.dateFormat() + " is not valid");
        }
        if (f.columns() == null || f.columns().isEmpty()) {
            out.add("List the columns");
        } else {
            for (var c : f.columns()) {
                if (c == null || !FIELDS.containsKey(c.field())) {
                    out.add("Unknown field " + (c == null ? "" : c.field()) + " (one of " + String.join(", ", FIELDS.keySet()) + ")");
                }
            }
            if (f.columns().stream().noneMatch(c -> c != null && "TXN_DATE".equals(c.field()))) {
                out.add("The format needs the transaction date");
            }
            if (f.columns().stream().noneMatch(c -> c != null && List.of("DEBIT", "CREDIT", "SIGNED_AMOUNT").contains(c.field()))) {
                out.add("The format needs the amounts (debit and credit, or the signed amount)");
            }
        }
        return out;
    }

    private static String plain(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String cell(String v, String delimiter) {
        var c = Csv.cell(v);
        // a cell holding a non-comma delimiter is quoted too
        return !",".equals(delimiter) && v != null && v.contains(delimiter) && !c.startsWith("\"") ? "\"" + c.replace("\"", "\"\"") + "\"" : c;
    }
}

/** Checks a proposed {@value TransactionDownload#KEY} when it is proposed and again at approval. */
@Component
class DownloadFormatValidator implements ConfigValueValidator {

    private final ObjectMapper json;

    DownloadFormatValidator(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public boolean supports(String key) {
        return TransactionDownload.KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        return TransactionDownload.problems(value, json);
    }
}

/** Placeholders for the bank reconciliation settings PCSO has not decided (TOR 18.3; CL-062). None is in force. */
@Component
class BankReconPlaceholders implements ConfigPlaceholders {

    static final String PCSO_FORMAT = """
            {"name":"PCSO bank transactions (PLACEHOLDER — for PCSO to confirm)","delimiter":",","dateFormat":"MM/dd/yyyy","header":true,\
            "columns":[{"field":"FUND","title":"FUND"},{"field":"BANK_NAME","title":"BANK"},{"field":"ACCOUNT_NO_LAST4","title":"ACCT NO (LAST 4)"},\
            {"field":"TXN_DATE","title":"TRANS DATE"},{"field":"BANK_REF","title":"BANK REF NO"},{"field":"CHECK_NO","title":"CHECK NO"},\
            {"field":"DESCRIPTION","title":"PARTICULARS"},{"field":"DEBIT","title":"WITHDRAWAL"},{"field":"CREDIT","title":"DEPOSIT"},\
            {"field":"BALANCE","title":"BALANCE"},{"field":"MATCH_STATUS","title":"RECON STATUS"}]}""";

    @Override
    public Map<String, Placeholder> placeholders() {
        return Map.of(TransactionDownload.KEY, new Placeholder(PCSO_FORMAT,
                "PLACEHOLDER — for PCSO to confirm (TOR 18.3, CL-062): the columns, titles, order, date format and delimiter of the bank transactions "
                        + "file PCSO requires. Until a format is approved the built-in FAS layout is used."));
    }
}
