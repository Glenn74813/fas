package ph.gov.pcso.fas.documents;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Print formats shared by the document data sources. */
public final class DocumentFormat {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MM/dd/yyyy", Locale.ROOT);
    private static final DateTimeFormatter LONG_DATE = DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.ENGLISH);

    private DocumentFormat() {
    }

    /** 1234.5 → "1,234.50"; null → "". */
    public static String amount(BigDecimal v) {
        if (v == null) {
            return "";
        }
        var f = new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.ROOT));
        return f.format(v.setScale(2, RoundingMode.HALF_UP));
    }

    /** Quantities without needless decimals: 12 → "12", 2.5 → "2.5". */
    public static String quantity(BigDecimal v) {
        if (v == null) {
            return "";
        }
        var s = v.stripTrailingZeros();
        return (s.scale() < 0 ? s.setScale(0) : s).toPlainString();
    }

    /** "10/26/2026", as on COA forms. */
    public static String date(LocalDate d) {
        return d == null ? "" : DATE.format(d);
    }

    /** "10/26/2026 4:55 PM" in Manila time, for when something was approved. */
    public static String dateTime(java.time.Instant t) {
        return t == null ? "" : java.time.format.DateTimeFormatter.ofPattern("MM/dd/yyyy h:mm a", java.util.Locale.ENGLISH)
                .format(t.atZone(java.time.ZoneId.of("Asia/Manila")));
    }

    /** "October 26, 2026", for letters. */
    public static String longDate(LocalDate d) {
        return d == null ? "" : LONG_DATE.format(d);
    }

    private static final String[] ONES = {"", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve",
        "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen"};
    private static final String[] TENS = {"", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety"};
    private static final String[] SCALES = {"", " thousand", " million", " billion", " trillion"};

    /** 5550.25 → "Five thousand five hundred fifty pesos and 25/100 only", as written on vouchers and checks. */
    public static String pesosInWords(BigDecimal v) {
        if (v == null) {
            return "";
        }
        var a = v.setScale(2, RoundingMode.HALF_UP);
        var whole = a.toBigInteger().longValueExact();
        var cents = a.remainder(BigDecimal.ONE).movePointRight(2).intValue();
        var words = whole == 0 ? "zero" : words(whole);
        var out = words + (whole == 1 ? " peso" : " pesos") + (cents == 0 ? "" : " and " + String.format(Locale.ROOT, "%02d", cents) + "/100") + " only";
        return Character.toUpperCase(out.charAt(0)) + out.substring(1);
    }

    private static String words(long n) {
        var parts = new java.util.ArrayList<String>();
        int scale = 0;
        while (n > 0) {
            var chunk = (int) (n % 1000);
            if (chunk > 0) {
                parts.add(0, hundreds(chunk) + SCALES[scale]);
            }
            n /= 1000;
            scale++;
        }
        return String.join(" ", parts);
    }

    private static String hundreds(int n) {
        var out = new StringBuilder();
        if (n >= 100) {
            out.append(ONES[n / 100]).append(" hundred");
            n %= 100;
            if (n > 0) {
                out.append(' ');
            }
        }
        if (n >= 20) {
            out.append(TENS[n / 10]);
            if (n % 10 > 0) {
                out.append('-').append(ONES[n % 10]);
            }
        } else if (n > 0) {
            out.append(ONES[n]);
        }
        return out.toString();
    }
}
