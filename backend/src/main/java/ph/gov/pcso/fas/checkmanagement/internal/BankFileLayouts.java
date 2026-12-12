package ph.gov.pcso.fas.checkmanagement.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The bank file layouts of a bank interface profile (TOR 15.14, 15.15), as JSON, with no bank-specific code: PCSO enters
 * each bank's specification as a layout and changes it without a new release.
 *
 * <p><b>Positive pay layout</b>: {@code {"format": "CSV" | "FIXED", "delimiter": ",", "header": true, "dateFormat":
 * "yyyyMMdd", "amountFormat": "DECIMAL" | "CENTS", "issueCode": "I", "voidCode": "V", "fields": [{"field": ..., "width":
 * 10, "pad": "0", "align": "RIGHT", "title": "Check number", "value": "literal"}], "trailer": [fields]}}. Record fields
 * are ACCOUNT_NUMBER, CHECK_NO, CHECK_DATE, AMOUNT, PAYEE, ACTION and LITERAL; trailer fields are COUNT, TOTAL and
 * LITERAL. A fixed-width field is cut or padded to its width; CSV values are quoted when needed.
 *
 * <p><b>Statement layout</b>: {@code {"delimiter": ",", "skipLines": 1, "dateFormat": "MM/dd/yyyy", "columns":
 * {"txn_date": 1, "bank_ref": 2, "description": 3, "reference": 4, "debit": 5, "credit": 6, "amount": 0, "balance": 7}}}
 * (1-based columns; {@code amount} instead of debit and credit when the bank gives one signed amount, negative for
 * withdrawals). The bank's file is turned into PCSO's statement upload (the BANK_STATEMENT template), with the opening
 * balance worked back from the first line and the closing balance from the last.
 */
final class BankFileLayouts {

    private BankFileLayouts() {
    }

    static final Set<String> RECORD_FIELDS = Set.of("ACCOUNT_NUMBER", "CHECK_NO", "CHECK_DATE", "AMOUNT", "PAYEE", "ACTION", "LITERAL");
    static final Set<String> TRAILER_FIELDS = Set.of("COUNT", "TOTAL", "LITERAL");

    record Field(String field, Integer width, String pad, String align, String title, String value) {
    }

    /** {@code label}: how the layout is shown (e.g. "Placeholder layout: ..."); not part of the file. */
    record PositivePayLayout(String format, String delimiter, Boolean header, String dateFormat, String amountFormat, String issueCode,
            String voidCode, List<Field> fields, List<Field> trailer, String label) {

        boolean fixed() {
            return "FIXED".equals(format);
        }

        String sep() {
            return delimiter == null || delimiter.isEmpty() ? "," : delimiter;
        }
    }

    /** One check reported: issued or void. */
    record Item(String action, String checkNo, LocalDate checkDate, BigDecimal amount, String payee) {
    }

    /**
     * Placeholder layout PP-CSV-01 (clearly labelled, documented field by field in docs/technical/bank-file-layouts.md): a
     * CSV of account, check number, date, amount, payee and I/V with a header line and a TOTAL trailer. Not a bank's spec.
     */
    static final String DEMO_POSITIVE_PAY = """
            {"label":"Placeholder layout PP-CSV-01: positive pay, CSV","format":"CSV","delimiter":",","header":true,"dateFormat":"yyyy-MM-dd",
             "amountFormat":"DECIMAL","issueCode":"I","voidCode":"V",
             "fields":[{"field":"ACCOUNT_NUMBER","title":"Account number"},{"field":"CHECK_NO","title":"Check number"},
                       {"field":"CHECK_DATE","title":"Issue date"},{"field":"AMOUNT","title":"Amount"},{"field":"PAYEE","title":"Payee"},
                       {"field":"ACTION","title":"Issue or void"}],
             "trailer":[{"field":"LITERAL","value":"TOTAL"},{"field":"COUNT"},{"field":"TOTAL"}]}""";

