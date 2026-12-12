package ph.gov.pcso.fas.accounting.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/**
 * Which series numbers the journal entry vouchers, and the short codes its numbers carry (setting {@value #KEY}; TOR 4.1,
 * CL-022, CL-057). The GAM numbers a JEV within its fund cluster, and a number may also show the book of original entry
 * (General, Cash Receipts, Cash Disbursements or Check Disbursements Journal) and restart every month, e.g.
 * {@code JEV-CF-GJ-2026-12-0001} for the first General Journal entry of the Charity Fund in December 2026. The series is
 * an ordinary number series PCSO creates with the dimensions it wants: the posting engine offers {@code FUND} (the
 * fund code, {@code MULTI} for a journal in several funds), {@code FUNDPREFIX} (its short code from this setting),
 * {@code TYPE} (manual, imported, system or reversal) and {@code BOOK} (the book's code from this setting).
 *
 * <p>Value: {@code {"series": "JEV_FUND_BOOK", "fundPrefixes": {"PRIZE": "PF", "CHARITY": "CF", "OPERATING": "OF"},
 * "multiFundPrefix": "MF", "bookCodes": {"GENERAL": "GJ", "CASH_RECEIPTS": "CRJ", "CASH_DISBURSEMENTS": "CDJ",
 * "CHECK_DISBURSEMENTS": "CKDJ"}, "basis": "..."}}. Without an approved value, the series {@value PostingService#SERIES}
 * is used as before; a fund without a prefix uses its code.
 */
@Component
class JevNumbering {

    static final String KEY = "accounting.jev-numbering";
    static final Map<String, String> DEFAULT_BOOK_CODES = Map.of("GENERAL", "GJ", "CASH_RECEIPTS", "CRJ", "CASH_DISBURSEMENTS", "CDJ",
            "CHECK_DISBURSEMENTS", "CKDJ");
    private static final Pattern SERIES = Pattern.compile("[A-Z][A-Z0-9_]{1,29}");
    private static final Pattern SHORT = Pattern.compile("[A-Z0-9]{1,6}");

    record Settings(String series, Map<String, String> fundPrefixes, String multiFundPrefix, Map<String, String> bookCodes, String basis) {

        static final Settings DEFAULT = new Settings(PostingService.SERIES, Map.of(), PostingService.MULTI_FUND, DEFAULT_BOOK_CODES, null);

        String prefix(String fund) {
            if (PostingService.MULTI_FUND.equals(fund)) {
                return multiFundPrefix == null || multiFundPrefix.isBlank() ? fund : multiFundPrefix;
            }
            var p = fundPrefixes == null ? null : fundPrefixes.get(fund);
            return p == null || p.isBlank() ? fund : p;
        }

        String book(CashJournals.Book book) {
            var c = bookCodes == null ? null : bookCodes.get(book.name());
            return c == null || c.isBlank() ? DEFAULT_BOOK_CODES.get(book.name()) : c;
        }
    }

    private final ConfigLookup config;
    private final ObjectMapper json;

    JevNumbering(ConfigLookup config, ObjectMapper json) {
        this.config = config;
        this.json = json;
    }

    Settings on(LocalDate date) {
        return config.effective(KEY, date).map(v -> parse(v.value(), json)).orElse(Settings.DEFAULT);
    }

    static Settings parse(String value, ObjectMapper json) {
        Settings s;
        try {
            s = json.readValue(value, Settings.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("Give {\"series\": \"JEV_FUND_BOOK\", \"fundPrefixes\": {\"CHARITY\": \"CF\"}, \"multiFundPrefix\": \"MF\", "
                    + "\"bookCodes\": {\"GENERAL\": \"GJ\"}, \"basis\": \"...\"}");
        }
        var problems = new ArrayList<String>();
        var series = s.series() == null ? "" : s.series().trim().toUpperCase(Locale.ROOT);
        if (!SERIES.matcher(series).matches()) {
            problems.add("Name the number series that numbers the journals (2-30 characters: A-Z, 0-9 and _)");
        }
        var funds = new LinkedHashMap<String, String>();
        (s.fundPrefixes() == null ? Map.<String, String>of() : s.fundPrefixes()).forEach((k, v) -> {
            var p = v == null ? "" : v.trim().toUpperCase(Locale.ROOT);
            if (k == null || k.isBlank() || !SHORT.matcher(p).matches()) {
                problems.add("Each fund's prefix is 1-6 letters or digits (e.g. CF for the Charity Fund)");
            } else {
                funds.put(k.trim().toUpperCase(Locale.ROOT), p);
            }
        });
        if (funds.values().stream().distinct().count() < funds.size()) {
            problems.add("Two funds have the same prefix: their journal numbers would not show which fund they belong to");
        }
        var multi = s.multiFundPrefix() == null || s.multiFundPrefix().isBlank() ? null : s.multiFundPrefix().trim().toUpperCase(Locale.ROOT);
        if (multi != null && (!SHORT.matcher(multi).matches() || funds.containsValue(multi))) {
            problems.add("The prefix of journals in several funds is 1-6 letters or digits, unlike any fund's");
        }
        var books = new LinkedHashMap<String, String>();
        (s.bookCodes() == null ? Map.<String, String>of() : s.bookCodes()).forEach((k, v) -> {
            var b = k == null ? "" : k.trim().toUpperCase(Locale.ROOT);
            var c = v == null ? "" : v.trim().toUpperCase(Locale.ROOT);
            if (!DEFAULT_BOOK_CODES.containsKey(b)) {
                problems.add("Unknown book " + k + ": GENERAL, CASH_RECEIPTS, CASH_DISBURSEMENTS or CHECK_DISBURSEMENTS");
            } else if (!SHORT.matcher(c).matches()) {
                problems.add(b + ": the book's code is 1-6 letters or digits (e.g. GJ)");
            } else {
                books.put(b, c);
            }
        });
        var all = new LinkedHashMap<>(DEFAULT_BOOK_CODES);
        all.putAll(books);
        if (all.values().stream().distinct().count() < all.size()) {
            problems.add("Two books have the same code");
        }
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException(String.join("; ", problems));
        }
        return new Settings(series, funds, multi, all, s.basis() == null || s.basis().isBlank() ? null : s.basis().trim());
    }
}

/** Checks the setting when proposed and at approval (kept apart from {@link JevNumbering}, which reads settings). */
@Component
class JevNumberingValidator implements ConfigValueValidator {

    private final ObjectMapper json;

    JevNumberingValidator(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public boolean supports(String key) {
        return JevNumbering.KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        try {
            JevNumbering.parse(value, json);
            return List.of();
        } catch (IllegalArgumentException e) {
            return List.of(e.getMessage());
        }
    }
}
