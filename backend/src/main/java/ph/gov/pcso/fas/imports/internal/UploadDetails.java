package ph.gov.pcso.fas.imports.internal;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import ph.gov.pcso.fas.imports.ImportType;
import ph.gov.pcso.fas.shared.error.Errors;

/**
 * The details an uploader states with a file (TOR 9.3: "incorporate specific details during uploading"): their own
 * reference (e.g. a transmittal number), the period the file covers, the fund and the office it is for, and remarks.
 * They are kept on the upload and shown in the history. The fund and the office fill the blank cells of the fund and
 * office columns, so the records written carry them; a cell that names another fund or office is an error, and so is a
 * row dated outside the period.
 */
record UploadDetails(String reference, YearMonth period, String fundCode, String officeCode, String remarks) {

    static final UploadDetails NONE = new UploadDetails(null, null, null, null, null);

    /** Template columns that hold the fund, and those that hold the office. */
    static final Set<String> FUND_COLUMNS = Set.of("fund_code", "fund");
    static final Set<String> OFFICE_COLUMNS = Set.of("org_unit_code", "office", "office_code");

    private static final Pattern CODE = Pattern.compile("[A-Z0-9][A-Z0-9_-]{0,29}");

    /** Normalizes and checks the form of what was typed; blank means not stated. */
    static UploadDetails of(String reference, String period, String fund, String office, String remarks) {
        var errors = new ArrayList<String>();
        var ref = blank(reference) ? null : reference.trim();
        if (ref != null && ref.length() > 60) {
            errors.add("The reference is longer than 60 characters");
        }
        YearMonth ym = null;
        if (!blank(period)) {
            try {
                ym = YearMonth.parse(period.trim());
            } catch (DateTimeParseException e) {
                errors.add("The period must be a month written yyyy-mm, e.g. 2026-12");
            }
        }
        var f = code(fund, "fund", errors);
        var o = code(office, "office", errors);
        var rem = blank(remarks) ? null : remarks.trim();
        if (rem != null && rem.length() > 1000) {
            errors.add("The remarks are longer than 1000 characters");
        }
        if (!errors.isEmpty()) {
            throw new Errors.RuleViolation("UPLOAD_DETAILS_INVALID", String.join("; ", errors));
        }
        return new UploadDetails(ref, ym, f, o, rem);
    }

    boolean stated() {
        return reference != null || period != null || fundCode != null || officeCode != null || remarks != null;
    }

    /** The value a blank cell of {@code column} takes from the details, or null. */
    String fill(String column) {
        var c = column.toLowerCase(Locale.ROOT);
        if (fundCode != null && FUND_COLUMNS.contains(c)) {
            return fundCode;
        }
        if (officeCode != null && OFFICE_COLUMNS.contains(c)) {
            return officeCode;
        }
        return null;
    }

    /** Where a row whose columns parsed disagrees with the details. */
    List<String> check(ImportType type, Map<String, String> values) {
        if (!stated()) {
            return List.of();
        }
        var errors = new ArrayList<String>();
        for (var e : values.entrySet()) {
            var c = e.getKey().toLowerCase(Locale.ROOT);
            var v = e.getValue() == null ? "" : e.getValue().trim();
            if (v.isEmpty()) {
                continue;
            }
            if (fundCode != null && FUND_COLUMNS.contains(c) && !v.equalsIgnoreCase(fundCode)) {
                errors.add(e.getKey() + " " + v + " is not the fund stated for this upload (" + fundCode + ")");
            }
            if (officeCode != null && OFFICE_COLUMNS.contains(c) && !v.equalsIgnoreCase(officeCode)) {
                errors.add(e.getKey() + " " + v + " is not the office stated for this upload (" + officeCode + ")");
            }
        }
        if (period != null) {
            type.periodColumn().ifPresent(col -> {
                var v = values.getOrDefault(col, "");
                if (v != null && !v.isBlank()) {
                    try {
                        if (!YearMonth.from(LocalDate.parse(v.trim())).equals(period)) {
                            errors.add(col + " " + v.trim() + " is outside the period stated for this upload (" + period + ")");
                        }
                    } catch (DateTimeParseException ignored) {
                        // the column check already reported it
                    }
                }
            });
        }
        return errors;
    }

    private static String code(String v, String what, List<String> errors) {
        if (blank(v)) {
            return null;
        }
        var c = v.trim().toUpperCase(Locale.ROOT);
        if (!CODE.matcher(c).matches()) {
            errors.add("The " + what + " code may contain only A-Z, 0-9, '_' and '-' (at most 30)");
        }
        return c;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
