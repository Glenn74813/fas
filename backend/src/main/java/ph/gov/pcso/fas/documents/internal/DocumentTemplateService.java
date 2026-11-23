package ph.gov.pcso.fas.documents.internal;

import java.sql.Types;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.documents.DocumentDataSource;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * PCSO's printed documents (TOR 1.22): one approved template per document type, versioned. A new version is proposed by
 * one person ({@value #MANAGE}) and approved by another ({@value #WORKFLOW}); approval supersedes the version in use and
 * keeps every version on record. Printing fills the approved template from the module that owns the document (a
 * {@link DocumentDataSource}, which checks the reader's access) and logs the copy, so reprints are marked.
 */
@Service
class DocumentTemplateService {

    static final String READ = "doc:template:read";
    static final String MANAGE = "doc:template:manage";
    static final String WORKFLOW = "DOC_TEMPLATE";

    private final List<DocumentDataSource> sources;
    private final JdbcClient jdbc;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final DocumentSignatories signatories;
    private final BirHeader bir;

    DocumentTemplateService(List<DocumentDataSource> sources, JdbcClient jdbc, WorkflowApi workflow, AccessGuard access, CurrentUser currentUser,
            UserDirectory users, BusinessClock clock, AuditTrail audit, DocumentSignatories signatories, BirHeader bir) {
        this.signatories = signatories;
        this.bir = bir;
        this.sources = sources;
        this.jdbc = jdbc;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
    }

    record TypeView(String code, String name, String refHint, List<String> fields, Integer approvedVersion, boolean pending) {
    }

    /** @param excelFileName the version's Excel layout, if it has one */
    record VersionView(UUID id, String documentType, int versionNo, String name, String body, String changeNote, String status, String preparedBy,
            Instant preparedAt, String decidedBy, Instant decidedAt, String decisionReason, String excelFileName) {
    }

    /**
     * @param excelLayout   the report's own workbook (.xlsx, base64) for "Save as Excel"; null keeps the approved version's
     *                      layout, "" proposes the version without one
     * @param excelFileName its file name
     */
    record ProposeInput(String documentType, String name, String body, String changeNote, String excelLayout, String excelFileName) {

        ProposeInput(String documentType, String name, String body, String changeNote) {
            this(documentType, name, body, changeNote, null, null);
        }
    }

    /** A filled Excel layout. */
    record Workbook(String fileName, byte[] content) {
    }

    /** The printed document: HTML from the approved template, which copy this is, and whether it can be saved as Excel. */
    record Printed(String documentType, String ref, String templateName, int templateVersion, int copyNo, boolean reprint, String html, boolean excel) {
    }

    // --- templates ---

    public List<TypeView> types() {
        access.require(READ);
        return allTypes().stream().map(t -> new TypeView(t.code(), t.name(), t.refHint(), withSignatories(t.fields()),
                approved(t.code()).map(VersionView::versionNo).orElse(null), pending(t.code()))).toList();
    }

    public List<VersionView> versions(String documentType) {
        access.require(READ);
        return jdbc.sql(SELECT + " WHERE document_type = :t ORDER BY version_no DESC").param("t", type(documentType).code())
                .query((rs, n) -> view(rs)).list();
    }

    @Transactional
    public VersionView propose(ProposeInput in) {
        access.require(MANAGE);
        var t = type(in.documentType());
        if (in.name() == null || in.name().isBlank() || in.name().length() > 200) {
            throw new Errors.RuleViolation("REQUIRED", "Name the template (up to 200 characters)");
        }
        if (in.changeNote() == null || in.changeNote().isBlank() || in.changeNote().length() > 1000) {
            throw new Errors.RuleViolation("REQUIRED", "Say what changed and on whose authority (e.g. the COA circular or PCSO memo)");
        }
        if (in.body() != null && in.body().length() > 200_000) {
            throw new Errors.RuleViolation("TOO_LONG", "A template is limited to 200,000 characters");
        }
        var problems = TemplateRenderer.problems(in.body());
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("TEMPLATE_INVALID", "The template cannot be used",
                    problems.stream().map(p -> new DomainException.Violation("body", "INVALID", p)).toList());
        }
        if (pending(t.code())) {
            throw new Errors.Conflict("TEMPLATE_PENDING", "A version of the " + t.name() + " template is already waiting for approval");
        }
        byte[] excel;
        String excelName;
        if (in.excelLayout() == null) { // keep the layout in use
            excel = jdbc.sql("SELECT excel_layout FROM doc.template_version WHERE document_type = :t AND status = 'APPROVED'").param("t", t.code())
                    .query(byte[].class).optional().orElse(null);
            excelName = approved(t.code()).map(VersionView::excelFileName).orElse(null);
        } else if (in.excelLayout().isBlank()) {
            excel = null;
            excelName = null;
        } else {
            try {
                excel = java.util.Base64.getDecoder().decode(in.excelLayout().trim());
            } catch (IllegalArgumentException e) {
                throw new Errors.RuleViolation("EXCEL_INVALID", "The Excel layout could not be read; attach the .xlsx file again");
            }
            var excelProblems = ExcelTemplateRenderer.problems(excel);
            if (!excelProblems.isEmpty()) {
                throw new Errors.RuleViolation("EXCEL_INVALID", String.join("; ", excelProblems));
            }
            excelName = in.excelFileName() == null || in.excelFileName().isBlank() ? t.code() + ".xlsx"
                    : in.excelFileName().trim().replaceAll("[\\\\/:*?\"<>|]", "_");
            if (excelName.length() > 200) {
                excelName = excelName.substring(excelName.length() - 200);
            }
        }
        var next = jdbc.sql("SELECT COALESCE(MAX(version_no), 0) + 1 FROM doc.template_version WHERE document_type = :t").param("t", t.code())
                .query(Integer.class).single();
        var id = UUID.randomUUID();
        if (usesForm(in.body()) && excel == null) {
            throw new Errors.RuleViolation("EXCEL_REQUIRED", "A template that prints {{form}} prints the report's Excel layout; attach the workbook");
        }
        jdbc.sql("""
                INSERT INTO doc.template_version (public_id, document_type, version_no, name, body, change_note, status, prepared_by, prepared_at,
                                                  excel_layout, excel_file_name)
                VALUES (:id, :t, :v, :name, :body, :note, 'PENDING', :by, :at, :excel, :excelName)""")
                .param("id", id).param("t", t.code()).param("v", next).param("name", in.name().trim()).param("body", in.body())
                .param("note", in.changeNote().trim()).param("by", currentUser.requireId()).param("at", utc(clock.now()))
                .param("excel", new SqlParameterValue(Types.VARBINARY, excel)).param("excelName", new SqlParameterValue(Types.NVARCHAR, excelName)).update();
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, id.toString(), "Template " + t.name() + " version " + next + ": " + abbreviate(in.changeNote().trim()),
                null, null, null, null, Set.of()));
        audit.record(AuditEntry.of("documents", "templates", "TEMPLATE_PROPOSED").object("DocumentTemplate", id).transactionRef(t.code() + " v" + next)
                .reason(in.changeNote().trim()).build());
        return version(id);
    }

    @EventListener
    @Transactional
    void on(WorkflowEvents.InstanceCompleted e) {
        if (!WORKFLOW.equals(e.documentType())) {
            return;
        }
        var id = UUID.fromString(e.documentRef());
        var v = version(id);
        if (!v.status().equals("PENDING")) {
            return;
        }
        var approved = e.outcome() == WorkflowEvents.Outcome.APPROVED;
        if (approved) {
            jdbc.sql("UPDATE doc.template_version SET status = 'SUPERSEDED' WHERE document_type = :t AND status = 'APPROVED'").param("t", v.documentType()).update();
        }
        jdbc.sql("UPDATE doc.template_version SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :why WHERE public_id = :id")
                .param("s", approved ? "APPROVED" : "REJECTED").param("by", new SqlParameterValue(Types.BIGINT, e.actorUserId()))
                .param("at", utc(clock.now())).param("why", new SqlParameterValue(Types.NVARCHAR, e.reason() == null ? null
                        : e.reason().length() > 500 ? e.reason().substring(0, 500) : e.reason())).param("id", id).update();
        audit.record(AuditEntry.of("documents", "templates", approved ? "TEMPLATE_APPROVED" : "TEMPLATE_REJECTED").object("DocumentTemplate", id)
                .transactionRef(v.documentType() + " v" + v.versionNo()).reason(e.reason()).build());
    }

    /** A template body filled with the type's synthetic sample, for checking a draft before proposing it. */
    public String preview(String documentType, String body) {
        access.require(READ);
        var t = type(documentType);
        var problems = TemplateRenderer.problems(body);
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("TEMPLATE_INVALID", String.join("; ", problems));
        }
        var data = new HashMap<String, Object>(SAMPLE_SIGNATORIES);
        data.putAll(SAMPLE_BIR);
        data.putAll(source(t.code()).sample(t.code()));
        data.remove(DocumentDataSource.TRAIL);
        data.put("copyLabel", "SAMPLE — NOT A VALID DOCUMENT");
        if (usesForm(body)) {
            var layout = approved(t.code()).filter(v -> v.excelFileName() != null);
            if (layout.isEmpty()) {
                throw new Errors.RuleViolation("EXCEL_REQUIRED", "The " + t.name() + " has no approved Excel layout, so {{form}} has nothing to print");
            }
            return fill(body, layout.get().id(), data);
        }
        return TemplateRenderer.render(body, data);
    }

    // --- printing ---

    /** Fills the approved template with the document's data and logs the copy (an original first, then reprints). */
    @Transactional
    public Printed print(String documentType, String ref, Map<String, String> params) {
        var t = type(documentType);
        if (ref == null || ref.isBlank() || ref.length() > 400) {
            throw new Errors.RuleViolation("REQUIRED", "Say which document to print");
        }
        var template = approved(t.code()).orElseThrow(() -> new Errors.RuleViolation("NO_TEMPLATE",
                "No approved template for the " + t.name() + " yet; it is set up under Document templates"));
        var data = new HashMap<String, Object>(source(t.code()).data(t.code(), ref.trim(), params == null ? Map.of() : params));
        var trail = data.remove(DocumentDataSource.TRAIL);
        var copy = jdbc.sql("SELECT COUNT(*) FROM doc.print_log WHERE document_type = :t AND document_ref = :r").param("t", t.code())
                .param("r", ref.trim()).query(Integer.class).single() + 1;
        var templateId = jdbc.sql("SELECT id FROM doc.template_version WHERE public_id = :id").param("id", template.id()).query(Long.class).single();
        var printedBy = currentUser.requireId();
        jdbc.sql("""
                INSERT INTO doc.print_log (document_type, document_ref, template_version_id, copy_no, printed_by, printed_at)
                VALUES (:t, :r, :v, :c, :by, :at)""").param("t", t.code()).param("r", ref.trim()).param("v", templateId).param("c", copy)
                .param("by", printedBy).param("at", utc(clock.now())).update();
        data.put("copyNo", copy);
        data.put("reprint", copy > 1);
        data.put("copyLabel", copy > 1 ? "REPRINT — COPY " + copy : "ORIGINAL");
        data.put("printedBy", name(printedBy));
        bir.fields(clock.today()).forEach(data::putIfAbsent);
        if (trail instanceof DocumentDataSource.Trail tr) {
            signatories.of(tr).forEach(data::putIfAbsent);
        } else {
            data.putIfAbsent("preparedBy", name(printedBy));
            data.putIfAbsent("preparedOn", ph.gov.pcso.fas.documents.DocumentFormat.date(clock.today()));
        }
        data.put("printedAt", java.time.format.DateTimeFormatter.ofPattern("MM/dd/yyyy hh:mm a", Locale.ENGLISH)
                .format(LocalDateTime.ofInstant(clock.now(), java.time.ZoneId.of("Asia/Manila"))));
        audit.record(AuditEntry.of("documents", "printing", copy > 1 ? "DOCUMENT_REPRINTED" : "DOCUMENT_PRINTED").object(t.code(), ref.trim())
                .after(Map.of("template", template.name() + " v" + template.versionNo(), "copy", copy)).build());
        return new Printed(t.code(), ref.trim(), template.name(), template.versionNo(), copy, copy > 1, fill(template.body(), template.id(), data),
                template.excelFileName() != null);
    }

    // --- helpers ---

    /** The tag that prints the report's Excel layout, filled, as the page itself (an exact copy of the form). */
    static final String FORM = "form";
    private static final java.util.regex.Pattern FORM_TAG = java.util.regex.Pattern.compile("\\{\\{\\s*" + FORM + "\\s*}}");
    private static final String FORM_MARK = "\u0001FAS-FORM\u0001";

    static boolean usesForm(String body) {
        return body != null && FORM_TAG.matcher(body).find();
    }

    /** A template body filled; {{form}} becomes the version's Excel layout filled with the same data and drawn as a page. */
    private String fill(String body, UUID versionId, Map<String, Object> data) {
        if (!usesForm(body)) {
            return TemplateRenderer.render(body, data);
        }
        var layout = jdbc.sql("SELECT excel_layout FROM doc.template_version WHERE public_id = :id").param("id", versionId).query(byte[].class).optional()
                .orElse(null);
        var form = layout == null ? "" : ExcelHtml.render(ExcelTemplateRenderer.render(layout, data));
        var withMark = new HashMap<>(data);
        withMark.put(FORM, FORM_MARK);
        return TemplateRenderer.render(body, withMark).replace(FORM_MARK, form);
    }

    private static final Map<String, Object> SAMPLE_SIGNATORIES = Map.ofEntries(Map.entry("preparedBy", "Sample Preparer"), Map.entry("preparedOn", "10/28/2026"),
            Map.entry("submittedBy", "Sample Preparer"), Map.entry("submittedOn", "10/28/2026"), Map.entry("checkedBy", "Sample Checker"),
            Map.entry("checkedOn", "10/29/2026"), Map.entry("approvedBy", "Sample Approver"), Map.entry("approvedOn", "10/30/2026"),
            Map.entry("issuedBy", "Sample Issuer"), Map.entry("issuedOn", "10/30/2026"), Map.entry("acceptedBy", "Sample Acceptor"),
            Map.entry("acceptedOn", "10/30/2026"), Map.entry("postedBy", "Sample Approver"), Map.entry("postedOn", "10/30/2026"),
            Map.entry("approvals", List.of(Map.of("step", "Sample step", "name", "Sample Approver", "date", "10/30/2026"))));

    private static final Map<String, Object> SAMPLE_BIR = Map.of("taxpayerName", "Sample Registered Name", "taxpayerAddress", "Sample registered address",
            "taxpayerTin", "VAT REG TIN 000-000-000-00000", "softwareName", BirHeader.SOFTWARE, "softwareVersion", "sample", "acNumber", "SAMPLE-AC-0000",
            "acDate", "01/01/2026", "invoiceSeries", "Sample series 000001–999999");

    private static List<String> withSignatories(List<String> fields) {
        var out = new ArrayList<>(fields);
        DocumentDataSource.SIGNATORY_FIELDS.stream().filter(f -> !out.contains(f)).forEach(out::add);
        DocumentDataSource.BIR_FIELDS.stream().filter(f -> !out.contains(f)).forEach(out::add);
        return out;
    }

    // --- electronic copy ---

    record Csv(String fileName, String content) {

        /** The type's main list ("rows[a, b]", "lines[…]", or "groups[name, rows[…]]") and its columns. */
        static Map.Entry<String, List<String>> listOf(List<String> fields) {
            for (var f : fields) {
                var m = java.util.regex.Pattern.compile("^(rows|lines|groups|items|entries)\\[(.*)]$").matcher(f.trim());
                if (m.matches()) {
                    var inner = m.group(2);
                    var nested = java.util.regex.Pattern.compile("([A-Za-z0-9_]+)\\[([^\\]]*)]").matcher(inner);
                    var cols = new ArrayList<String>();
                    if (nested.find()) { // groups: the group's name, then the nested row's columns
                        for (var c : inner.substring(0, nested.start()).split(",")) {
                            if (!c.isBlank() && !c.contains(".")) {
                                cols.add(c.trim());
                            }
                        }
                        for (var c : nested.group(2).split(",")) {
                            cols.add(c.trim());
                        }
                    } else {
                        for (var c : inner.split(",")) {
                            cols.add(c.trim());
                        }
                    }
                    return Map.entry(m.group(1), cols);
                }
            }
            return null;
        }

        /** Rows of a list; a group's rows each carry the group's own fields. */
        @SuppressWarnings("unchecked")
        static List<Map<String, Object>> flatten(List<Map<String, Object>> rows, List<String> columns) {
            var out = new ArrayList<Map<String, Object>>();
            for (var r : rows) {
                var nested = r.values().stream().filter(v -> v instanceof List).findFirst();
                if (nested.isPresent()) {
                    for (var inner : (List<Map<String, Object>>) nested.get()) {
                        var m = new HashMap<String, Object>(r);
                        m.putAll(inner);
                        out.add(m);
                    }
                } else {
                    out.add(r);
                }
            }
            return out;
        }
    }

    /**
     * The document's lines as CSV (RMC 5-2021 Annex B item 5): the BIR header (taxpayer, TIN, software and version, who
     * generated it and when) then one row per line, in the order the type declares its fields. Audited.
     */
    @Transactional
    public Csv export(String documentType, String ref, Map<String, String> params) {
        var t = type(documentType);
        if (ref == null || ref.isBlank() || ref.length() > 400) {
            throw new Errors.RuleViolation("REQUIRED", "Say which document to export");
        }
        var data = new HashMap<String, Object>(source(t.code()).data(t.code(), ref.trim(), params == null ? Map.of() : params));
        data.remove(DocumentDataSource.TRAIL);
        var header = bir.fields(clock.today());
        var by = name(currentUser.requireId());
        var at = java.time.format.DateTimeFormatter.ofPattern("MM/dd/yyyy hh:mm a", Locale.ENGLISH)
                .format(LocalDateTime.ofInstant(clock.now(), java.time.ZoneId.of("Asia/Manila")));
        var sb = new StringBuilder();
        line(sb, t.name());
        line(sb, "Taxpayer", header.get("taxpayerName"));
        line(sb, "Registered address", header.get("taxpayerAddress"));
        line(sb, "TIN", header.get("taxpayerTin"));
        line(sb, "Software", BirHeader.SOFTWARE + " " + header.get("softwareVersion"));
        line(sb, "Generated by", by);
        line(sb, "Generated on", at);
        line(sb, "Reference", ref.trim());
        sb.append("\r\n");
        var list = Csv.listOf(t.fields());
        if (list != null) {
            @SuppressWarnings("unchecked")
            var rows = (List<Map<String, Object>>) data.getOrDefault(list.getKey(), List.of());
            var columns = list.getValue();
            line(sb, columns.toArray());
            for (var r : Csv.flatten(rows, columns)) {
                if (r.values().stream().allMatch(v -> v == null || v.toString().isEmpty())) {
                    continue;
                }
                line(sb, columns.stream().map(c -> r.get(c)).toArray());
            }
        } else {
            line(sb, "Field", "Value");
            data.forEach((k, v) -> {
                if (!(v instanceof List) && !(v instanceof Map)) {
                    line(sb, k, v);
                }
            });
        }
        audit.record(AuditEntry.of("documents", "printing", "DOCUMENT_EXPORTED").object(t.code(), ref.trim()).build());
        return new Csv(t.code().toLowerCase(Locale.ROOT) + "-" + ref.trim().replaceAll("[^A-Za-z0-9-]", "_") + ".csv", sb.toString());
    }

    /**
     * The document in the Excel layout of its approved template: PCSO's own workbook of the report, with the document's
     * data written into its cells (as the printed copy has them, with who prepared, checked and approved it and the BIR
     * header fields). An electronic copy, so it is audited as an export rather than logged as a printed copy.
     */
    @Transactional
    public Workbook excel(String documentType, String ref, Map<String, String> params) {
        var t = type(documentType);
        if (ref == null || ref.isBlank() || ref.length() > 400) {
            throw new Errors.RuleViolation("REQUIRED", "Say which document to export");
        }
        var template = approved(t.code()).filter(v -> v.excelFileName() != null).orElseThrow(() -> new Errors.RuleViolation("NO_EXCEL_LAYOUT",
                "The " + t.name() + " has no approved Excel layout yet; it is added to the report's template under Document templates"));
        var layout = jdbc.sql("SELECT excel_layout FROM doc.template_version WHERE public_id = :id").param("id", template.id()).query(byte[].class).single();
        var data = new HashMap<String, Object>(source(t.code()).data(t.code(), ref.trim(), params == null ? Map.of() : params));
        var trail = data.remove(DocumentDataSource.TRAIL);
        var by = currentUser.requireId();
        data.put("copyLabel", "ELECTRONIC COPY");
        data.put("printedBy", name(by));
        bir.fields(clock.today()).forEach(data::putIfAbsent);
        if (trail instanceof DocumentDataSource.Trail tr) {
            signatories.of(tr).forEach(data::putIfAbsent);
        } else {
            data.putIfAbsent("preparedBy", name(by));
            data.putIfAbsent("preparedOn", ph.gov.pcso.fas.documents.DocumentFormat.date(clock.today()));
        }
        data.put("printedAt", java.time.format.DateTimeFormatter.ofPattern("MM/dd/yyyy hh:mm a", Locale.ENGLISH)
                .format(LocalDateTime.ofInstant(clock.now(), java.time.ZoneId.of("Asia/Manila"))));
        var content = ExcelTemplateRenderer.render(layout, data);
        audit.record(AuditEntry.of("documents", "printing", "DOCUMENT_EXPORTED").object(t.code(), ref.trim())
                .after(Map.of("format", "Excel", "template", template.name() + " v" + template.versionNo())).build());
        return new Workbook(t.code().toLowerCase(Locale.ROOT) + "-" + ref.trim().replaceAll("[^A-Za-z0-9-]", "_") + ".xlsx", content);
    }

    /** A template version's Excel layout as it was proposed, for checking it before approving. */
    public Workbook layout(UUID versionId) {
        access.require(READ);
        var v = version(versionId);
        if (v.excelFileName() == null) {
            throw new Errors.NotFound("Excel layout of template version " + versionId);
        }
        var bytes = jdbc.sql("SELECT excel_layout FROM doc.template_version WHERE public_id = :id").param("id", versionId).query(byte[].class).single();
        return new Workbook(v.excelFileName(), bytes);
    }

    private static void line(StringBuilder sb, Object... cells) {
        for (int i = 0; i < cells.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            var v = cells[i] == null ? "" : cells[i].toString();
            if (!v.isEmpty() && "=+-@".indexOf(v.charAt(0)) >= 0 && !v.matches("-?[0-9,.]+")) {
                v = "'" + v; // keep a spreadsheet from reading the cell as a formula
            }
            sb.append(v.contains(",") || v.contains("\"") || v.contains("\n") ? "\"" + v.replace("\"", "\"\"") + "\"" : v);
        }
        sb.append("\r\n");
    }

    private List<DocumentDataSource.DocumentType> allTypes() {
        var all = new ArrayList<DocumentDataSource.DocumentType>();
        sources.forEach(s -> all.addAll(s.documentTypes()));
        all.sort(Comparator.comparing(DocumentDataSource.DocumentType::name));
        return all;
    }

    private DocumentDataSource.DocumentType type(String code) {
        var c = code == null ? "" : code.trim().toUpperCase(Locale.ROOT);
        return allTypes().stream().filter(t -> t.code().equals(c)).findFirst().orElseThrow(() -> new Errors.NotFound("Document type " + code));
    }

    private DocumentDataSource source(String code) {
        return sources.stream().filter(s -> s.documentTypes().stream().anyMatch(t -> t.code().equals(code))).findFirst().orElseThrow();
    }

    Optional<VersionView> approved(String documentType) {
        return jdbc.sql(SELECT + " WHERE document_type = :t AND status = 'APPROVED'").param("t", documentType).query((rs, n) -> view(rs)).optional();
    }

    private boolean pending(String documentType) {
        return jdbc.sql("SELECT COUNT(*) FROM doc.template_version WHERE document_type = :t AND status = 'PENDING'").param("t", documentType)
                .query(Long.class).single() > 0;
    }

    private VersionView version(UUID id) {
        return jdbc.sql(SELECT + " WHERE public_id = :id").param("id", id).query((rs, n) -> view(rs)).optional()
                .orElseThrow(() -> new Errors.NotFound("Template version " + id));
    }

    private static final String SELECT = """
            SELECT public_id, document_type, version_no, name, body, change_note, status, prepared_by, prepared_at, decided_by, decided_at, decision_reason,
                   excel_file_name
            FROM doc.template_version""";

    private VersionView view(java.sql.ResultSet rs) throws java.sql.SQLException {
        var decidedBy = rs.getObject(10) == null ? null : rs.getLong(10);
        var decidedAt = rs.getObject(11, LocalDateTime.class);
        return new VersionView(rs.getObject(1, UUID.class), rs.getString(2), rs.getInt(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7),
                name(rs.getLong(8)), rs.getObject(9, LocalDateTime.class).toInstant(ZoneOffset.UTC), name(decidedBy),
                decidedAt == null ? null : decidedAt.toInstant(ZoneOffset.UTC), rs.getString(12), rs.getString(13));
    }

    private String name(Long userId) {
        return userId == null ? null : users.find(userId).map(UserDirectory.UserRef::displayName).orElse("#" + userId);
    }

    private static String abbreviate(String s) {
        return s.length() <= 80 ? s : s.substring(0, 79) + "…";
    }

    private static LocalDateTime utc(Instant i) {
        return LocalDateTime.ofInstant(i, ZoneOffset.UTC);
    }
}
