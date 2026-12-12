package ph.gov.pcso.fas.imports.internal;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import ph.gov.pcso.fas.imports.ImportType;
import ph.gov.pcso.fas.imports.UploadCodeList;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The required format of each upload type (TOR 9.3): its columns with data type, length and whether they are
 * mandatory, the codes a column accepts, sample rows, the details that can be stated with an upload, and the version of
 * the format. A new version is recorded whenever a type's columns change; uploads keep the version they were checked
 * against and the earlier versions stay on record.
 */
@Service
class UploadFormats {

    private static final Logger log = LoggerFactory.getLogger(UploadFormats.class);
    static final int MAX_CODES = 2000;

    private final Map<String, ImportType> types;
    private final List<UploadCodeList> codeLists;
    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final BusinessClock clock;
    private final AccessGuard access;
    private final Map<String, Version> current = new ConcurrentHashMap<>();

    UploadFormats(List<ImportType> types, List<UploadCodeList> codeLists, JdbcClient jdbc, ObjectMapper json, BusinessClock clock,
            AccessGuard access) {
        this.types = types.stream().collect(Collectors.toMap(ImportType::code, Function.identity()));
        this.codeLists = codeLists;
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
        this.access = access;
    }

    /** One version of a type's format: its number, when it came into use and its columns. */
    record Version(int versionNo, Instant effectiveAt, List<ImportType.Column> columns) {
    }

    /** A column of the format with the name of the code list its values come from, if any. */
    record FormatColumn(String name, boolean required, String dataType, int maxLength, String description, String codeList) {
    }

    record CodeListView(String name, List<String> columns, List<UploadCodeList.Code> codes, boolean truncated) {
    }

    /** A detail that can be stated with an upload of this type, and what it does. */
    record DetailField(String field, String label, String effect) {
    }

    record FormatView(String code, String name, int version, Instant effectiveAt, List<FormatColumn> columns, boolean financial,
            String controlTotalColumn, String periodColumn, List<DetailField> details, List<Map<String, String>> sampleRows,
            List<CodeListView> codeLists, List<VersionView> versions, List<UploadCodeList.Code> funds, List<UploadCodeList.Code> offices) {
    }

    record VersionView(int version, Instant effectiveAt, List<String> columns, List<String> changes) {
    }

    @EventListener(ApplicationReadyEvent.class)
    void registerAll() {
        for (var t : types.values()) {
            try {
                version(t);
            } catch (RuntimeException e) {
                log.warn("Could not record the format version of upload type {}", t.code(), e);
            }
        }
    }

    /** The current version of the type's format, recording a new one if its columns changed. */
    Version version(ImportType type) {
        var cached = current.get(type.code());
        var spec = spec(type);
        var sha = sha256(spec);
        if (cached != null && sha.equals(sha256(specOf(cached.columns())))) {
            return cached;
        }
        var latest = latest(type.code());
        if (latest != null && latest.sha().equals(sha)) {
            var v = new Version(latest.versionNo(), latest.effectiveAt(), type.columns());
            current.put(type.code(), v);
            return v;
        }
        int next = latest == null ? 1 : latest.versionNo() + 1;
        var now = clock.now();
        try {
            jdbc.sql("""
                    INSERT INTO imp.import_format (type_code, version_no, spec_sha256, columns_json, effective_at)
                    VALUES (:t, :v, :sha, :cols, :at)""").param("t", type.code()).param("v", next).param("sha", sha).param("cols", spec)
                    .param("at", LocalDateTime.ofInstant(now, ZoneOffset.UTC)).update();
        } catch (DataIntegrityViolationException raced) {
            // another node recorded it first
            var again = latest(type.code());
            if (again != null) {
                var v = new Version(again.versionNo(), again.effectiveAt(), type.columns());
                current.put(type.code(), v);
                return v;
            }
            throw raced;
        }
        var v = new Version(next, now, type.columns());
        current.put(type.code(), v);
        return v;
    }

    private record Stored(int versionNo, String sha, Instant effectiveAt, String columnsJson) {
    }