    /**
     * Placeholder layout PP-FIX-01: positive pay, fixed width (84-character records, a 25-character trailer), amounts in
     * centavos zero-filled, the check number right-aligned in 10, payee left-aligned in 40.
     */
    static final String PLACEHOLDER_POSITIVE_PAY_FIXED = """
            {"label":"Placeholder layout PP-FIX-01: positive pay, fixed width","format":"FIXED","dateFormat":"yyyyMMdd","amountFormat":"CENTS",
             "issueCode":"I","voidCode":"V",
             "fields":[{"field":"ACCOUNT_NUMBER","width":12,"pad":"0","align":"RIGHT"},{"field":"CHECK_NO","width":10,"pad":" ","align":"RIGHT"},
                       {"field":"CHECK_DATE","width":8},{"field":"AMOUNT","width":13,"pad":"0","align":"RIGHT"},{"field":"ACTION","width":1},
                       {"field":"PAYEE","width":40,"pad":" ","align":"LEFT"}],
             "trailer":[{"field":"LITERAL","value":"TRL","width":3},{"field":"COUNT","width":7,"pad":"0","align":"RIGHT"},
                        {"field":"TOTAL","width":15,"pad":"0","align":"RIGHT"}]}""";

    static PositivePayLayout positivePay(String jsonText, ObjectMapper json) {
        PositivePayLayout l;
        try {
            l = json.readValue(jsonText, PositivePayLayout.class);
        } catch (IOException | RuntimeException e) {
            throw new IllegalArgumentException("The positive pay layout is not valid JSON of a layout");
        }
        var p = problems(l);
        if (!p.isEmpty()) {
            throw new IllegalArgumentException(String.join("; ", p));
        }
        return l;
    }

    static List<String> problems(PositivePayLayout l) {
        var p = new ArrayList<String>();
        if (l == null) {
            p.add("Give the layout");
            return p;
        }
        if (!"CSV".equals(l.format()) && !"FIXED".equals(l.format())) {
            p.add("format is CSV or FIXED");
        }
        if (l.fields() == null || l.fields().isEmpty()) {
            p.add("List the fields of each record");
        } else {
            for (var f : l.fields()) {
                if (f.field() == null || !RECORD_FIELDS.contains(f.field())) {
                    p.add("Unknown record field " + f.field() + " (one of " + RECORD_FIELDS + ")");
                }
            }
            if (l.fields().stream().noneMatch(f -> "CHECK_NO".equals(f.field())) || l.fields().stream().noneMatch(f -> "AMOUNT".equals(f.field()))) {
                p.add("A record needs at least the check number and the amount");
            }
        }
        for (var f : l.trailer() == null ? List.<Field>of() : l.trailer()) {
            if (f.field() == null || !TRAILER_FIELDS.contains(f.field())) {
                p.add("Unknown trailer field " + f.field() + " (one of " + TRAILER_FIELDS + ")");
            }
        }
        if (l.fixed()) {
            for (var f : concat(l.fields(), l.trailer())) {
                if (f.width() == null || f.width() < 1 || f.width() > 200) {
                    p.add("Each field of a fixed-width layout needs a width from 1 to 200 (" + f.field() + ")");
                }
            }
        }
        if (l.dateFormat() != null) {
            try {
                DateTimeFormatter.ofPattern(l.dateFormat());
            } catch (IllegalArgumentException e) {
                p.add("Date format " + l.dateFormat() + " is not a date pattern");
            }
        }
        if (l.amountFormat() != null && !"DECIMAL".equals(l.amountFormat()) && !"CENTS".equals(l.amountFormat())) {
            p.add("amountFormat is DECIMAL or CENTS");
        }
        return p;
    }

