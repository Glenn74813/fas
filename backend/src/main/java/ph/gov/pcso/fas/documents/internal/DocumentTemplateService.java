package ph.gov.pcso.fas.documents.internal;

import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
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
import ph.gov.pcso.fas.shared.text.VersionComparison;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * PCSO's printed documents (TOR 1.22): templates per document type, versioned. A new version is proposed by one person
 * ({@value #MANAGE}) and approved by another ({@value #WORKFLOW}); it takes effect on its effective date (shown as
 * scheduled until then), and every version stays on record. An earlier version comes back only as a new proposal that
 * copies it ({@link #restore}), through the same approval; a scheduled version can be retired before it takes effect.
 * Printing fills the version in force on the document's date from the module that owns the document (a
 * {@link DocumentDataSource}, which checks the reader's access) and logs the copy with the version used, so reprints
 * are marked. Two versions can be compared line by line ({@link #compare}).
 */
@Service
class DocumentTemplateService {

    static final String READ = "doc:template:read";
    static final String MANAGE = "doc:template:manage";
    static final String APPROVE = "doc:template:approve";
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

    /**
     * @param approvedVersion the version in force today
     * @param inForceFrom     the date it took effect
     * @param scheduled       approved versions that take effect later
     */
    record TypeView(String code, String name, String refHint, List<String> fields, Integer approvedVersion, boolean pending, LocalDate inForceFrom,
            List<Scheduled> scheduled) {
    }

    record Scheduled(int versionNo, LocalDate effectiveFrom) {
    }

    /**
     * @param status              PENDING, APPROVED (in force today), SCHEDULED (approved, takes effect later), SUPERSEDED,
     *                            REJECTED or RETIRED (withdrawn before it took effect)
     * @param effectiveFrom       the date an approved version takes effect (on a proposal, the date asked for; none means
     *                            "on approval")
     * @param restoredFromVersion the earlier version this one copies, when it was proposed as a restore
     * @param excelFileName       the version's Excel layout, if it has one
     */
    record VersionView(UUID id, String documentType, int versionNo, String name, String body, String changeNote, String status, String preparedBy,
            Instant preparedAt, String decidedBy, Instant decidedAt, String decisionReason, String excelFileName, LocalDate effectiveFrom,
            Integer restoredFromVersion, String retiredBy, Instant retiredAt, String retireReason) {
    }

    /** Restores an earlier version: a new proposal copying it, taking effect on {@code effectiveFrom} once approved. */
    record RestoreInput(LocalDate effectiveFrom, String changeNote) {
    }

    record RetireInput(String reason) {
    }

    /**
     * @param excelLayout   the report's own workbook (.xlsx, base64) for "Save as Excel"; null keeps the approved version's
     *                      layout, "" proposes the version without one
     * @param excelFileName its file name
     */
    record ProposeInput(String documentType, String name, String body, String changeNote, String excelLayout, String excelFileName, LocalDate effectiveFrom) {

        ProposeInput(String documentType, String name, String body, String changeNote, String excelLayout, String excelFileName) {
            this(documentType, name, body, changeNote, excelLayout, excelFileName, null);
        }

        ProposeInput(String documentType, String name, String body, String changeNote) {
            this(documentType, name, body, changeNote, null, null, null);
        }
    }

    /** A filled Excel layout. */
    record Workbook(String fileName, byte[] content) {
    }

    /**
     * The printed document: HTML from the template version in force on the document's date, which copy this is, and
     * whether it can be saved as Excel.
     */
    record Printed(String documentType, String ref, String templateName, int templateVersion, int copyNo, boolean reprint, String html, boolean excel,
            LocalDate documentDate, LocalDate templateEffectiveFrom) {
    }

    // --- templates ---

    public List<TypeView> types() {
        access.require(READ);
        var today = clock.today();
        var byType = new HashMap<String, List<Row>>();
        jdbc.sql(SELECT + " WHERE status IN ('APPROVED', 'SUPERSEDED') ORDER BY document_type, effective_from, version_no").query((rs, n) -> row(rs)).list()
                .forEach(r -> byType.computeIfAbsent(r.documentType(), k -> new ArrayList<>()).add(r));
        var pendingTypes = new java.util.HashSet<>(jdbc.sql("SELECT document_type FROM doc.template_version WHERE status = 'PENDING'").query(String.class).list());
        return allTypes().stream().map(t -> {
            var approved = byType.getOrDefault(t.code(), List.of());
            var now = inForce(approved, today, today);
            var scheduled = approved.stream().filter(r -> r.effectiveFrom().isAfter(today)).map(r -> new Scheduled(r.versionNo(), r.effectiveFrom())).toList();
            return new TypeView(t.code(), t.name(), t.refHint(), withSignatories(t.fields()), now.map(Row::versionNo).orElse(null), pendingTypes.contains(t.code()),
                    now.map(Row::effectiveFrom).orElse(null), scheduled);
        }).toList();
    }

    public List<VersionView> versions(String documentType) {
        access.require(READ);
        var code = type(documentType).code();
        var rows = jdbc.sql(SELECT + " WHERE document_type = :t AND version_no > 0 ORDER BY version_no DESC").param("t", code).query((rs, n) -> row(rs)).list();
        var current = inForceToday(code);
        return rows.stream().map(r -> view(r, current)).toList();
    }

    @Transactional
    public VersionView propose(ProposeInput in) {
        return propose(in, null);
    }

    private VersionView propose(ProposeInput in, Integer restoredFrom) {
        access.require(MANAGE);
        var t = type(in.documentType());
        if (in.effectiveFrom() != null && in.effectiveFrom().isBefore(clock.today())) {
            throw new Errors.RuleViolation("EFFECTIVE_DATE_PAST", "A template version takes effect today or later; documents already dated keep the version in force then");
        }
        if (in.name() == null || in.name().isBlank() || in.name().length() > 200) {
            throw new Errors.RuleViolation("REQUIRED", "Name the template (up to 200 characters)");
        }
        if (in.changeNote() == null || in.changeNote().isBlank() || in.changeNote().length() > 1000) {
            throw new Errors.RuleViolation("REQUIRED", "Say what changed and on whose authority (e.g. the COA circular or PCSO memo)");
        }
        if (in.body() != null && in.body().length() > 800_000) {
            throw new Errors.RuleViolation("TOO_LONG", "A template is limited to 800,000 characters");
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
            var current = approved(t.code());
            excel = current.isEmpty() ? null
                    : jdbc.sql("SELECT excel_layout FROM doc.template_version WHERE public_id = :id").param("id", current.get().id()).query(byte[].class)
                            .optional().orElse(null);
            excelName = current.map(VersionView::excelFileName).orElse(null);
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
                                                  excel_layout, excel_file_name, effective_from, restored_from_version)
                VALUES (:id, :t, :v, :name, :body, :note, 'PENDING', :by, :at, :excel, :excelName, :from, :restored)""")
                .param("id", id).param("t", t.code()).param("v", next).param("name", in.name().trim()).param("body", in.body())
                .param("note", in.changeNote().trim()).param("by", currentUser.requireId()).param("at", utc(clock.now()))
                .param("excel", new SqlParameterValue(Types.VARBINARY, excel)).param("excelName", new SqlParameterValue(Types.NVARCHAR, excelName))
                .param("from", new SqlParameterValue(Types.DATE, in.effectiveFrom() == null ? null : java.sql.Date.valueOf(in.effectiveFrom())))
                .param("restored", new SqlParameterValue(Types.INTEGER, restoredFrom)).update();
        var when = in.effectiveFrom() == null ? "" : " from " + ph.gov.pcso.fas.documents.DocumentFormat.date(in.effectiveFrom());
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, id.toString(), "Template " + t.name() + " version " + next
                + (restoredFrom == null ? "" : " (restores version " + restoredFrom + ")") + when + ": " + abbreviate(in.changeNote().trim()),
                null, null, null, null, Set.of()));
        audit.record(AuditEntry.of("documents", "templates", restoredFrom == null ? "TEMPLATE_PROPOSED" : "TEMPLATE_RESTORE_PROPOSED")
                .object("DocumentTemplate", id).transactionRef(t.code() + " v" + next).reason(in.changeNote().trim())
                .after(restoredFrom == null ? Map.of("effectiveFrom", String.valueOf(in.effectiveFrom()))
                        : Map.of("restores", "v" + restoredFrom, "effectiveFrom", String.valueOf(in.effectiveFrom())))
                .build());
        return version(id);
    }

    /**
     * Brings an earlier version back: a new proposal copying its name, template and Excel layout, which takes effect on
     * {@code effectiveFrom} (or on approval) once another person approves it. The version itself is not changed.
     */
    @Transactional
    public VersionView restore(UUID versionId, RestoreInput in) {
        access.require(MANAGE);
        var old = row(versionId);
        if (!Set.of("APPROVED", "SUPERSEDED", "RETIRED").contains(old.status())) {
            throw new Errors.RuleViolation("NOT_RESTORABLE", "Only a version that was approved can be restored; version " + old.versionNo() + " was "
                    + old.status().toLowerCase(Locale.ROOT));
        }
        var note = in == null || in.changeNote() == null || in.changeNote().isBlank() ? "" : in.changeNote().trim();
        if (note.isEmpty()) {
            throw new Errors.RuleViolation("REQUIRED", "Say why version " + old.versionNo() + " is brought back, and on whose authority");
        }
        var layout = old.excelFileName() == null ? ""
                : java.util.Base64.getEncoder().encodeToString(jdbc.sql("SELECT excel_layout FROM doc.template_version WHERE public_id = :id")
                        .param("id", versionId).query(byte[].class).single());
        var full = "Restores version " + old.versionNo() + ": " + note;
        return propose(new ProposeInput(old.documentType(), old.name(), old.body(), full.length() > 1000 ? full.substring(0, 1000) : full, layout,
                old.excelFileName(), in.effectiveFrom()), old.versionNo());
    }

    /**
     * Retires a scheduled version before it takes effect (an approver's decision, with the reason). A version already in
     * force is replaced by approving a new one, not retired, so documents always have the version they were printed with.
     */
    @Transactional
    public VersionView retire(UUID versionId, RetireInput in) {
        access.require(APPROVE);
        var v = row(versionId);
        if (!v.status().equals("APPROVED") || !v.effectiveFrom().isAfter(clock.today())) {
            throw new Errors.RuleViolation("NOT_SCHEDULED", "Only an approved version that has not yet taken effect can be retired; version " + v.versionNo()
                    + " is " + view(v, inForceToday(v.documentType())).status().toLowerCase(Locale.ROOT));
        }
        if (in == null || in.reason() == null || in.reason().isBlank() || in.reason().length() > 500) {
            throw new Errors.RuleViolation("REQUIRED", "Give the reason for retiring the version (up to 500 characters)");
        }
        jdbc.sql("UPDATE doc.template_version SET status = 'RETIRED', retired_by = :by, retired_at = :at, retire_reason = :why WHERE public_id = :id")
                .param("by", currentUser.requireId()).param("at", utc(clock.now())).param("why", in.reason().trim()).param("id", versionId).update();
        audit.record(AuditEntry.of("documents", "templates", "TEMPLATE_RETIRED").object("DocumentTemplate", versionId)
                .transactionRef(v.documentType() + " v" + v.versionNo()).reason(in.reason().trim())
                .after(Map.of("effectiveFrom", v.effectiveFrom().toString())).build());
        return version(versionId);
    }

    /** Two versions of a template side by side: what describes them, and the template line by line (TOR 1.22). */
    public VersionComparison compare(UUID leftId, UUID rightId) {
        access.require(READ);
        var a = row(leftId);
        var b = row(rightId);
        if (!a.documentType().equals(b.documentType())) {
            throw new Errors.RuleViolation("DIFFERENT_TEMPLATES", "Compare two versions of the same document's template");
        }
        var current = inForceToday(a.documentType());
        var l = view(a, current);
        var r = view(b, current);
        var fields = new ArrayList<String[]>();
        fields.add(new String[] {"Name", l.name(), r.name()});
        fields.add(new String[] {"Status", words(l.status()), words(r.status())});
        fields.add(new String[] {"Effective from", date(l.effectiveFrom()), date(r.effectiveFrom())});
        fields.add(new String[] {"What changed", l.changeNote(), r.changeNote()});
        fields.add(new String[] {"Restores version", l.restoredFromVersion() == null ? "" : l.restoredFromVersion().toString(),
                r.restoredFromVersion() == null ? "" : r.restoredFromVersion().toString()});
        fields.add(new String[] {"Excel layout", excelLabel(leftId, l.excelFileName()), excelLabel(rightId, r.excelFileName())});
        fields.add(new String[] {"Proposed by", l.preparedBy(), r.preparedBy()});
        fields.add(new String[] {"Approved or rejected by", l.decidedBy(), r.decidedBy()});
        return VersionComparison.of("Version " + l.versionNo(), "Version " + r.versionNo(), fields, l.body(), r.body());
    }

    /** The Excel layout's file name and a short fingerprint of its content, so a changed workbook shows. */
    private String excelLabel(UUID id, String fileName) {
        if (fileName == null) {
            return "None";
        }
        var bytes = jdbc.sql("SELECT excel_layout FROM doc.template_version WHERE public_id = :id").param("id", id).query(byte[].class).optional().orElse(null);
        if (bytes == null) {
            return fileName;
        }
        try {
            var hash = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
            return fileName + " (SHA-256 " + hash.substring(0, 12) + ")";
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String date(LocalDate d) {
        return d == null ? "" : ph.gov.pcso.fas.documents.DocumentFormat.date(d);
    }

    private static String words(String status) {
        return switch (status) {
            case "APPROVED" -> "In force";
            case "SCHEDULED" -> "Scheduled";
            case "PENDING" -> "Waiting for approval";
            case "SUPERSEDED" -> "Superseded";
            case "REJECTED" -> "Rejected";
            case "RETIRED" -> "Retired";
            default -> status;
        };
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
        // an approved version takes effect on the date asked for, or on approval if that date has passed (or none was asked):
        // versions already in force are not replaced retroactively, so documents dated before keep theirs
        var today = clock.today();
        var from = v.effectiveFrom() == null || v.effectiveFrom().isBefore(today) ? today : v.effectiveFrom();
        jdbc.sql("UPDATE doc.template_version SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :why, effective_from = :from WHERE public_id = :id")
                .param("s", approved ? "APPROVED" : "REJECTED").param("by", new SqlParameterValue(Types.BIGINT, e.actorUserId()))
                .param("at", utc(clock.now())).param("why", new SqlParameterValue(Types.NVARCHAR, e.reason() == null ? null
                        : e.reason().length() > 500 ? e.reason().substring(0, 500) : e.reason()))
                .param("from", new SqlParameterValue(Types.DATE, approved ? java.sql.Date.valueOf(from)
                        : v.effectiveFrom() == null ? null : java.sql.Date.valueOf(v.effectiveFrom()))).param("id", id).update();
        audit.record(AuditEntry.of("documents", "templates", approved ? "TEMPLATE_APPROVED" : "TEMPLATE_REJECTED").object("DocumentTemplate", id)
                .transactionRef(v.documentType() + " v" + v.versionNo()).reason(e.reason())
                .after(approved ? Map.of("effectiveFrom", from.toString(), "scheduled", from.isAfter(today)) : Map.of()).build());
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
        data.remove(DocumentDataSource.DOCUMENT_DATE);
        data.put("copyLabel", "SAMPLE — NOT A VALID DOCUMENT");
        if (usesForm(body)) {
            var layout = approved(t.code()).filter(v -> v.excelFileName() != null);
            if (layout.isEmpty()) {
                throw new Errors.RuleViolation("EXCEL_REQUIRED", "The " + t.name() + " has no approved Excel layout, so {{form}} has nothing to print");
            }
            return fill(body, layout.get().id(), data);
        }
        return ExcelHtml.FitHtml.apply(TemplateRenderer.render(body, data));
    }

    // --- printing ---

    /** Fills the approved template with the document's data and logs the copy (an original first, then reprints). */
    @Transactional
    public Printed print(String documentType, String ref, Map<String, String> params) {
        var t = type(documentType);
        if (ref == null || ref.isBlank() || ref.length() > 400) {
            throw new Errors.RuleViolation("REQUIRED", "Say which document to print");
        }
        var data = new HashMap<String, Object>(source(t.code()).data(t.code(), ref.trim(), params == null ? Map.of() : params));
        var trail = data.remove(DocumentDataSource.TRAIL);
        var notFinal = data.remove(DocumentDataSource.NOT_FINAL) instanceof String s && !s.isBlank() ? s : null;
        var offset = data.remove(DocumentDataSource.PRINT_OFFSET);
        var documentDate = documentDate(data, ref.trim(), clock.today());
        var template = templateFor(t, documentDate);
        // draft copies (TOR 4.9) are numbered apart: the first print of the final document is still its original
        var copy = jdbc.sql("SELECT COUNT(*) FROM doc.print_log WHERE document_type = :t AND document_ref = :r AND draft_copy = :draft").param("t", t.code())
                .param("r", ref.trim()).param("draft", notFinal != null).query(Integer.class).single() + 1;
        var templateId = jdbc.sql("SELECT id FROM doc.template_version WHERE public_id = :id").param("id", template.id()).query(Long.class).single();
        var printedBy = currentUser.requireId();
        jdbc.sql("""
                INSERT INTO doc.print_log (document_type, document_ref, template_version_id, copy_no, printed_by, printed_at, document_date, draft_copy)
                VALUES (:t, :r, :v, :c, :by, :at, :d, :draft)""").param("t", t.code()).param("r", ref.trim()).param("v", templateId).param("c", copy)
                .param("by", printedBy).param("at", utc(clock.now())).param("d", documentDate).param("draft", notFinal != null).update();
        data.put("copyNo", copy);
        data.put("reprint", notFinal == null && copy > 1);
        data.put("copyLabel", notFinal != null ? notFinal + " — DRAFT COPY " + copy : copy > 1 ? "REPRINT — COPY " + copy : "ORIGINAL");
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
        audit.record(AuditEntry.of("documents", "printing", notFinal != null ? "DOCUMENT_DRAFT_PRINTED" : copy > 1 ? "DOCUMENT_REPRINTED" : "DOCUMENT_PRINTED")
                .object(t.code(), ref.trim())
                .after(Map.of("template", template.name() + " v" + template.versionNo(), "copy", copy, "documentDate", documentDate.toString(),
                        "templateEffectiveFrom", template.effectiveFrom().toString(), "draft", notFinal != null)).build());
        var filled = fill(template.body(), template.id(), data);
        var html = offset(template.versionNo() == 0 ? placeholderNote(filled) : filled, offset);
        return new Printed(t.code(), ref.trim(), template.name(), template.versionNo(), copy, notFinal == null && copy > 1,
                notFinal == null ? html : watermark(html, notFinal), template.excelFileName() != null, documentDate, template.effectiveFrom());
    }

    /** The filled template moved on the form by the data's print offset ({@code "<top>;<left>"} mm); unchanged when none. */
    static String offset(String html, Object offset) {
        if (!(offset instanceof String s) || !s.matches("-?\\d{1,3}(\\.\\d{1,2})?;-?\\d{1,3}(\\.\\d{1,2})?")) {
            return html;
        }
        var mm = s.split(";");
        if (new java.math.BigDecimal(mm[0]).signum() == 0 && new java.math.BigDecimal(mm[1]).signum() == 0) {
            return html;
        }
        // relative positioning moves every printed field together, on screen and on paper, without changing the layout
        return "<div data-print-offset=\"" + s + "\" style=\"position:relative;top:" + mm[0] + "mm;left:" + mm[1] + "mm\">" + html + "</div>";
    }

    /** A large diagonal mark over every page of a document that is not final (TOR 4.9), so a draft is never taken for the voucher. */
    static String watermark(String html, String words) {
        var text = words.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
        return "<div style=\"position:relative\" data-watermark=\"" + text + "\">"
                + "<div aria-hidden=\"true\" style=\"position:fixed;top:40%;left:0;right:0;text-align:center;transform:rotate(-30deg);"
                + "font:bold 48pt Arial,sans-serif;color:rgba(200,0,0,0.18);pointer-events:none;z-index:10;white-space:nowrap\">" + text + "</div>"
                + html + "</div>";
    }

    /** The template version for a document of this date, or why there is none. */
    private VersionView templateFor(DocumentDataSource.DocumentType t, LocalDate documentDate) {
        var today = clock.today();
        var approved = jdbc.sql(SELECT + " WHERE document_type = :t AND status IN ('APPROVED', 'SUPERSEDED') ORDER BY effective_from, version_no")
                .param("t", t.code()).query((rs, n) -> row(rs)).list();
        var chosen = inForce(approved, documentDate, today);
        if (chosen.isEmpty() && t.placeholderTemplate() != null) {
            return placeholder(t);
        }
        if (chosen.isEmpty()) {
            var next = approved.stream().findFirst();
            throw new Errors.RuleViolation("NO_TEMPLATE", next.map(n -> "The " + t.name() + " template (version " + n.versionNo() + ") takes effect on "
                    + date(n.effectiveFrom())).orElse("No approved template for the " + t.name() + " yet; it is set up under Document templates"));
        }
        return view(chosen.get(), inForce(approved, today, today).map(Row::id).orElse(null));
    }

    /** The note printed on a document in a built-in placeholder format. */
    static final String PLACEHOLDER_NOTE = "Placeholder format — PCSO may replace it under Document templates";

    /**
     * A type's built-in placeholder format, used while PCSO has approved none (its {@link DocumentDataSource.DocumentType#placeholderTemplate()}).
     * It is kept on record as version 0 so prints are logged against it (originals and reprints); version 0 is never in force
     * and not listed among PCSO's versions, and the first version PCSO proposes is still version 1.
     */
    private VersionView placeholder(DocumentDataSource.DocumentType t) {
        String body;
        try (var in = getClass().getClassLoader().getResourceAsStream(t.placeholderTemplate())) {
            if (in == null) {
                throw new IllegalStateException("Placeholder template not found: " + t.placeholderTemplate());
            }
            body = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        var name = t.name() + " (placeholder format)";
        var reason = "Built-in placeholder format, used until PCSO approves its own " + t.name() + " template";
        jdbc.sql("""
                INSERT INTO doc.template_version (public_id, document_type, version_no, name, body, change_note, status, prepared_by, prepared_at, decision_reason)
                SELECT :id, :t, 0, :name, :body, :note, 'REJECTED', :by, :at, :reason
                WHERE NOT EXISTS (SELECT 1 FROM doc.template_version WITH (UPDLOCK, HOLDLOCK) WHERE document_type = :t AND version_no = 0)""")
                .param("id", UUID.randomUUID()).param("t", t.code()).param("name", name).param("body", body).param("note", reason)
                .param("by", currentUser.requireId()).param("at", utc(clock.now())).param("reason", "Not approved by PCSO: " + PLACEHOLDER_NOTE).update();
        // the record follows the format shipped with this release
        jdbc.sql("UPDATE doc.template_version SET body = :body, name = :name WHERE document_type = :t AND version_no = 0 AND (body <> :body OR name <> :name)")
                .param("body", body).param("name", name).param("t", t.code()).update();
        var r = jdbc.sql(SELECT + " WHERE document_type = :t AND version_no = 0").param("t", t.code()).query((rs, n) -> row(rs)).single();
        return new VersionView(r.id(), r.documentType(), 0, r.name(), r.body(), r.changeNote(), "PLACEHOLDER", null, r.preparedAt(), null, null, null, null,
                clock.today(), null, null, null, null);
    }

    /** The placeholder note, small, above the filled placeholder format. */
    static String placeholderNote(String html) {
        return "<div data-placeholder-format=\"true\" style=\"font:8pt Arial,sans-serif;color:#555;text-align:right;margin:0 0 4px\">" + PLACEHOLDER_NOTE
                + "</div>" + html;
    }

    /**
     * The version in force on {@code date}: the approved version with the latest effective date on or before it (the
     * higher version number on the same date). A document dated before the first version took effect uses the first
     * version already in force. {@code approved} is ordered by effective date, then version.
     */
    static Optional<Row> inForce(List<Row> approved, LocalDate date, LocalDate today) {
        Row best = null;
        for (var r : approved) {
            if (!r.effectiveFrom().isAfter(date)) {
                best = r;
            }
        }
        if (best == null) {
            best = approved.stream().filter(r -> !r.effectiveFrom().isAfter(today)).findFirst().orElse(null);
        }
        return Optional.ofNullable(best);
    }

    /** Keys a document's data may carry its date under, formatted as printed (MM/dd/yyyy), in order of preference. */
    static final List<String> DATE_FIELDS = List.of("date", "documentDate", "issueDate", "billDate", "noteDate", "letterDate", "slipDate", "lrDate", "dvDate",
            "jevDate", "receiptDate", "orDate", "checkDate", "requestDate", "poDate", "prDate", "iarDate", "risDate", "asOf");
    private static final java.util.regex.Pattern ISO = java.util.regex.Pattern.compile("^\\d{4}-\\d{2}-\\d{2}$");
    private static final java.util.regex.Pattern ISO_PERIOD = java.util.regex.Pattern.compile("^\\d{4}-\\d{2}-\\d{2}:(\\d{4}-\\d{2}-\\d{2})$");

    /**
     * The document's date, which chooses the template version: the date its source names ({@link DocumentDataSource#DOCUMENT_DATE}),
     * else its printed date field, else the as-of date or period end of the reference, else today.
     */
    static LocalDate documentDate(Map<String, Object> data, String ref, LocalDate today) {
        var explicit = data.remove(DocumentDataSource.DOCUMENT_DATE);
        if (explicit instanceof LocalDate d) {
            return d;
        }
        for (var key : DATE_FIELDS) {
            if (data.get(key) instanceof String s && !s.isBlank()) {
                try {
                    return LocalDate.parse(s.trim(), java.time.format.DateTimeFormatter.ofPattern("MM/dd/yyyy", Locale.ROOT));
                } catch (java.time.format.DateTimeParseException e) {
                    // not a printed date (e.g. "As of today"); try the next
                }
            }
        }
        if (ISO.matcher(ref).matches()) {
            return LocalDate.parse(ref);
        }
        var period = ISO_PERIOD.matcher(ref);
        if (period.matches()) {
            return LocalDate.parse(period.group(1));
        }
        return today;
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
            return ExcelHtml.FitHtml.apply(TemplateRenderer.render(body, data));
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

    private static final Map<String, Object> SAMPLE_BIR = Map.of("taxpayerName", "Philippine Charity Sweepstakes Office",
            "taxpayerAddress", "Sun Plaza Building, 571 Shaw Blvd. (corner Princeton St.), Mandaluyong City, 1552 Metro Manila",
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
        data.remove(DocumentDataSource.DOCUMENT_DATE);
        data.remove(DocumentDataSource.NOT_FINAL);
        data.remove(DocumentDataSource.PRINT_OFFSET);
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
        var data = new HashMap<String, Object>(source(t.code()).data(t.code(), ref.trim(), params == null ? Map.of() : params));
        var trail = data.remove(DocumentDataSource.TRAIL);
        var documentDate = documentDate(data, ref.trim(), clock.today());
        var template = java.util.Optional.of(templateFor(t, documentDate)).filter(v -> v.excelFileName() != null).orElseThrow(() -> new Errors.RuleViolation(
                "NO_EXCEL_LAYOUT", "The " + t.name() + " template in force on " + date(documentDate)
                        + " has no Excel layout; it is added to the report's template under Document templates"));
        var layout = jdbc.sql("SELECT excel_layout FROM doc.template_version WHERE public_id = :id").param("id", template.id()).query(byte[].class).single();
        var by = currentUser.requireId();
        var notFinal = data.remove(DocumentDataSource.NOT_FINAL);
        data.remove(DocumentDataSource.PRINT_OFFSET);
        data.put("copyLabel", notFinal instanceof String w ? w + " — ELECTRONIC DRAFT COPY" : "ELECTRONIC COPY");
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
                .after(Map.of("format", "Excel", "template", template.name() + " v" + template.versionNo(), "documentDate", documentDate.toString())).build());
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

    /** The version in force today. */
    Optional<VersionView> approved(String documentType) {
        var today = clock.today();
        var approved = jdbc.sql(SELECT + " WHERE document_type = :t AND status IN ('APPROVED', 'SUPERSEDED') ORDER BY effective_from, version_no")
                .param("t", documentType).query((rs, n) -> row(rs)).list();
        return inForce(approved, today, today).map(r -> view(r, r.id()));
    }

    /** The ID of the version in force today, if any. */
    private UUID inForceToday(String documentType) {
        return approved(documentType).map(VersionView::id).orElse(null);
    }

    private boolean pending(String documentType) {
        return jdbc.sql("SELECT COUNT(*) FROM doc.template_version WHERE document_type = :t AND status = 'PENDING'").param("t", documentType)
                .query(Long.class).single() > 0;
    }

    private VersionView version(UUID id) {
        var r = row(id);
        return view(r, inForceToday(r.documentType()));
    }

    private Row row(UUID id) {
        return jdbc.sql(SELECT + " WHERE public_id = :id AND version_no > 0").param("id", id).query((rs, n) -> row(rs)).optional()
                .orElseThrow(() -> new Errors.NotFound("Template version " + id));
    }

    private static final String SELECT = """
            SELECT public_id, document_type, version_no, name, body, change_note, status, prepared_by, prepared_at, decided_by, decided_at, decision_reason,
                   excel_file_name, effective_from, restored_from_version, retired_by, retired_at, retire_reason
            FROM doc.template_version""";

    /** A version as stored; its shown status depends on which version is in force ({@link #view(Row, UUID)}). */
    record Row(UUID id, String documentType, int versionNo, String name, String body, String changeNote, String status, long preparedBy, Instant preparedAt,
            Long decidedBy, Instant decidedAt, String decisionReason, String excelFileName, LocalDate effectiveFrom, Integer restoredFromVersion, Long retiredBy,
            Instant retiredAt, String retireReason) {
    }

    private static Row row(java.sql.ResultSet rs) throws java.sql.SQLException {
        var decidedAt = rs.getObject(11, LocalDateTime.class);
        var retiredAt = rs.getObject(17, LocalDateTime.class);
        return new Row(rs.getObject(1, UUID.class), rs.getString(2), rs.getInt(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7),
                rs.getLong(8), rs.getObject(9, LocalDateTime.class).toInstant(ZoneOffset.UTC), rs.getObject(10) == null ? null : rs.getLong(10),
                decidedAt == null ? null : decidedAt.toInstant(ZoneOffset.UTC), rs.getString(12), rs.getString(13), rs.getObject(14, LocalDate.class),
                rs.getObject(15) == null ? null : rs.getInt(15), rs.getObject(16) == null ? null : rs.getLong(16),
                retiredAt == null ? null : retiredAt.toInstant(ZoneOffset.UTC), rs.getString(18));
    }

    /** The version as shown: an approved version is in force (APPROVED), SCHEDULED (takes effect later) or SUPERSEDED. */
    private VersionView view(Row r, UUID inForceToday) {
        var status = r.status();
        if (status.equals("APPROVED") || status.equals("SUPERSEDED")) {
            status = r.id().equals(inForceToday) ? "APPROVED" : r.effectiveFrom().isAfter(clock.today()) ? "SCHEDULED" : "SUPERSEDED";
        }
        return new VersionView(r.id(), r.documentType(), r.versionNo(), r.name(), r.body(), r.changeNote(), status, name(r.preparedBy()), r.preparedAt(),
                name(r.decidedBy()), r.decidedAt(), r.decisionReason(), r.excelFileName(), r.effectiveFrom(), r.restoredFromVersion(), name(r.retiredBy()),
                r.retiredAt(), r.retireReason());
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
