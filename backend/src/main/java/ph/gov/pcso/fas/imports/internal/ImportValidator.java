package ph.gov.pcso.fas.imports.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import ph.gov.pcso.fas.imports.ImportType;

/**
 * The type-independent validation steps of the pipeline, as a pure function over parsed rows. Rows are VALID,
 * INVALID (with reasons) or DUPLICATE; the file can be submitted only when every row is VALID.
 */
final class ImportValidator {

    private static final Pattern CODE = Pattern.compile("[A-Z0-9][A-Z0-9_-]*");

    private ImportValidator() {
    }

    enum RowStatus { VALID, INVALID, DUPLICATE }

    /** @param changeKind NEW or UPDATE for types that update master data; null otherwise */
    record RowResult(int rowNo, Map<String, String> values, RowStatus status, List<String> errors, String duplicateKey, String changeKind,
            Map<String, String> before) {
        RowResult(int rowNo, Map<String, String> values, RowStatus status, List<String> errors, String duplicateKey) {
            this(rowNo, values, status, errors, duplicateKey, null, null);
        }
    }

    record Result(List<String> fileErrors, List<RowResult> rows, BigDecimal controlTotal, BigDecimal hashTotal) {
        Result(List<String> fileErrors, List<RowResult> rows, BigDecimal controlTotal) {
            this(fileErrors, rows, controlTotal, BigDecimal.ZERO);
        }

        long count(RowStatus s) {
            return rows.stream().filter(r -> r.status() == s).count();
        }

        boolean submittable() {
            return fileErrors.isEmpty() && !rows.isEmpty() && rows.stream().allMatch(r -> r.status() == RowStatus.VALID);
        }
    }

    /**
     * @param header column names as uploaded (case-insensitive match, surrounding spaces ignored)
     * @param rows raw cell values, aligned with {@code header}
     * @param declaredRows / declaredTotal optional control figures stated by the uploader
     */
    static Result validate(ImportType type, List<String> header, List<List<String>> rows, Integer declaredRows,
            BigDecimal declaredTotal, LocalDate today, int maxRows) {
        return validate(type, header, rows, declaredRows, declaredTotal, null, today, maxRows);
    }

    /**
     * The control figures the uploader must declare (TOR 1.19): the row count always, and the control total for a
     * financial upload. Empty when they are all given.
     */
    static List<String> missingControls(ImportType type, Integer declaredRows, BigDecimal declaredTotal) {
        var out = new ArrayList<String>();
        if (declaredRows == null) {
            out.add("Declare the number of rows in the file (control count)");
        }
        if (type.financial() && declaredTotal == null) {
            out.add("Declare the total of " + type.controlTotalColumn().orElse("the amount column") + " (control total): it is required for "
                    + type.name().toLowerCase(Locale.ROOT) + " uploads");
        }
        return out;
    }

    /**
     * Hash total of the key fields (a classic batch control): each key field's digits read as a whole number (its last
     * 15 digits), summed over the key fields of every valid row. The key fields are those of the duplicate key.
     */
    static BigDecimal hash(String duplicateKey) {
        var sum = BigDecimal.ZERO;
        for (var part : duplicateKey.split("[|#]")) {
            var digits = part.replaceAll("[^0-9]", "");
            if (digits.length() > 15) {
                digits = digits.substring(digits.length() - 15);
            }
            if (!digits.isEmpty()) {
                sum = sum.add(new BigDecimal(digits));
            }
        }
        return sum;
    }

    static Result validate(ImportType type, List<String> header, List<List<String>> rows, Integer declaredRows,
            BigDecimal declaredTotal, BigDecimal declaredHash, LocalDate today, int maxRows) {
        return validate(type, header, rows, declaredRows, declaredTotal, declaredHash, today, maxRows, UploadDetails.NONE);
    }

