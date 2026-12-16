package ph.gov.pcso.fas.accountsreceivable.internal;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The lottery systems provider's file layouts (TOR 25.1.1, 25.1.2; CL-033, CL-069), increment 181. PCSO has not sent the
 * provider's specification, so this is a DEMO layout built on common practice for batch files between a lottery
 * operator and its back office (header, detail and trailer records; the trailer carries the record count and the
 * control total, as BIR RR 9-2009 and COA's audit of computerized systems expect of batch interfaces). It is labelled
 * "(demo)" everywhere it is shown and is replaced by the provider's approved specification, not by code elsewhere.
 *
 * <p>Two encodings of the same records, UTF-8 (ASCII in practice) without tabs or control characters, lines ending in
 * CR LF or LF:
 * <ul>
 * <li>FIXED: fixed-width text (.txt or .dat), each record exactly its length, values left-aligned and space-padded,
 * numbers right-aligned and zero-padded;</li>
 * <li>CSV: the same fields in the same order, comma-separated (.csv), no header row.</li>
 * </ul>
 * Dates are yyyyMMdd and amounts whole centavos. Record H (one, first): file kind, provider code, business date, file
 * sequence number and creation time. Records D: the data. Record T (one, last): record count and control total.
 * Pure: parsing and conversion to the FAS upload templates only.
 */
final class ProviderFileLayouts {

    static final String LABEL = "(demo) PCSO-LTY-1 lottery provider file layout: replace with the provider's approved specification";
    static final Pattern PROVIDER = Pattern.compile("^[A-Z0-9][A-Z0-9-]{1,9}$");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("uuuuMMdd").withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("uuuuMMddHHmmss").withResolverStyle(ResolverStyle.STRICT);

    private ProviderFileLayouts() {
    }

    enum Type { TEXT, CODE, DATE, CENTAVOS, COUNT, FLAG }

    /**
     * One field of a record. {@code column}: the FAS upload template column it fills (null: used only by the conversion);
     * {@code flags}: for a FLAG, each letter and what it means.
     */
    record Field(String name, int length, Type type, boolean required, String column, String description, Map<String, String> flags) {

        Field(String name, int length, Type type, boolean required, String column, String description) {
            this(name, length, type, required, column, description, Map.of());
        }
    }

    record RecordLayout(String recordType, String name, List<Field> fields) {

        int length() {
            return fields.stream().mapToInt(Field::length).sum();
        }
    }

    /**
     * One kind of provider file: the FAS upload it becomes ({@code importType}), its detail record, and the detail field
     * summed in the trailer's control total.
     */
    record Layout(String kind, String name, String importType, String description, RecordLayout header, RecordLayout detail, RecordLayout trailer,
            String totalField) {
    }

    private static Field f(String name, int length, Type type, boolean required, String column, String description) {
        return new Field(name, length, type, required, column, description);
    }

    private static RecordLayout header() {
        return new RecordLayout("H", "Header (one, first)", List.of(
                f("record_type", 1, Type.TEXT, true, null, "H"),
                f("file_kind", 12, Type.CODE, true, null, "SALES, REMITTANCE or AGENT_MASTER"),
                f("provider_code", 10, Type.CODE, true, null, "The provider's code, 2 to 10 letters, digits or '-'"),
                f("business_date", 8, Type.DATE, true, null, "Business date the file covers (yyyyMMdd), not later than today"),
                f("file_seq", 6, Type.COUNT, true, null, "File sequence number per provider and kind, from 1, zero-padded; never reused"),
                f("created_at", 14, Type.TEXT, true, null, "When the provider created the file (yyyyMMddHHmmss)")));
    }

    private static RecordLayout trailer() {
        return new RecordLayout("T", "Trailer (one, last)", List.of(
                f("record_type", 1, Type.TEXT, true, null, "T"),
                f("record_count", 9, Type.COUNT, true, null, "Number of D records, zero-padded"),
                f("control_total", 17, Type.CENTAVOS, true, null, "Sum of the control field of the D records in centavos, zero-padded")));
    }

    static final List<Layout> LAYOUTS = List.of(
            new Layout("SALES", "Sales, drawn and advance", "SALES",
                    "One record per agency, game, sales date and draw: drawn sales (draw on the sales date) and advance sales (a later draw)",
                    header(), new RecordLayout("D", "Sales record", List.of(
                            f("record_type", 1, Type.TEXT, true, null, "D"),
                            f("business_date", 8, Type.DATE, true, "business_date", "Sales date; equal to the header's business date"),
                            f("draw_date", 8, Type.DATE, true, "draw_date", "Draw the sales are for"),
                            new Field("sales_type", 1, Type.FLAG, true, "sales_type", "D drawn (draw on the sales date), A advance (a later draw)",
                                    Map.of("D", "DRAWN", "A", "ADVANCE")),
                            f("game_code", 10, Type.CODE, true, "game_code", "FAS game code"),
                            f("agency_code", 15, Type.CODE, true, "agency_code", "Agency code in the agent master file"),
                            f("gross_sales", 15, Type.CENTAVOS, true, "gross_sales", "Gross sales in centavos"),
                            f("deductions", 15, Type.CENTAVOS, false, "deductions", "The agent's deductions in centavos (e.g. commission)"),
                            f("net_due", 15, Type.CENTAVOS, false, "net_due", "Net due from the agent in centavos: gross less deductions"))),
                    trailer(), "gross_sales"),
            new Layout("REMITTANCE", "Remittances (e-payment / ONCOLL)", "REMITTANCE",
                    "One record per remittance the depository bank received for an agency",
                    header(), new RecordLayout("D", "Remittance record", List.of(
                            f("record_type", 1, Type.TEXT, true, null, "D"),
                            f("remittance_date", 8, Type.DATE, true, "remittance_date", "Date the bank received it; not after the header's business date"),
                            f("bank_account_code", 15, Type.CODE, true, "bank_account_code", "FAS code of the collecting bank account"),
                            f("bank_ref", 30, Type.TEXT, true, "bank_ref", "The bank's unique reference"),
                            f("agency_code", 15, Type.CODE, true, "agency_code", "Agency code"),
                            f("payment_mode", 10, Type.CODE, true, "payment_mode", "ONCOLL, EPAY or another mode of payment"),
                            f("amount", 15, Type.CENTAVOS, true, "amount", "Amount in centavos"),
                            f("sales_date_to", 8, Type.DATE, false, "sales_date_to", "Last sales date the remittance covers (blank: none)"),
                            f("branch_code", 10, Type.CODE, false, "branch_code", "Branch as the bank reports it"),
                            f("agency_name", 40, Type.TEXT, false, "agency_name", "Agency name as the bank reports it"))),
                    trailer(), "amount"),
            new Layout("AGENT_MASTER", "Agent master file", "AGENT_MASTER",
                    "One record per agency added, changed, deactivated or reactivated, with the date it takes effect",
                    header(), new RecordLayout("D", "Agent record", List.of(
                            f("record_type", 1, Type.TEXT, true, null, "D"),
                            new Field("action", 1, Type.FLAG, true, null,
                                    "A add (a new agency), C change, D deactivate, R reactivate (an agency on file)",
                                    Map.of("A", "ADD", "C", "CHANGE", "D", "DEACTIVATE", "R", "REACTIVATE")),
                            f("agency_code", 15, Type.CODE, true, "agency_code", "Agency code"),
                            f("agency_name", 60, Type.TEXT, true, "agency_name", "Agency name"),
                            f("branch_code", 10, Type.CODE, true, "branch_code", "FAS office code of the agent's branch"),
                            f("agent_type", 15, Type.CODE, true, "agent_type", "e.g. INDIVIDUAL, CORPORATION"),
                            f("bond_type", 6, Type.CODE, false, "bond_type", "CASH or SURETY"),
                            f("bond_amount", 15, Type.CENTAVOS, false, "bond_amount", "Bond amount in centavos"),
                            f("bond_expiry", 8, Type.DATE, false, "bond_expiry", "Surety bond expiry"),
                            f("agreement_expiry", 8, Type.DATE, false, "agreement_expiry", "Agency agreement expiry"),
                            f("effective_date", 8, Type.DATE, false, "effective_date", "Date the change takes effect (blank: on approval); not in the past"),
                            f("email", 60, Type.TEXT, false, "email", "Email"),
                            f("contact_no", 20, Type.TEXT, false, "contact_no", "Contact number"),
                            f("address", 100, Type.TEXT, false, "address", "Address"))),
                    trailer(), "bond_amount"));

    static Layout layout(String kind) {
        return LAYOUTS.stream().filter(l -> l.kind().equalsIgnoreCase(kind == null ? "" : kind.trim())).findFirst().orElse(null);
    }

    /** A provider file read: its header, the rows in the FAS template's columns, and (for the master file) each row's action. */
    record Parsed(Layout layout, String encoding, String providerCode, LocalDate businessDate, int fileSeq, LocalDateTime createdAt,
            List<Map<String, String>> rows, List<String> actions, int recordCount, BigDecimal controlTotal, List<String> errors) {
    }

    /** Reads the file; any error (listed with its line) means the whole file is refused. */
    static Parsed parse(String fileName, byte[] content, LocalDate today) {
        var errors = new ArrayList<String>();
        var lower = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        String encoding = lower.endsWith(".csv") ? "CSV" : lower.endsWith(".txt") || lower.endsWith(".dat") ? "FIXED" : null;
        if (encoding == null) {
            return failed(null, List.of("Upload the provider's file as .txt or .dat (fixed width) or .csv (comma-separated)"));
        }
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(content)).toString();
        } catch (CharacterCodingException e) {
            return failed(encoding, List.of("The file is not UTF-8 text"));
        }
        if (text.startsWith("﻿")) {
            text = text.substring(1);
        }
        var lines = new ArrayList<>(List.of(text.split("\r?\n", -1)));
        while (!lines.isEmpty() && lines.getLast().isEmpty()) {
            lines.removeLast();
        }
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).chars().anyMatch(c -> c < 0x20 || c == 0x7F)) {
                errors.add("Line " + (i + 1) + ": tabs and control characters are not allowed");
            }
        }
        if (lines.size() < 2) {
            errors.add("The file needs a header (H) and a trailer (T) record");
        }
        if (!errors.isEmpty()) {
            return failed(encoding, errors);
        }
        var headerValues = fields(header(), lines.getFirst(), encoding, 1, errors);
        if (headerValues == null || !"H".equals(headerValues.get("record_type"))) {
            errors.add("Line 1: the first record must be the header (H)");
            return failed(encoding, errors);
        }
        var layout = layout(headerValues.get("file_kind"));
        if (layout == null) {
            errors.add("Line 1: unknown file kind \"" + headerValues.get("file_kind") + "\"; SALES, REMITTANCE or AGENT_MASTER");
            return failed(encoding, errors);
        }
        var provider = headerValues.get("provider_code").toUpperCase(Locale.ROOT);
        if (!PROVIDER.matcher(provider).matches()) {
            errors.add("Line 1: provider code: 2 to 10 letters, digits or '-'");
        }
        var businessDate = date(headerValues.get("business_date"), "Line 1: business date", true, errors);
        if (businessDate != null && businessDate.isAfter(today)) {
            errors.add("Line 1: the business date " + businessDate + " is in the future");
        }
        var seq = count(headerValues.get("file_seq"), "Line 1: file sequence number", errors);
        if (seq != null && seq < 1) {
            errors.add("Line 1: the file sequence number starts at 1");
        }
        LocalDateTime created = null;
        try {
            created = LocalDateTime.parse(headerValues.get("created_at"), STAMP);
        } catch (DateTimeParseException e) {
            errors.add("Line 1: creation time must be yyyyMMddHHmmss");
        }
        var trailerValues = fields(trailer(), lines.getLast(), encoding, lines.size(), errors);
        if (trailerValues == null || !"T".equals(trailerValues.get("record_type"))) {
            errors.add("Line " + lines.size() + ": the last record must be the trailer (T)");
            return failed(encoding, errors);
        }
        var rows = new ArrayList<Map<String, String>>();
        var actions = new ArrayList<String>();
        var total = BigDecimal.ZERO;
        for (int i = 1; i < lines.size() - 1; i++) {
            var line = i + 1;
            var v = fields(layout.detail(), lines.get(i), encoding, line, errors);
            if (v == null) {
                continue;
            }
            if (!"D".equals(v.get("record_type"))) {
                errors.add("Line " + line + ": expected a detail record (D), found \"" + v.get("record_type") + "\"");
                continue;
            }
            var row = new LinkedHashMap<String, String>();
            String action = null;
            for (var field : layout.detail().fields()) {
                var raw = v.get(field.name());
                var where = "Line " + line + ", " + field.name();
                if (raw.isEmpty()) {
                    if (field.required() && !"record_type".equals(field.name())) {
                        errors.add(where + " is required");
                    }
                    if (field.column() != null) {
                        row.put(field.column(), "");
                    }
                    continue;
                }
                String value = switch (field.type()) {
                    case DATE -> {
                        var d = date(raw, where, false, errors);
                        yield d == null ? "" : d.toString();
                    }
                    case CENTAVOS -> {
                        var c = centavos(raw, where, errors);
                        yield c == null ? "" : c.toPlainString();
                    }
                    case FLAG -> {
                        var meaning = field.flags().get(raw.toUpperCase(Locale.ROOT));
                        if (meaning == null) {
                            errors.add(where + ": \"" + raw + "\" is not one of " + String.join(", ", field.flags().keySet().stream().sorted().toList()));
                        }
                        yield meaning == null ? "" : meaning;
                    }
                    case CODE -> raw.toUpperCase(Locale.ROOT);
                    default -> raw;
                };
                if ("action".equals(field.name())) {
                    action = value;
                }
                if (field.column() != null) {
                    row.put(field.column(), value);
                }
            }
            if ("SALES".equals(layout.kind()) && businessDate != null && !row.get("business_date").isEmpty()
                    && !row.get("business_date").equals(businessDate.toString())) {
                errors.add("Line " + line + ": the sales date " + row.get("business_date") + " is not the file's business date " + businessDate);
            }
            if ("REMITTANCE".equals(layout.kind()) && businessDate != null && !row.get("remittance_date").isEmpty()
                    && LocalDate.parse(row.get("remittance_date")).isAfter(businessDate)) {
                errors.add("Line " + line + ": the remittance date is after the file's business date " + businessDate);
            }
            if ("AGENT_MASTER".equals(layout.kind()) && action != null) {
                row.put("status", switch (action) {
                    case "DEACTIVATE" -> "INACTIVE";
                    case "ADD", "REACTIVATE" -> "ACTIVE";
                    default -> ""; // a change keeps the agent's status
                });
            }
            var amount = row.get(layout.totalField());
            if (amount != null && !amount.isEmpty()) {
                total = total.add(new BigDecimal(amount));
            }
            rows.add(row);
            actions.add(action);
        }
        var declaredCount = count(trailerValues.get("record_count"), "Trailer record count", errors);
        var declaredTotal = centavos(trailerValues.get("control_total"), "Trailer control total", errors);
        int detailCount = lines.size() - 2;
        if (declaredCount != null && declaredCount != detailCount) {
            errors.add("The trailer says " + declaredCount + " records but the file has " + detailCount);
        }
        if (declaredTotal != null && errors.isEmpty() && declaredTotal.compareTo(total) != 0) {
            errors.add("The trailer's control total " + declaredTotal.toPlainString() + " is not the sum of " + layout.totalField() + " ("
                    + total.toPlainString() + ")");
        }
        if (detailCount == 0) {
            errors.add("The file has no detail (D) records");
        }
        return new Parsed(layout, encoding, provider, businessDate, seq == null ? 0 : seq, created, rows, actions, detailCount, total, errors);
    }

    private static Parsed failed(String encoding, List<String> errors) {
        return new Parsed(null, encoding, null, null, 0, null, List.of(), List.of(), 0, BigDecimal.ZERO, errors);
    }

    /** The record's fields by name (trimmed), or null when its length or field count is wrong. */
    private static Map<String, String> fields(RecordLayout layout, String line, String encoding, int lineNo, List<String> errors) {
        var out = new LinkedHashMap<String, String>();
        if ("FIXED".equals(encoding)) {
            // trailing spaces that an editor or a transfer dropped are restored; a record too long is an error
            if (line.length() < layout.length() && line.startsWith(layout.recordType())) {
                line = line + " ".repeat(layout.length() - line.length());
            }
            // the record type decides the layout; a wrong length is reported for the record it claims to be
            if (line.length() != layout.length()) {
                if (!line.isEmpty() && line.substring(0, 1).equals(layout.recordType())) {
                    errors.add("Line " + lineNo + ": a " + layout.recordType() + " record is " + layout.length() + " characters long, this one "
                            + line.length());
                    return null;
                }
                out.put("record_type", line.isEmpty() ? "" : line.substring(0, 1));
                return out;
            }
            int at = 0;
            for (var field : layout.fields()) {
                out.put(field.name(), line.substring(at, at + field.length()).trim());
                at += field.length();
            }
            return out;
        }
        var parts = line.split(",", -1);
        if (parts.length != layout.fields().size()) {
            if (parts.length > 0 && parts[0].trim().equals(layout.recordType())) {
                errors.add("Line " + lineNo + ": a " + layout.recordType() + " record has " + layout.fields().size() + " fields, this one "
                        + parts.length);
                return null;
            }
            out.put("record_type", parts.length == 0 ? "" : parts[0].trim());
            return out;
        }
        for (int i = 0; i < parts.length; i++) {
            var field = layout.fields().get(i);
            var value = parts[i].trim();
            if (value.length() > field.length()) {
                errors.add("Line " + lineNo + ", " + field.name() + ": at most " + field.length() + " characters");
            }
            out.put(field.name(), value);
        }
        return out;
    }

    private static LocalDate date(String raw, String where, boolean required, List<String> errors) {
        if (raw == null || raw.isEmpty()) {
            if (required) {
                errors.add(where + " is required");
            }
            return null;
        }
        try {
            return LocalDate.parse(raw, DATE);
        } catch (DateTimeParseException e) {
            errors.add(where + ": \"" + raw + "\" is not a date (yyyyMMdd)");
            return null;
        }
    }

    private static Integer count(String raw, String where, List<String> errors) {
        if (raw == null || !raw.matches("\\d{1,9}")) {
            errors.add(where + " must be digits");
            return null;
        }
        return Integer.parseInt(raw);
    }

    /** Whole centavos to pesos. */
    private static BigDecimal centavos(String raw, String where, List<String> errors) {
        if (raw == null || !raw.matches("\\d{1,17}")) {
            errors.add(where + ": whole centavos, digits only");
            return null;
        }
        return new BigDecimal(raw).movePointLeft(2).setScale(2);
    }

    // --- writing (samples and the layout download) ---

    /** A record in the encoding: fixed width (padded, numbers zero-filled) or comma-separated. */
    static String record(RecordLayout layout, Map<String, String> values, String encoding) {
        var sb = new StringBuilder();
        for (var field : layout.fields()) {
            var v = values.getOrDefault(field.name(), "");
            if ("CSV".equals(encoding)) {
                if (!sb.isEmpty()) {
                    sb.append(',');
                }
                sb.append(v);
                continue;
            }
            var numeric = field.type() == Type.CENTAVOS || field.type() == Type.COUNT;
            if (v.length() > field.length()) {
                v = v.substring(0, field.length());
            }
            sb.append(numeric && !v.isEmpty() ? "0".repeat(field.length() - v.length()) + v : v + " ".repeat(field.length() - v.length()));
        }
        return sb.toString();
    }

    /** Demo rows per kind (synthetic agencies and amounts), in the detail record's field names. */
    static List<Map<String, String>> sampleDetails(Layout layout, LocalDate day) {
        var d = day.format(DATE);
        var next = day.plusDays(2).format(DATE);
        return switch (layout.kind()) {
            case "SALES" -> List.of(
                    Map.of("record_type", "D", "business_date", d, "draw_date", d, "sales_type", "D", "game_code", "LOTTO642", "agency_code",
                            "AG-0101", "gross_sales", "1250000", "deductions", "125000", "net_due", "1125000"),
                    Map.of("record_type", "D", "business_date", d, "draw_date", next, "sales_type", "A", "game_code", "LOTTO642", "agency_code",
                            "AG-0101", "gross_sales", "180000", "deductions", "18000", "net_due", "162000"));
            case "REMITTANCE" -> List.of(
                    Map.of("record_type", "D", "remittance_date", d, "bank_account_code", "LBP-COLL-01", "bank_ref", "ONC" + d + "0001",
                            "agency_code", "AG-0101", "payment_mode", "ONCOLL", "amount", "1125000", "sales_date_to", d, "branch_code", "",
                            "agency_name", "Demo Agency One"));
            default -> List.of(
                    Map.ofEntries(Map.entry("record_type", "D"), Map.entry("action", "A"), Map.entry("agency_code", "AG-0199"),
                            Map.entry("agency_name", "Demo Agency New (demo)"), Map.entry("branch_code", "BR-NCR"), Map.entry("agent_type", "INDIVIDUAL"),
                            Map.entry("bond_type", "SURETY"), Map.entry("bond_amount", "5000000"), Map.entry("bond_expiry", day.plusYears(1).format(DATE)),
                            Map.entry("agreement_expiry", day.plusYears(2).format(DATE)), Map.entry("effective_date", ""),
                            Map.entry("email", "agent0199@example.test"), Map.entry("contact_no", "0917-000-0199"), Map.entry("address", "Demo address")),
                    Map.ofEntries(Map.entry("record_type", "D"), Map.entry("action", "D"), Map.entry("agency_code", "AG-0101"),
                            Map.entry("agency_name", "Demo Agency One"), Map.entry("branch_code", "BR-NCR"), Map.entry("agent_type", "INDIVIDUAL"),
                            Map.entry("bond_type", ""), Map.entry("bond_amount", ""), Map.entry("bond_expiry", ""), Map.entry("agreement_expiry", ""),
                            Map.entry("effective_date", day.plusDays(7).format(DATE)), Map.entry("email", ""), Map.entry("contact_no", ""),
                            Map.entry("address", "")));
        };
    }

    /** A complete sample file of the kind in the encoding, with a correct trailer. */
    static String sample(Layout layout, String encoding, LocalDate day) {
        var details = sampleDetails(layout, day);
        var total = details.stream().map(m -> m.getOrDefault(layout.totalField(), "")).filter(s -> !s.isEmpty()).mapToLong(Long::parseLong).sum();
        var sb = new StringBuilder();
        sb.append(record(layout.header(), Map.of("record_type", "H", "file_kind", layout.kind(), "provider_code", "LTY-DEMO", "business_date",
                day.format(DATE), "file_seq", "1", "created_at", day.atTime(23, 30).format(STAMP)), encoding)).append("\r\n");
        for (var d : details) {
            sb.append(record(layout.detail(), d, encoding)).append("\r\n");
        }
        sb.append(record(layout.trailer(), Map.of("record_type", "T", "record_count", Integer.toString(details.size()), "control_total",
                Long.toString(total)), encoding)).append("\r\n");
        return sb.toString();
    }
}
