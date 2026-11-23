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

    record RowResult(int rowNo, Map<String, String> values, RowStatus status, List<String> errors, String duplicateKey) {
    }

    record Result(List<String> fileErrors, List<RowResult> rows, BigDecimal controlTotal) {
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
            if (c.required() && !index.containsKey(c.name().toLowerCase(Locale.ROOT))) {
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
        for (int r = 0; r < rows.size(); r++) {
            var raw = rows.get(r);
            var values = new LinkedHashMap<String, String>();
            var errors = new ArrayList<String>();
            for (var c : columns) {
                var i = index.get(c.name().toLowerCase(Locale.ROOT));
                var v = i == null || i >= raw.size() || raw.get(i) == null ? "" : raw.get(i).trim();
                var parsed = check(c, v, errors);
                values.put(c.name(), parsed);
            }
            String key = null;
            RowStatus status;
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
                } else {
                    status = RowStatus.VALID;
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
            results.add(new RowResult(r + 2, values, status, errors, key));
        }
        var validRows = results.stream().filter(r -> r.status() == RowStatus.VALID).map(r -> (Map<String, String>) r.values()).toList();
        if (!validRows.isEmpty()) {
            fileErrors.addAll(type.validateFile(validRows));
        }
        if (declaredTotal != null && totalColumn != null && declaredTotal.compareTo(total) != 0) {
            fileErrors.add("Control total mismatch: declared " + declaredTotal.toPlainString() + ", valid rows sum to "
                    + total.toPlainString());
        }
        return new Result(fileErrors, results, total);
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