    private Stored latest(String typeCode) {
        return jdbc.sql("SELECT TOP 1 version_no, spec_sha256, effective_at, columns_json FROM imp.import_format WHERE type_code = :t ORDER BY version_no DESC")
                .param("t", typeCode).query((rs, n) -> new Stored(rs.getInt(1), rs.getString(2).trim(),
                        rs.getObject(3, LocalDateTime.class).toInstant(ZoneOffset.UTC), rs.getString(4))).optional().orElse(null);
    }

    /** The published format of a type: what a file must hold, with codes, samples and the version history. */
    FormatView format(String typeCode) {
        var type = type(typeCode);
        var v = version(type);
        var lists = codeLists(type);
        var listByColumn = new LinkedHashMap<String, String>();
        lists.forEach(l -> l.columns().forEach(c -> listByColumn.put(c, l.name())));
        var columns = type.columns().stream().map(c -> new FormatColumn(c.name(), c.required(), dataType(c.type()), c.maxLength(), c.description(),
                listByColumn.get(c.name()))).toList();
        return new FormatView(type.code(), type.name(), v.versionNo(), v.effectiveAt(), columns, type.financial(), type.controlTotalColumn().orElse(null),
                type.periodColumn().orElse(null), details(type), samples(type, lists), lists, versions(typeCode), codesOf("fund_code"),
                codesOf("org_unit_code"));
    }

    /** The codes of the list that covers {@code column}, for the fund and office stated with any upload. */
    List<UploadCodeList.Code> codesOf(String column) {
        for (var list : codeLists) {
            if (list.columns().contains(column)) {
                try {
                    var codes = list.codes();
                    return codes.size() > MAX_CODES ? codes.subList(0, MAX_CODES) : codes;
                } catch (RuntimeException e) {
                    log.warn("Code list {} could not be read", list.name(), e);
                }
            }
        }
        return List.of();
    }

    /** Every version of the type's format, newest first, with what changed from the one before. */
    List<VersionView> versions(String typeCode) {
        type(typeCode);
        var stored = jdbc.sql("SELECT version_no, effective_at, columns_json FROM imp.import_format WHERE type_code = :t ORDER BY version_no")
                .param("t", typeCode).query((rs, n) -> new Stored(rs.getInt(1), null, rs.getObject(2, LocalDateTime.class).toInstant(ZoneOffset.UTC),
                        rs.getString(3))).list();
        var out = new ArrayList<VersionView>();
        List<Map<String, Object>> before = null;
        for (var s : stored) {
            var cols = parse(s.columnsJson());
            var changes = new ArrayList<String>();
            if (before == null) {
                changes.add("First recorded version");
            } else {
                var old = before.stream().collect(Collectors.toMap(m -> String.valueOf(m.get("name")), m -> m, (a, b) -> a, LinkedHashMap::new));
                var now = cols.stream().collect(Collectors.toMap(m -> String.valueOf(m.get("name")), m -> m, (a, b) -> a, LinkedHashMap::new));
                now.forEach((name, m) -> {
                    if (!old.containsKey(name)) {
                        changes.add("Added column " + name);
                    } else if (!old.get(name).equals(m)) {
                        changes.add("Changed column " + name);
                    }
                });
                old.keySet().stream().filter(n -> !now.containsKey(n)).forEach(n -> changes.add("Removed column " + n));
            }
            out.add(new VersionView(s.versionNo(), s.effectiveAt(), cols.stream().map(m -> String.valueOf(m.get("name"))).toList(), changes));
            before = cols;
        }
        java.util.Collections.reverse(out);
        return out;
    }

    /** The code lists of the columns of a type (funds, offices, accounts …). */
    List<CodeListView> codeLists(ImportType type) {
        var names = type.columns().stream().map(ImportType.Column::name).toList();
        var out = new ArrayList<CodeListView>();
        for (var list : codeLists) {
            var cols = names.stream().filter(n -> list.columns().contains(n)).toList();
            if (cols.isEmpty()) {
                continue;
            }
            List<UploadCodeList.Code> codes;
            try {
                codes = list.codes();
            } catch (RuntimeException e) {
                log.warn("Code list {} could not be read", list.name(), e);
                codes = List.of();
            }
            out.add(new CodeListView(list.name(), cols, codes.size() > MAX_CODES ? codes.subList(0, MAX_CODES) : codes, codes.size() > MAX_CODES));
        }
        return out;
    }