    /**
     * @param details what the uploader stated with the file (TOR 9.3): the fund and office fill blank cells of their
     *                columns and every row must agree with them and fall in the stated period
     */
    static Result validate(ImportType type, List<String> header, List<List<String>> rows, Integer declaredRows,
            BigDecimal declaredTotal, BigDecimal declaredHash, LocalDate today, int maxRows, UploadDetails details) {
        var fileErrors = new ArrayList<String>();
        var columns = type.columns();
        var index = new LinkedHashMap<String, Integer>();
        for (int i = 0; i < header.size(); i++) {
            var name = header.get(i) == null ? "" : header.get(i).trim().toLowerCase(Locale.ROOT);
            if (name.isEmpty()) {
                continue;
            }
            if (index.putIfAbsent(name, i) != null) {
                fileErrors.add("Column \"" + name + "\" appears twice");
            }
        }
        var known = columns.stream().map(c -> c.name().toLowerCase(Locale.ROOT)).toList();
        for (var c : columns) {
            if (c.required() && !index.containsKey(c.name().toLowerCase(Locale.ROOT)) && details.fill(c.name()) == null) {
                fileErrors.add("Required column \"" + c.name() + "\" is missing");
            }
        }
        for (var name : index.keySet()) {
            if (!known.contains(name)) {
                fileErrors.add("Unknown column \"" + name + "\" (download the template)");
            }
        }
        if (rows.size() > maxRows) {
            fileErrors.add("The file has " + rows.size() + " rows; the limit per upload is " + maxRows);
        }
        if (declaredRows != null && declaredRows != rows.size()) {
            fileErrors.add("Declared " + declaredRows + " rows but the file contains " + rows.size());
        }
        if (!fileErrors.isEmpty()) {
            return new Result(fileErrors, List.of(), BigDecimal.ZERO);
        }

        var results = new ArrayList<RowResult>();
        Set<String> keys = new HashSet<>();
        var totalColumn = type.controlTotalColumn().map(s -> s.toLowerCase(Locale.ROOT)).orElse(null);
        var total = BigDecimal.ZERO;
        var hashTotal = BigDecimal.ZERO;
        for (int r = 0; r < rows.size(); r++) {
            var raw = rows.get(r);
            var values = new LinkedHashMap<String, String>();
            var errors = new ArrayList<String>();
            for (var c : columns) {
                var i = index.get(c.name().toLowerCase(Locale.ROOT));
                var v = i == null || i >= raw.size() || raw.get(i) == null ? "" : raw.get(i).trim();
                if (v.isEmpty() && details.fill(c.name()) != null) {
                    v = details.fill(c.name()); // a blank fund or office cell takes the one stated with the upload
                }
                var parsed = check(c, v, errors);
                values.put(c.name(), parsed);
            }
            String key = null;
            String change = null;
            Map<String, String> before = null;
            RowStatus status;
            if (errors.isEmpty()) {
                errors.addAll(details.check(type, values));
            }
            if (errors.isEmpty()) {
                errors.addAll(type.validate(values, new ImportType.ValidationContext(Set.copyOf(keys), today)));
            }
            if (!errors.isEmpty()) {
                status = RowStatus.INVALID;
            } else {
                key = type.duplicateKey(values);
                if (!keys.add(key)) {
                    status = RowStatus.DUPLICATE;
                    errors.add("Duplicate of an earlier row in this file (" + key + ")");
                } else if (type.alreadyCommitted(key)) {
                    status = RowStatus.DUPLICATE;
                    errors.add("Already imported earlier (" + key + ")");
                } else if ((before = type.onFile(values).orElse(null)) != null && same(values, before)) {
                    status = RowStatus.DUPLICATE;
                    errors.add("Already on file with the same values; nothing would change (" + key + ")");
                } else {
                    status = RowStatus.VALID;
                    change = before == null ? null : "UPDATE";
                    hashTotal = hashTotal.add(hash(key));
                    if (totalColumn != null) {
                        var amount = values.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(totalColumn))
                                .map(Map.Entry::getValue).findFirst().orElse("");
                        if (!amount.isEmpty()) {
                            total = total.add(new BigDecimal(amount));
                        }
                    }
                }
            }
            // Row numbers as the user sees them in a spreadsheet: header is row 1.
            if (status == RowStatus.VALID && change == null && hasOnFile(type)) {
                change = "NEW";
            }
            results.add(new RowResult(r + 2, values, status, errors, key, change, status == RowStatus.VALID ? before : null));
        }
        var validRows = results.stream().filter(r -> r.status() == RowStatus.VALID).map(r -> (Map<String, String>) r.values()).toList();
        if (!validRows.isEmpty()) {
            fileErrors.addAll(type.validateFile(validRows));
        }
        if (declaredTotal != null && totalColumn != null && declaredTotal.compareTo(total) != 0) {
            fileErrors.add("Control total mismatch: declared " + declaredTotal.toPlainString() + ", valid rows sum to "
                    + total.toPlainString());
        }
        if (declaredHash != null && declaredHash.compareTo(hashTotal) != 0) {
            fileErrors.add("Hash total mismatch: declared " + declaredHash.toPlainString() + ", the key fields of the valid rows give "
                    + hashTotal.toPlainString());
        }
        return new Result(fileErrors, results, total, hashTotal);
    }

    /** Whether the type compares rows with the records on file (it overrides {@link ImportType#onFile}). */
    private static boolean hasOnFile(ImportType type) {
        try {
            return type.getClass().getMethod("onFile", Map.class).getDeclaringClass() != ImportType.class;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }

    /** True when every column of the row holds what is on file (decimals compared by value, text ignoring case). */
    static boolean same(Map<String, String> row, Map<String, String> onFile) {
        for (var e : row.entrySet()) {
            var a = e.getValue() == null ? "" : e.getValue().trim();
            var b = onFile.getOrDefault(e.getKey(), "");
            b = b == null ? "" : b.trim();
            if (a.equalsIgnoreCase(b)) {
                continue;
            }
            try {
                if (!a.isEmpty() && !b.isEmpty() && new BigDecimal(a).compareTo(new BigDecimal(b)) == 0) {
                    continue;
                }
            } catch (NumberFormatException ignored) {
                // not numbers
            }
            return false;
        }
        return true;
    }

    /** Type checks; returns the normalized value (ISO date, plain decimal, upper-case code). */
    private static String check(ImportType.Column c, String v, List<String> errors) {
        if (v.isEmpty()) {
            if (c.required()) {
                errors.add(c.name() + " is required");
            }
            return "";
        }
        if (v.length() > c.maxLength()) {
            errors.add(c.name() + " is longer than " + c.maxLength() + " characters");
            return v;
        }
        try {
            return switch (c.type()) {
                case TEXT -> v;
                case CODE -> {
                    var code = v.toUpperCase(Locale.ROOT);
                    if (!CODE.matcher(code).matches()) {
                        errors.add(c.name() + " may contain only A-Z, 0-9, '_' and '-'");
                    }
                    yield code;
                }
                case DECIMAL -> new BigDecimal(v.replace(",", "")).toPlainString();
                case INTEGER -> Long.toString(Long.parseLong(v));
                case DATE -> LocalDate.parse(v).toString();
            };
        } catch (NumberFormatException ex) {
            errors.add(c.name() + " is not a valid " + c.type().name().toLowerCase(Locale.ROOT));
        } catch (DateTimeParseException ex) {
            errors.add(c.name() + " must be a date in yyyy-mm-dd format");
        }
        return v;
    }
}
