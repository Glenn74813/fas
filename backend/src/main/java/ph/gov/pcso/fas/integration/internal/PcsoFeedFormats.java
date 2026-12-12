package ph.gov.pcso.fas.integration.internal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;

/**
 * The message formats of the PCSO system feeds (increment 100; CL-033, CL-034, CL-047): demo formats built on common
 * practice until PCSO supplies each system's specification, published on screen with an example so the system owners can
 * agree to them or send their own. Every message carries a header (message ID, system, business date, record count and
 * control total) and records, each with its type and the sender's unique record ID. Two encodings:
 * <ul>
 * <li>JSON: {@code {"messageId", "system", "businessDate", "generatedAt", "recordCount", "controlTotal", "records": [{...}]}};</li>
 * <li>CSV: header lines {@code #messageId,...}, {@code #businessDate,...}, {@code #recordCount,...}, {@code #controlTotal,...},
 * then one header row of the field names (recordType and recordId first) and one row per record.</li>
 * </ul>
 * Pure: parsing and the field checks only.
 */
final class PcsoFeedFormats {

    private PcsoFeedFormats() {
    }

    enum Kind { TEXT, CODE, DATE, AMOUNT }

    record Field(String name, Kind kind, boolean required, int maxLength, String description) {
    }

    /** One kind of record in a feed; {@code amountField}: the field counted in the control total (none: not counted). */
    record RecordSpec(String type, String name, String description, String amountField, String summaryField, List<Field> fields) {
    }

    record FeedFormat(String feed, String system, String direction, String frequency, String postsTo, List<RecordSpec> records) {
    }

    /** A message as received: its header and records (field name to value, recordType and recordId included). */
    record Message(String messageId, String system, LocalDate businessDate, Instant generatedAt, Integer recordCount, BigDecimal controlTotal,
            List<Map<String, String>> records) {
    }

    private static Field f(String name, Kind kind, boolean required, int max, String description) {
        return new Field(name, kind, required, max, description);
    }