    /** Whether {@code code} is in a code list of {@code column} (true when no list covers the column). */
    boolean known(String column, String code) {
        var any = false;
        for (var list : codeLists) {
            if (list.columns().contains(column)) {
                any = true;
                if (list.codes().stream().anyMatch(c -> c.code().equalsIgnoreCase(code))) {
                    return true;
                }
            }
        }
        return !any;
    }

    /** The details that can be stated with an upload of this type and what each does to the file. */
    static List<DetailField> details(ImportType type) {
        var names = type.columns().stream().map(c -> c.name().toLowerCase(Locale.ROOT)).toList();
        var fund = names.stream().filter(UploadDetails.FUND_COLUMNS::contains).findFirst();
        var office = names.stream().filter(UploadDetails.OFFICE_COLUMNS::contains).findFirst();
        var out = new ArrayList<DetailField>();
        out.add(new DetailField("reference", "Your reference", "Kept with the upload and shown in the upload history, e.g. the transmittal or batch number"));
        out.add(new DetailField("period", "Period covered (yyyy-mm)", type.periodColumn().map(c -> "Every row's " + c + " must fall in this month")
                .orElse("Kept with the upload; this kind of file has no date column to check")));
        out.add(new DetailField("fundCode", "Fund", fund.map(c -> "Fills blank " + c + " cells; every other " + c + " must be this fund")
                .orElse("Kept with the upload (this kind of file has no fund column)")));
        out.add(new DetailField("officeCode", "Office", office.map(c -> "Fills blank " + c + " cells; every other " + c + " must be this office")
                .orElse("Kept with the upload (this kind of file has no office column)")));
        out.add(new DetailField("remarks", "Remarks", "Kept with the upload and shown to the approver"));
        return out;
    }

    /** The type's own sample rows, or one illustrative row made from the column types and code lists. */
    List<Map<String, String>> samples(ImportType type, List<CodeListView> lists) {
        var own = type.sampleRows();
        if (own != null && !own.isEmpty()) {
            return own;
        }
        var firstCode = new LinkedHashMap<String, String>();
        lists.forEach(l -> l.columns().forEach(c -> {
            if (!l.codes().isEmpty()) {
                firstCode.putIfAbsent(c, l.codes().get(0).code());
            }
        }));
        var today = clock.today();
        var row = new LinkedHashMap<String, String>();
        for (var c : type.columns()) {
            String v = switch (c.type()) {
                case DATE -> today.toString();
                case DECIMAL -> "1000.00";
                case INTEGER -> "1";
                case CODE -> firstCode.getOrDefault(c.name(), "CODE-1");
                case TEXT -> firstCode.getOrDefault(c.name(), c.required() ? "Sample " + c.name().replace('_', ' ') : "");
            };
            if (v.length() > c.maxLength()) {
                v = v.substring(0, c.maxLength());
            }
            row.put(c.name(), v);
        }
        return List.of(row);
    }

