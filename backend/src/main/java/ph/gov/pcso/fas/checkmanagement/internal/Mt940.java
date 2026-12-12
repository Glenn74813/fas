package ph.gov.pcso.fas.checkmanagement.internal;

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
import java.util.regex.Pattern;

/**
 * Placeholder statement layout ST-940-01: a SWIFT MT940-style statement (the tags banks commonly use), written by the
 * simulated bank and read into PCSO's statement upload. Documented field by field in docs/technical/bank-file-layouts.md.
 * A bank's real MT940 variant replaces it through its bank interface profile.
 *
 * <pre>
 * :20:STATEMENT REF      transaction reference of the file (max 16)
 * :25:ACCOUNT NUMBER     the bank account
 * :28C:00001/1           statement number / sequence
 * :60F:C261211PHP1000,00 opening balance: C (credit) or D (debit), YYMMDD, currency, amount with a decimal comma
 * :61:261211D1500,00NCHK000123//SIM000001   value date, D/C, amount, N + 3-letter type, PCSO's reference // bank's reference
 * :86:Check encashed     narration of the line above
 * :62F:C261211PHP...     closing balance, which must equal the opening plus the lines
 * </pre>
 */
final class Mt940 {

    private Mt940() {
    }

    private static final DateTimeFormatter YYMMDD = DateTimeFormatter.ofPattern("yyMMdd", Locale.ENGLISH);
    private static final Pattern BALANCE = Pattern.compile("([CD])(\\d{6})([A-Z]{3})(\\d+,\\d{0,2})");
    private static final Pattern LINE = Pattern.compile("(\\d{6})(\\d{4})?(R?[CD])(\\d+,\\d{0,2})N([A-Z0-9]{3})([^/]*)(?://(.*))?");

    static String write(BankFileLayouts.StatementLayout l, String accountNumber, BigDecimal opening, List<BankFileLayouts.StatementLine> lines) {
        var cur = l.currency() == null ? "PHP" : l.currency();
        var first = lines.isEmpty() ? LocalDate.now() : lines.get(0).date();
        var last = lines.isEmpty() ? first : lines.get(lines.size() - 1).date();
        var out = new StringBuilder();
        out.append(":20:").append("STMT").append(first.format(YYMMDD)).append("\r\n");
        out.append(":25:").append(accountNumber == null || accountNumber.isBlank() ? "UNKNOWN" : accountNumber).append("\r\n");
        out.append(":28C:00001/1\r\n");
        out.append(":60F:").append(balance(opening, first, cur)).append("\r\n");
        var bal = opening;
        for (var s : lines) {
            var debit = s.debit() == null ? BigDecimal.ZERO : s.debit();
            var credit = s.credit() == null ? BigDecimal.ZERO : s.credit();
            var net = credit.subtract(debit);
            bal = bal.add(net);
            var ref = s.reference() == null || s.reference().isBlank() ? "NONREF" : s.reference().trim();
            out.append(":61:").append(s.date().format(YYMMDD)).append(net.signum() < 0 ? "D" : "C").append(amount(net.abs()))
                    .append('N').append(s.reference() == null || s.reference().isBlank() ? "TRF" : "CHK").append(cut(ref, 16))
                    .append("//").append(cut(s.bankRef() == null ? "" : s.bankRef(), 16)).append("\r\n");
            if (s.description() != null && !s.description().isBlank()) {
                out.append(":86:").append(cut(s.description().replace("\r", " ").replace("\n", " "), 390)).append("\r\n");
            }
        }
        out.append(":62F:").append(balance(bal, last, cur)).append("\r\n");
        return out.toString();
    }