    /** The file for one bank account: a header line (CSV with titles), a record per check and the trailer. */
    static String render(PositivePayLayout l, String accountNumber, List<Item> items) {
        var sb = new StringBuilder();
        var date = DateTimeFormatter.ofPattern(l.dateFormat() == null ? "yyyyMMdd" : l.dateFormat(), Locale.ENGLISH);
        if (!l.fixed() && Boolean.TRUE.equals(l.header())) {
            sb.append(String.join(l.sep(), l.fields().stream().map(f -> csv(f.title() == null ? f.field() : f.title(), l.sep())).toList())).append("\r\n");
        }
        var total = BigDecimal.ZERO;
        for (var it : items) {
            var values = new ArrayList<String>();
            for (var f : l.fields()) {
                var v = switch (f.field()) {
                    case "ACCOUNT_NUMBER" -> accountNumber;
                    case "CHECK_NO" -> it.checkNo();
                    case "CHECK_DATE" -> date.format(it.checkDate());
                    case "AMOUNT" -> amount(it.amount(), l.amountFormat());
                    case "PAYEE" -> it.payee();
                    case "ACTION" -> "VOID".equals(it.action()) ? nz(l.voidCode(), "V") : nz(l.issueCode(), "I");
                    default -> nz(f.value(), "");
                };
                values.add(l.fixed() ? fixed(v, f) : csv(v, l.sep()));
            }
            sb.append(String.join(l.fixed() ? "" : l.sep(), values)).append("\r\n");
            if (!"VOID".equals(it.action())) {
                total = total.add(it.amount());
            }
        }
        if (l.trailer() != null && !l.trailer().isEmpty()) {
            var values = new ArrayList<String>();
            for (var f : l.trailer()) {
                var v = switch (f.field()) {
                    case "COUNT" -> String.valueOf(items.size());
                    case "TOTAL" -> amount(total, l.amountFormat());
                    default -> nz(f.value(), "");
                };
                values.add(l.fixed() ? fixed(v, f) : csv(v, l.sep()));
            }
            sb.append(String.join(l.fixed() ? "" : l.sep(), values)).append("\r\n");
        }
        return sb.toString();
    }

    private static String amount(BigDecimal a, String format) {
        var v = a.setScale(2, RoundingMode.HALF_UP);
        return "CENTS".equals(format) ? v.movePointRight(2).toBigIntegerExact().toString() : v.toPlainString();
    }

    private static String fixed(String v, Field f) {
        var s = v == null ? "" : v;
        int w = f.width();
        if (s.length() > w) {
            return "RIGHT".equals(f.align()) ? s.substring(s.length() - w) : s.substring(0, w);
        }
        var pad = f.pad() == null || f.pad().isEmpty() ? " " : f.pad().substring(0, 1);
        var fill = pad.repeat(w - s.length());
        return "RIGHT".equals(f.align()) ? fill + s : s + fill;
    }

    static String csv(String v, String sep) {
        var s = v == null ? "" : v;
        if (s.contains(sep) || s.contains("\"") || s.contains("\n") || s.contains("\r")) {
            return '"' + s.replace("\"", "\"\"") + '"';
        }
        return s;
    }

    private static String nz(String s, String d) {
        return s == null ? d : s;
    }

    private static List<Field> concat(List<Field> a, List<Field> b) {
        var out = new ArrayList<Field>();
        if (a != null) {
            out.addAll(a);
        }
        if (b != null) {
            out.addAll(b);
        }
        return out;
    }