    static final List<FeedFormat> FORMATS = List.of(
            new FeedFormat("CSIS", "Charity Services Information System (CSIS)", "Into the FAS",
                    "Daily: the guarantee letters approved on the business date",
                    "Payables: one disbursement voucher per hospital or claimant, charged to the Charity Fund, submitted for approval",
                    List.of(new RecordSpec("GUARANTEE_LETTER", "Guarantee letter", "Medical or other assistance approved in CSIS, payable to a hospital, "
                            + "pharmacy or the claimant", "amount", "payeeCode", List.of(
                                    f("glNo", Kind.CODE, true, 40, "Guarantee letter number"),
                                    f("approvedOn", Kind.DATE, true, 10, "Date the assistance was approved"),
                                    f("payeeCode", Kind.CODE, true, 30, "Hospital, pharmacy or claimant code in the FAS supplier master"),
                                    f("payeeName", Kind.TEXT, false, 200, "Payee name as CSIS has it (checked against the supplier master)"),
                                    f("beneficiary", Kind.TEXT, true, 60, "Patient or beneficiary, initials only (RA 10173)"),
                                    f("assistanceType", Kind.CODE, true, 30,
                                            "HOSPITAL_BILL, MEDICINES, DIALYSIS, CHEMOTHERAPY, LABORATORY, IMPLANT or OTHER"),
                                    f("officeCode", Kind.CODE, true, 30, "PCSO office or branch that approved it"),
                                    f("amount", Kind.AMOUNT, true, 20, "Amount of the guarantee letter (pesos)"),
                                    f("approvedBy", Kind.TEXT, false, 100, "Approving officer in CSIS"))))),
            new FeedFormat("HRIS", "Human resources information system (HRIS)", "Into the FAS",
                    "Daily: employee master changes; payroll on the 15th and the last day of the month; remittances on the 10th",
                    "General ledger: payroll and remittance journals through the journal upload, approved by another person; employee master compared "
                            + "with the FAS employee list",
                    List.of(new RecordSpec("EMPLOYEE", "Employee master", "An employee added or changed in the HRIS", null, "employeeNo", List.of(
                                    f("employeeNo", Kind.CODE, true, 30, "Employee number"),
                                    f("name", Kind.TEXT, true, 200, "Employee name"),
                                    f("officeCode", Kind.CODE, true, 30, "Office assignment"),
                                    f("position", Kind.TEXT, false, 100, "Position title"),
                                    f("employmentType", Kind.CODE, true, 20, "PLANTILLA, CONTRACT_OF_SERVICE or JOB_ORDER"),
                                    f("status", Kind.CODE, true, 10, "ACTIVE or SEPARATED"))),
                            new RecordSpec("PAYROLL", "Payroll register line", "One employee's pay for the payroll period", "grossPay", "employeeNo", List.of(
                                    f("employeeNo", Kind.CODE, true, 30, "Employee number"),
                                    f("payPeriod", Kind.CODE, true, 20, "Payroll period, e.g. 2026-12-A (1st to 15th) or 2026-12-B"),
                                    f("officeCode", Kind.CODE, true, 30, "Office charged"),
                                    f("basicPay", Kind.AMOUNT, true, 20, "Basic salary for the period"),
                                    f("pera", Kind.AMOUNT, true, 20, "Personnel economic relief allowance"),
                                    f("grossPay", Kind.AMOUNT, true, 20, "Basic pay plus PERA"),
                                    f("withholdingTax", Kind.AMOUNT, true, 20, "Tax withheld on compensation"),
                                    f("gsis", Kind.AMOUNT, true, 20, "GSIS personal share"),
                                    f("philhealth", Kind.AMOUNT, true, 20, "PhilHealth personal share"),
                                    f("pagibig", Kind.AMOUNT, true, 20, "Pag-IBIG personal share"),
                                    f("netPay", Kind.AMOUNT, true, 20, "Gross pay less the deductions"))),
                            new RecordSpec("REMITTANCE", "Remittance", "Deductions remitted to an agency", "amount", "agency", List.of(
                                    f("agency", Kind.CODE, true, 12, "BIR, GSIS, PHILHEALTH or PAGIBIG"),
                                    f("forMonth", Kind.CODE, true, 7, "Month the deductions are for (yyyy-MM)"),
                                    f("officeCode", Kind.CODE, true, 30, "Office charged"),
                                    f("reference", Kind.TEXT, true, 60, "Remittance or ADA reference"),
                                    f("amount", Kind.AMOUNT, true, 20, "Amount remitted"))))),
            new FeedFormat("LOTTERY", "Lottery sales system (betting platform)", "Into the FAS",
                    "Daily: the sales of the business date per game, outlet and draw, with commissions; the prizes won in its draws",
                    "Revenue and receivables: sales and prize uploads (approved by another person) that set up what each outlet owes and split the "
                            + "revenue among the funds",
                    List.of(new RecordSpec("SALES", "Sales", "An outlet's sales of one game for one draw on the business date", "grossSales", "outletCode",
                                    List.of(f("outletCode", Kind.CODE, true, 30, "Outlet (agency) code"),
                                            f("gameCode", Kind.CODE, true, 30, "Game code as the FAS has it"),
                                            f("drawDate", Kind.DATE, true, 10, "Draw the tickets are for (later than the business date: advance sales)"),
                                            f("drawNo", Kind.TEXT, false, 20, "Draw number"),
                                            f("grossSales", Kind.AMOUNT, true, 20, "Gross sales"),
                                            f("commission", Kind.AMOUNT, true, 20, "The outlet's commission"),
                                            f("netDue", Kind.AMOUNT, true, 20, "Gross sales less commission, due from the outlet"))),
                            new RecordSpec("PRIZE", "Prize", "A winning ticket of a draw", "amount", "prizeRef", List.of(
                                    f("prizeRef", Kind.TEXT, true, 60, "Unique reference of the winning ticket"),
                                    f("gameCode", Kind.CODE, true, 30, "Game code"),
                                    f("drawDate", Kind.DATE, true, 10, "Draw date"),
                                    f("tier", Kind.TEXT, false, 60, "Prize tier, e.g. jackpot, second prize"),
                                    f("branchCode", Kind.CODE, false, 30, "Branch where the ticket was sold"),
                                    f("amount", Kind.AMOUNT, true, 20, "Prize amount"))))));