    /** The statement as PCSO's statement upload (the same columns as {@link BankFileLayouts#convertStatement}). */
    static String convert(String bankAccountCode, String text) {
        BigDecimal opening = null;
        BigDecimal closing = null;
        record Raw(LocalDate date, BigDecimal net, String reference, String bankRef, StringBuilder description) {
        }
        var raws = new ArrayList<Raw>();
        try (var r = new BufferedReader(new StringReader(text == null ? "" : text))) {
            String line;
            int n = 0;
            Raw last = null;
            while ((line = r.readLine()) != null) {
                n++;
                var t = line.strip();
                if (t.isEmpty()) {
                    continue;
                }
                if (t.startsWith(":60F:") || t.startsWith(":60M:")) {
                    opening = balance(t.substring(5), n);
                } else if (t.startsWith(":62F:") || t.startsWith(":62M:")) {
                    closing = balance(t.substring(5), n);
                } else if (t.startsWith(":61:")) {
                    var m = LINE.matcher(t.substring(4));
                    if (!m.matches()) {
                        throw new IllegalArgumentException("Line " + n + ": the :61: statement line does not follow the layout");
                    }
                    var amount = number(m.group(4));
                    var sign = m.group(3);
                    // RC (reversal of credit) is a debit; RD (reversal of debit) is a credit
                    var credit = sign.equals("C") || sign.equals("RD");
                    last = new Raw(date(m.group(1), n), credit ? amount : amount.negate(), m.group(6).trim().equals("NONREF") ? "" : m.group(6).trim(),
                            m.group(7) == null ? "" : m.group(7).trim(), new StringBuilder());
                    raws.add(last);
                } else if (t.startsWith(":86:")) {
                    if (last != null) {
                        last.description().append(t.substring(4).trim());
                    }
                } else if (!t.startsWith(":") && last != null && !last.description().isEmpty()) {
                    last.description().append(' ').append(t); // continuation of :86:
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        if (opening == null) {
            throw new IllegalArgumentException("The statement has no opening balance (:60F:)");
        }
        if (raws.isEmpty()) {
            throw new IllegalArgumentException("The bank's file has no statement lines");
        }
        var out = new StringBuilder("bank_account_code,txn_date,bank_ref,description,reference,debit,credit,balance,opening_balance,closing_balance\r\n");
        var bal = opening;
        for (int i = 0; i < raws.size(); i++) {
            var x = raws.get(i);
            bal = bal.add(x.net());
            var debit = x.net().signum() < 0 ? x.net().negate() : BigDecimal.ZERO;
            var credit = x.net().signum() > 0 ? x.net() : BigDecimal.ZERO;
            var bankRef = x.bankRef().isEmpty() ? (x.reference().isEmpty() ? "LINE" + (i + 1) : x.reference()) : x.bankRef();
            out.append(String.join(",", List.of(bankAccountCode, x.date().toString(), BankFileLayouts.csv(bankRef, ","),
                    BankFileLayouts.csv(x.description().toString(), ","), BankFileLayouts.csv(x.reference(), ","),
                    debit.signum() == 0 ? "" : debit.toPlainString(), credit.signum() == 0 ? "" : credit.toPlainString(), bal.toPlainString(),
                    i == 0 ? opening.toPlainString() : "", i == raws.size() - 1 ? bal.toPlainString() : ""))).append("\r\n");
        }
        if (closing != null && closing.compareTo(bal) != 0) {
            throw new IllegalArgumentException("The closing balance (:62F:) " + closing.toPlainString() + " is not the opening balance plus the lines ("
                    + bal.toPlainString() + ")");
        }
        return out.toString();
    }

    private static String balance(BigDecimal amount, LocalDate date, String currency) {
        return (amount.signum() < 0 ? "D" : "C") + date.format(YYMMDD) + currency + amount(amount.abs());
    }

    private static BigDecimal balance(String v, int line) {
        var m = BALANCE.matcher(v.trim());
        if (!m.matches()) {
            throw new IllegalArgumentException("Line " + line + ": the balance " + v + " does not follow the layout (C/D, YYMMDD, currency, amount)");
        }
        var a = number(m.group(4));
        return "D".equals(m.group(1)) ? a.negate() : a;
    }

    private static LocalDate date(String yymmdd, int line) {
        try {
            return LocalDate.parse(yymmdd, YYMMDD);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Line " + line + ": the date " + yymmdd + " is not YYMMDD");
        }
    }

    private static String amount(BigDecimal a) {
        return a.setScale(2, RoundingMode.HALF_UP).toPlainString().replace('.', ',');
    }

    private static BigDecimal number(String v) {
        return new BigDecimal(v.replace(',', '.')).setScale(2, RoundingMode.HALF_UP);
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