    /**
     * Reads a positive pay file back with its layout, as the bank does: the records, with the trailer's count and total
     * checked. A file that does not follow the layout is refused with the reason ({@link IllegalArgumentException}).
     */
    static List<Item> parse(PositivePayLayout l, String text) {
        var lines = new ArrayList<String>();
        try (var r = new BufferedReader(new StringReader(text == null ? "" : text))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (!line.isEmpty()) {
                    lines.add(line);
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        var from = !l.fixed() && Boolean.TRUE.equals(l.header()) ? 1 : 0;
        var hasTrailer = l.trailer() != null && !l.trailer().isEmpty();
        var to = lines.size() - (hasTrailer ? 1 : 0);
        if (to < from) {
            throw new IllegalArgumentException("The file is empty");
        }
        var date = DateTimeFormatter.ofPattern(l.dateFormat() == null ? "yyyyMMdd" : l.dateFormat(), Locale.ENGLISH);
        var items = new ArrayList<Item>();
        var total = BigDecimal.ZERO;
        for (int i = from; i < to; i++) {
            var values = values(l, l.fields(), lines.get(i), i + 1);
            String no = null;
            String action = "ISSUE";
            String payee = null;
            LocalDate d = null;
            BigDecimal amount = null;
            for (int k = 0; k < l.fields().size(); k++) {
                var v = values.get(k).trim();
                switch (l.fields().get(k).field()) {
                    case "CHECK_NO" -> no = v;
                    case "PAYEE" -> payee = v;
                    case "AMOUNT" -> amount = parseAmount(v, l.amountFormat(), i + 1);
                    case "CHECK_DATE" -> {
                        try {
                            d = LocalDate.parse(v, date);
                        } catch (RuntimeException e) {
                            throw new IllegalArgumentException("Line " + (i + 1) + ": the date " + v + " is not " + l.dateFormat());
                        }
                    }
                    case "ACTION" -> {
                        if (v.equals(nz(l.voidCode(), "V"))) {
                            action = "VOID";
                        } else if (!v.equals(nz(l.issueCode(), "I"))) {
                            throw new IllegalArgumentException("Line " + (i + 1) + ": unknown issue/void code " + v);
                        }
                    }
                    default -> {
                    }
                }
            }
            if (no == null || no.isEmpty() || amount == null) {
                throw new IllegalArgumentException("Line " + (i + 1) + " has no check number or amount");
            }
            items.add(new Item(action, no, d, amount, payee));
            if (!"VOID".equals(action)) {
                total = total.add(amount);
            }
        }
        if (hasTrailer) {
            var values = values(l, l.trailer(), lines.get(lines.size() - 1), lines.size());
            for (int k = 0; k < l.trailer().size(); k++) {
                var v = values.get(k).trim();
                switch (l.trailer().get(k).field()) {
                    case "COUNT" -> {
                        if (!v.matches("\\d+") || Integer.parseInt(v) != items.size()) {
                            throw new IllegalArgumentException("The trailer counts " + v + " records; the file has " + items.size());
                        }
                    }
                    case "TOTAL" -> {
                        if (parseAmount(v, l.amountFormat(), lines.size()).compareTo(total) != 0) {
                            throw new IllegalArgumentException("The trailer total " + v + " is not the total of the issued checks");
                        }
                    }
                    default -> {
                    }
                }
            }
        }
        return items;
    }

    private static List<String> values(PositivePayLayout l, List<Field> fields, String line, int no) {
        if (!l.fixed()) {
            var parts = split(line, l.sep());
            if (parts.length != fields.size()) {
                throw new IllegalArgumentException("Line " + no + " has " + parts.length + " fields; the layout has " + fields.size());
            }
            return List.of(parts);
        }
        var width = fields.stream().mapToInt(f -> f.width() == null ? 0 : f.width()).sum();
        if (line.length() != width) {
            throw new IllegalArgumentException("Line " + no + " is " + line.length() + " characters; the layout makes " + width);
        }
        var out = new ArrayList<String>();
        var at = 0;
        for (var f : fields) {
            out.add(line.substring(at, at + f.width()));
            at += f.width();
        }
        return out;
    }

    private static BigDecimal parseAmount(String v, String format, int line) {
        try {
            var t = v.trim();
            return "CENTS".equals(format) ? new BigDecimal(t).movePointLeft(2) : new BigDecimal(t);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Line " + line + ": the amount " + v + " is not a number");
        }
    }

    // --- statements ---

    /**
     * A bank statement file layout. {@code format} CSV (default: delimited columns, numbered from 1) or MT940 (SWIFT
     * MT940-style tagged lines: :20:, :25:, :28C:, :60F:, :61:, :86:, :62F:; no columns). {@code label} is how it is shown.
     */
    record StatementLayout(String format, String delimiter, Integer skipLines, String dateFormat, Map<String, Integer> columns, String currency,
            String label) {

        boolean mt940() {
            return "MT940".equals(format);
        }
    }

    /** Placeholder layout ST-CSV-01 (labelled): date, reference, narration, check number, debit, credit, balance; one header line. */
    static final String DEMO_STATEMENT = """
            {"label":"Placeholder layout ST-CSV-01: statement, CSV","format":"CSV","delimiter":",","skipLines":1,"dateFormat":"MM/dd/yyyy",
             "columns":{"txn_date":1,"bank_ref":2,"description":3,"reference":4,"debit":5,"credit":6,"balance":7}}""";

    /** Placeholder layout ST-940-01 (labelled): an MT940-style statement, opening and closing balances with tagged lines. */
    static final String PLACEHOLDER_STATEMENT_MT940 = """
            {"label":"Placeholder layout ST-940-01: statement, MT940 style","format":"MT940","currency":"PHP"}""";

    static StatementLayout statement(String jsonText, ObjectMapper json) {
        StatementLayout l;
        try {
            l = json.readValue(jsonText, StatementLayout.class);
        } catch (IOException | RuntimeException e) {
            throw new IllegalArgumentException("The statement layout is not valid JSON of a layout");
        }
        if (l.format() != null && !"CSV".equals(l.format()) && !"MT940".equals(l.format())) {
            throw new IllegalArgumentException("The statement layout's format is CSV or MT940");
        }
        if (l.mt940()) {
            if (l.currency() != null && !l.currency().matches("[A-Z]{3}")) {
                throw new IllegalArgumentException("The statement layout's currency is a 3-letter code");
            }
            return l;
        }
        var p = new ArrayList<String>();
        var c = l.columns() == null ? Map.<String, Integer>of() : l.columns();
        for (var required : List.of("txn_date", "bank_ref", "balance")) {
            if (c.get(required) == null || c.get(required) < 1) {
                p.add("The statement layout needs the column of " + required);
            }
        }
        if ((c.get("amount") == null || c.get("amount") < 1) && (c.get("debit") == null || c.get("credit") == null)) {
            p.add("The statement layout needs debit and credit columns, or one signed amount column");
        }
        if (!p.isEmpty()) {
            throw new IllegalArgumentException(String.join("; ", p));
        }
        return l;
    }

    /** One statement line as a bank writes it. */
    record StatementLine(LocalDate date, String bankRef, String description, String reference, BigDecimal debit, BigDecimal credit) {
    }

    /** A statement file in the layout (as a bank would send it), from the opening balance and the lines in order. */
    static String writeStatement(StatementLayout l, BigDecimal opening, List<StatementLine> lines) {
        return writeStatement(l, null, opening, lines);
    }

    /** As above; {@code accountNumber} goes in the MT940 :25: line. */
    static String writeStatement(StatementLayout l, String accountNumber, BigDecimal opening, List<StatementLine> lines) {
        if (l.mt940()) {
            return Mt940.write(l, accountNumber, opening, lines);
        }
        var sep = l.delimiter() == null || l.delimiter().isEmpty() ? "," : l.delimiter();
        var date = DateTimeFormatter.ofPattern(l.dateFormat() == null ? "yyyy-MM-dd" : l.dateFormat(), Locale.ENGLISH);
        var c = l.columns();
        var width = c.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        var out = new StringBuilder();
        var skip = l.skipLines() == null ? 0 : l.skipLines();
        for (int i = 0; i < skip; i++) {
            var head = new String[width];
            java.util.Arrays.fill(head, "");
            c.forEach((k, v) -> head[v - 1] = k);
            out.append(String.join(sep, head)).append("\r\n");
        }
        var balance = opening;
        for (var s : lines) {
            var debit = s.debit() == null ? BigDecimal.ZERO : s.debit();
            var credit = s.credit() == null ? BigDecimal.ZERO : s.credit();
            balance = balance.add(credit).subtract(debit);
            var row = new String[width];
            java.util.Arrays.fill(row, "");
            put(row, c.get("txn_date"), date.format(s.date()));
            put(row, c.get("bank_ref"), csv(s.bankRef(), sep));
            put(row, c.get("description"), csv(s.description(), sep));
            put(row, c.get("reference"), csv(s.reference(), sep));
            if (c.get("amount") != null && c.get("amount") > 0) {
                put(row, c.get("amount"), credit.subtract(debit).setScale(2, RoundingMode.HALF_UP).toPlainString());
            } else {
                put(row, c.get("debit"), debit.signum() == 0 ? "" : debit.setScale(2, RoundingMode.HALF_UP).toPlainString());
                put(row, c.get("credit"), credit.signum() == 0 ? "" : credit.setScale(2, RoundingMode.HALF_UP).toPlainString());
            }
            put(row, c.get("balance"), balance.setScale(2, RoundingMode.HALF_UP).toPlainString());
            out.append(String.join(sep, row)).append("\r\n");
        }
        return out.toString();
    }

    private static void put(String[] row, Integer col, String v) {
        if (col != null && col > 0) {
            row[col - 1] = v == null ? "" : v;
        }
    }

    /**
     * The bank's statement file as PCSO's statement upload (BANK_STATEMENT): bank_account_code, txn_date, bank_ref,
     * description, reference, debit, credit, balance, opening_balance (first line), closing_balance (last line).
     */
    static String convertStatement(StatementLayout l, String bankAccountCode, String text) {
        if (l.mt940()) {
            return Mt940.convert(bankAccountCode, text);
        }
        var sep = l.delimiter() == null || l.delimiter().isEmpty() ? "," : l.delimiter();
        var date = DateTimeFormatter.ofPattern(l.dateFormat() == null ? "yyyy-MM-dd" : l.dateFormat(), Locale.ENGLISH);
        var rows = new ArrayList<String[]>();
        try (var r = new BufferedReader(new StringReader(text))) {
            String line;
            int n = 0;
            while ((line = r.readLine()) != null) {
                n++;
                if (n <= (l.skipLines() == null ? 0 : l.skipLines()) || line.isBlank()) {
                    continue;
                }
                rows.add(split(line, sep));
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("The bank's file has no statement lines");
        }
        var out = new StringBuilder("bank_account_code,txn_date,bank_ref,description,reference,debit,credit,balance,opening_balance,closing_balance\r\n");
        var c = l.columns();
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.get(i);
            BigDecimal debit;
            BigDecimal credit;
            if (c.get("amount") != null && c.get("amount") > 0) {
                var a = number(col(row, c.get("amount"), i));
                debit = a.signum() < 0 ? a.negate() : BigDecimal.ZERO;
                credit = a.signum() > 0 ? a : BigDecimal.ZERO;
            } else {
                debit = number(col(row, c.get("debit"), i));
                credit = number(col(row, c.get("credit"), i));
            }
            var balance = number(col(row, c.get("balance"), i));
            LocalDate d;
            try {
                d = LocalDate.parse(col(row, c.get("txn_date"), i).trim(), date);
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("Line " + (i + 1) + ": the date " + col(row, c.get("txn_date"), i) + " is not " + l.dateFormat());
            }
            var opening = i == 0 ? balance.subtract(credit).add(debit).toPlainString() : "";
            var closing = i == rows.size() - 1 ? balance.toPlainString() : "";
            out.append(String.join(",", List.of(bankAccountCode, d.toString(), csv(col(row, c.get("bank_ref"), i).trim(), ","),
                    csv(opt(row, c.get("description")), ","), csv(opt(row, c.get("reference")), ","), debit.signum() == 0 ? "" : debit.toPlainString(),
                    credit.signum() == 0 ? "" : credit.toPlainString(), balance.toPlainString(), opening, closing))).append("\r\n");
        }
        return out.toString();
    }

    private static String col(String[] row, Integer index, int line) {
        if (index == null || index < 1 || index > row.length) {
            throw new IllegalArgumentException("Line " + (line + 1) + " has no column " + index);
        }
        return row[index - 1];
    }

    private static String opt(String[] row, Integer index) {
        return index == null || index < 1 || index > row.length ? "" : row[index - 1].trim();
    }

    private static BigDecimal number(String s) {
        var t = s == null ? "" : s.trim().replace(",", "").replace("\"", "");
        if (t.isEmpty()) {
            return BigDecimal.ZERO;
        }
        if (t.startsWith("(") && t.endsWith(")")) {
            t = "-" + t.substring(1, t.length() - 1);
        }
        return new BigDecimal(t);
    }

    /** Splits a delimited line, honouring double quotes. */
    static String[] split(String line, String sep) {
        var out = new ArrayList<String>();
        var cur = new StringBuilder();
        var quoted = false;
        for (int i = 0; i < line.length(); i++) {
            var ch = line.charAt(i);
            if (ch == '"') {
                if (quoted && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    cur.append('"');
                    i++;
                } else {
                    quoted = !quoted;
                }
            } else if (!quoted && line.startsWith(sep, i)) {
                out.add(cur.toString());
                cur.setLength(0);
                i += sep.length() - 1;
            } else {
                cur.append(ch);
            }
        }
        out.add(cur.toString());
        return out.toArray(String[]::new);
    }
}