    static Optional<FeedFormat> format(String feed) {
        return FORMATS.stream().filter(f -> f.feed().equals(feed)).findFirst();
    }

    static Optional<RecordSpec> spec(String feed, String recordType) {
        return format(feed).flatMap(f -> f.records().stream().filter(r -> r.type().equals(recordType)).findFirst());
    }

    /** The record's amount (its control-total field), or null. */
    static BigDecimal amount(String feed, Map<String, String> record) {
        var spec = spec(feed, record.getOrDefault("recordType", ""));
        if (spec.isEmpty() || spec.get().amountField() == null) {
            return null;
        }
        return decimal(record.get(spec.get().amountField()));
    }

    static BigDecimal decimal(String v) {
        if (v == null || v.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(v.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** The format checks of one record: its type, its ID, each field's presence, type and length. */
    static List<String> check(String feed, Map<String, String> record) {
        var errors = new ArrayList<String>();
        var type = record.getOrDefault("recordType", "");
        var spec = spec(feed, type);
        if (spec.isEmpty()) {
            errors.add("recordType " + (type.isBlank() ? "is missing" : type + " is not a record type of this feed"));
            return errors;
        }
        var id = record.getOrDefault("recordId", "");
        if (id.isBlank()) {
            errors.add("recordId is missing");
        } else if (id.length() > 100) {
            errors.add("recordId is longer than 100 characters");
        }
        for (var f : spec.get().fields()) {
            var v = record.get(f.name());
            if (v == null || v.isBlank()) {
                if (f.required()) {
                    errors.add(f.name() + " is required");
                }
                continue;
            }
            v = v.trim();
            if (v.length() > f.maxLength()) {
                errors.add(f.name() + " is longer than " + f.maxLength() + " characters");
            }
            switch (f.kind()) {
                case DATE -> {
                    try {
                        LocalDate.parse(v);
                    } catch (DateTimeParseException e) {
                        errors.add(f.name() + " " + v + " is not a date (yyyy-mm-dd)");
                    }
                }
                case AMOUNT -> {
                    var d = decimal(v);
                    if (d == null) {
                        errors.add(f.name() + " " + v + " is not an amount");
                    } else if (d.signum() < 0) {
                        errors.add(f.name() + " cannot be negative");
                    } else if (d.scale() > 2) {
                        errors.add(f.name() + " has more than two decimals");
                    }
                }
                case CODE -> {
                    if (!v.matches("[A-Za-z0-9._/-]+")) {
                        errors.add(f.name() + " " + v + " is not a code (letters, digits, '.', '_', '/', '-')");
                    }
                }
                case TEXT -> {
                }
            }
        }
        var unknown = new LinkedHashSet<>(record.keySet());
        unknown.remove("recordType");
        unknown.remove("recordId");
        spec.get().fields().forEach(f -> unknown.remove(f.name()));
        unknown.removeIf(k -> record.get(k) == null || record.get(k).isBlank());
        if (!unknown.isEmpty()) {
            errors.add("Fields not in the " + spec.get().name().toLowerCase(Locale.ROOT) + " format: " + String.join(", ", unknown));
        }
        return errors;
    }

    // --- encodings ---

    static String toJson(ObjectMapper json, Message m) {
        var root = new LinkedHashMap<String, Object>();
        root.put("messageId", m.messageId());
        root.put("system", m.system());
        root.put("businessDate", m.businessDate().toString());
        root.put("generatedAt", m.generatedAt() == null ? null : m.generatedAt().toString());
        root.put("recordCount", m.recordCount());
        root.put("controlTotal", m.controlTotal() == null ? null : m.controlTotal().toPlainString());
        root.put("records", m.records());
        try {
            return json.writerWithDefaultPrettyPrinter().writeValueAsString(root);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static Message fromJson(ObjectMapper json, String body) {
        JsonNode root;
        try {
            root = json.readTree(body);
        } catch (IOException e) {
            throw new IllegalArgumentException("The message is not valid JSON: " + e.getMessage());
        }
        if (root == null || !root.isObject()) {
            throw new IllegalArgumentException("The message is not a JSON object");
        }
        var records = new ArrayList<Map<String, String>>();
        var array = root.path("records");
        if (!array.isArray()) {
            throw new IllegalArgumentException("The message has no records array");
        }
        for (var r : array) {
            var map = new LinkedHashMap<String, String>();
            r.fields().forEachRemaining(e -> map.put(e.getKey(), e.getValue().isNull() ? null : e.getValue().asText()));
            records.add(map);
        }
        return new Message(text(root, "messageId"), text(root, "system"), date(text(root, "businessDate")),
                text(root, "generatedAt") == null ? null : Instant.parse(text(root, "generatedAt")),
                root.hasNonNull("recordCount") ? root.get("recordCount").asInt() : null, decimal(text(root, "controlTotal")), records);
    }

    static String toCsv(Message m) {
        var columns = new ArrayList<String>(List.of("recordType", "recordId"));
        for (var r : m.records()) {
            r.keySet().forEach(k -> {
                if (!columns.contains(k)) {
                    columns.add(k);
                }
            });
        }
        var out = new java.io.StringWriter();
        // the header lines start with # unquoted (a CSV printer would quote a leading #)
        java.util.function.BiConsumer<String, String> head = (k, v) -> out.write("#" + k + "," + CSVFormat.DEFAULT.format(v == null ? "" : v) + "\r\n");
        head.accept("messageId", m.messageId());
        head.accept("system", m.system());
        head.accept("businessDate", m.businessDate().toString());
        head.accept("generatedAt", m.generatedAt() == null ? "" : m.generatedAt().toString());
        head.accept("recordCount", m.recordCount() == null ? "" : m.recordCount().toString());
        head.accept("controlTotal", m.controlTotal() == null ? "" : m.controlTotal().toPlainString());
        try (var p = new CSVPrinter(out, CSVFormat.DEFAULT)) {
            p.printRecord(columns);
            for (var r : m.records()) {
                var row = new ArrayList<String>();
                columns.forEach(c -> row.add(r.getOrDefault(c, "")));
                p.printRecord(row);
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return out.toString();
    }

    static Message fromCsv(String body) {
        var header = new LinkedHashMap<String, String>();
        List<String> columns = null;
        var records = new ArrayList<Map<String, String>>();
        try (var parser = CSVFormat.DEFAULT.parse(new StringReader(body))) {
            for (var rec : parser) {
                if (rec.size() == 0 || rec.size() == 1 && rec.get(0).isBlank()) {
                    continue;
                }
                var first = rec.get(0);
                if (columns == null && first.startsWith("#")) {
                    header.put(first.substring(1), rec.size() > 1 ? rec.get(1) : "");
                } else if (columns == null) {
                    columns = new ArrayList<>();
                    rec.forEach(columns::add);
                } else {
                    var map = new LinkedHashMap<String, String>();
                    for (int i = 0; i < columns.size(); i++) {
                        var v = i < rec.size() ? rec.get(i) : "";
                        if (!v.isEmpty()) {
                            map.put(columns.get(i), v);
                        }
                    }
                    records.add(map);
                }
            }
        } catch (IOException | IllegalStateException e) {
            throw new IllegalArgumentException("The message is not valid CSV: " + e.getMessage());
        }
        var count = header.getOrDefault("recordCount", "");
        return new Message(blankToNull(header.get("messageId")), blankToNull(header.get("system")), date(header.get("businessDate")),
                blankToNull(header.get("generatedAt")) == null ? null : Instant.parse(header.get("generatedAt")),
                count.isBlank() ? null : Integer.valueOf(count.trim()), decimal(header.get("controlTotal")), records);
    }

    private static String text(JsonNode n, String field) {
        return n.hasNonNull(field) ? n.get(field).asText() : null;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static LocalDate date(String s) {
        if (s == null || s.isBlank()) {
            throw new IllegalArgumentException("The message has no businessDate");
        }
        try {
            return LocalDate.parse(s.trim());
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("businessDate " + s + " is not a date (yyyy-mm-dd)");
        }
    }
}