    /** Adds the Sample, Code lists and Format sheets to a type's Excel template (after the data sheet). */
    void addSheets(XSSFWorkbook wb, ImportType type, CellStyle bold) {
        var v = version(type);
        var lists = codeLists(type);
        var sample = wb.createSheet("Sample");
        var cols = type.columns();
        var head = sample.createRow(0);
        for (int i = 0; i < cols.size(); i++) {
            var cell = head.createCell(i);
            cell.setCellValue(cols.get(i).name());
            cell.setCellStyle(bold);
            sample.setColumnWidth(i, 20 * 256);
        }
        var rows = samples(type, lists);
        for (int r = 0; r < rows.size(); r++) {
            var row = sample.createRow(r + 1);
            for (int i = 0; i < cols.size(); i++) {
                row.createCell(i).setCellValue(rows.get(r).getOrDefault(cols.get(i).name(), ""));
            }
        }
        sample.createRow(rows.size() + 2).createCell(0).setCellValue("Illustration only: copy the layout to the first sheet with your own data.");
        var codes = wb.createSheet("Code lists");
        var ch = codes.createRow(0);
        String[] titles = {"List", "Columns", "Code", "Name"};
        for (int i = 0; i < titles.length; i++) {
            var cell = ch.createCell(i);
            cell.setCellValue(titles[i]);
            cell.setCellStyle(bold);
        }
        int r = 1;
        for (var l : lists) {
            for (var c : l.codes()) {
                var row = codes.createRow(r++);
                row.createCell(0).setCellValue(l.name());
                row.createCell(1).setCellValue(String.join(", ", l.columns()));
                row.createCell(2).setCellValue(c.code());
                row.createCell(3).setCellValue(c.name() == null ? "" : c.name());
            }
        }
        if (lists.isEmpty()) {
            codes.createRow(1).createCell(0).setCellValue("No column of this template takes its values from a code list; see the descriptions.");
        }
        var format = wb.createSheet("Format");
        var lines = new ArrayList<String[]>();
        lines.add(new String[] {"Upload type", type.name()});
        lines.add(new String[] {"Format version", Integer.toString(v.versionNo())});
        lines.add(new String[] {"In use since (UTC)", v.effectiveAt().toString()});
        lines.add(new String[] {"Files accepted", ".xlsx (first sheet) or .csv (UTF-8, comma-separated), header row first"});
        lines.add(new String[] {"", ""});
        lines.add(new String[] {"Details you can state when uploading", ""});
        for (var d : details(type)) {
            lines.add(new String[] {d.label(), d.effect()});
        }
        for (int i = 0; i < lines.size(); i++) {
            var row = format.createRow(i);
            row.createCell(0).setCellValue(lines.get(i)[0]);
            row.createCell(1).setCellValue(lines.get(i)[1]);
            if (i == 5) {
                row.getCell(0).setCellStyle(bold);
            }
        }
        format.setColumnWidth(0, 40 * 256);
        format.setColumnWidth(1, 100 * 256);
    }

    /** The sample rows as CSV, under the template's header. */
    String sampleCsv(String typeCode) throws IOException {
        var type = type(typeCode);
        var out = new StringWriter();
        try (var csv = new CSVPrinter(out, CSVFormat.DEFAULT)) {
            var names = type.columns().stream().map(ImportType.Column::name).toList();
            csv.printRecord(names);
            for (var row : samples(type, codeLists(type))) {
                csv.printRecord(names.stream().map(n -> row.getOrDefault(n, "")).toList());
            }
        }
        return out.toString();
    }

    void requireReadable(ImportType type) {
        if (!access.can(type.requiredPermission(), AccessGuard.Scope.ANY) && !access.can(ImportService.READ_ALL, AccessGuard.Scope.ANY)) {
            access.require(type.requiredPermission());
        }
    }

    ImportType type(String code) {
        var t = types.get(code);
        if (t == null) {
            throw new Errors.NotFound("Import type " + code);
        }
        return t;
    }

    static String dataType(ImportType.ColumnType t) {
        return switch (t) {
            case TEXT -> "Text";
            case CODE -> "Code (A-Z, 0-9, _ and -)";
            case DECIMAL -> "Amount or number with decimals";
            case INTEGER -> "Whole number";
            case DATE -> "Date (yyyy-mm-dd)";
        };
    }

    private String spec(ImportType type) {
        return specOf(type.columns());
    }

    private String specOf(List<ImportType.Column> columns) {
        var list = new ArrayList<Map<String, Object>>();
        for (var c : columns) {
            var m = new LinkedHashMap<String, Object>();
            m.put("name", c.name());
            m.put("required", c.required());
            m.put("type", c.type().name());
            m.put("maxLength", c.maxLength());
            m.put("description", c.description());
            list.add(m);
        }
        try {
            return json.writeValueAsString(list);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private List<Map<String, Object>> parse(String s) {
        try {
            return json.readValue(s, new com.fasterxml.jackson.core.type.TypeReference<List<Map<String, Object>>>() { });
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }

    static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
