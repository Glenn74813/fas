package ph.gov.pcso.fas.workflow.internal;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Approval turnaround and SLA (TOR 1.17): for the approval levels opened in a period, how many, how long they took in
 * working hours (average and median, business calendar), the share decided within the SLA, the breaches (decided late,
 * or still open past the due time) and the escalations, by document type, level, approver or office.
 */
@Service
class SlaReports {

    static final String READ = "wf:report:read";
    static final int MAX_DAYS = 400;
    static final int MAX_BREACHES = 500;

    enum GroupBy { DOCUMENT_TYPE, STEP, APPROVER, OFFICE }

    private final ApprovalTaskRepository tasks;
    private final WorkflowInstanceRepository instances;
    private final WorkflowDefinitionRepository definitions;
    private final BusinessCalendar calendar;
    private final WorkflowEngine engine;
    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final BusinessClock clock;
    private final AuditTrail audit;

    SlaReports(ApprovalTaskRepository tasks, WorkflowInstanceRepository instances, WorkflowDefinitionRepository definitions,
            BusinessCalendar calendar, WorkflowEngine engine, JdbcClient jdbc, AccessGuard access, BusinessClock clock, AuditTrail audit) {
        this.tasks = tasks;
        this.instances = instances;
        this.definitions = definitions;
        this.calendar = calendar;
        this.engine = engine;
        this.jdbc = jdbc;
        this.access = access;
        this.clock = clock;
        this.audit = audit;
    }

    record Filter(LocalDate from, LocalDate to, String documentType, String stepName, UUID approverId, UUID orgUnitId, GroupBy groupBy) {
    }

    /**
     * One line of the report. Hours are working hours. {@code withSla} counts the levels that have an SLA and are decided
     * or past due; {@code percentWithin} is the share of those decided by the due time.
     */
    record Row(String key, String label, int tasks, int decided, int open, BigDecimal averageHours, BigDecimal medianHours, int withSla,
            int withinSla, BigDecimal percentWithin, int breaches, int escalated, int reminded) {
    }

    record Breach(String documentType, String documentRef, String summary, String stepName, String approver, String office, Instant openedAt,
            Instant dueAt, Instant actedAt, BigDecimal hoursLate, boolean open) {
    }

    record Option(String id, String name) {
    }

    /** What the filters can choose from in the period: document types, levels, approvers and offices with approvals. */
    record Options(List<Option> documentTypes, List<String> steps, List<Option> approvers, List<Option> offices) {
    }

    record Report(LocalDate from, LocalDate to, String groupBy, List<Row> rows, Row total, List<Breach> breaches, Instant generatedAt,
            Options options) {
    }

    /** One approval level with what the report needs. */
    private record Line(String documentType, String documentName, String stepName, String approver, String office, Instant openedAt,
            Instant dueAt, Instant actedAt, Long minutes, boolean escalated, boolean reminded, String documentRef, String summary) {
    }

    @Transactional(readOnly = true)
    public Report report(Filter f) {
        var visible = access.requireAny(READ);
        if (f.from() == null || f.to() == null || f.to().isBefore(f.from())) {
            throw new Errors.RuleViolation("PERIOD_INVALID", "Give the period: from a date to a date not before it");
        }
        if (f.to().toEpochDay() - f.from().toEpochDay() > MAX_DAYS) {
            throw new Errors.RuleViolation("PERIOD_TOO_LONG", "Report on at most " + MAX_DAYS + " days at a time");
        }
        var lines = lines(f, visible);
        var group = f.groupBy() == null ? GroupBy.DOCUMENT_TYPE : f.groupBy();
        var grouped = new LinkedHashMap<String, List<Line>>();
        var labels = new HashMap<String, String>();
        for (var l : lines) {
            var key = switch (group) {
                case DOCUMENT_TYPE -> l.documentType();
                case STEP -> l.documentType() + "|" + l.stepName();
                case APPROVER -> l.approver() == null ? "" : l.approver();
                case OFFICE -> l.office() == null ? "" : l.office();
            };
            labels.put(key, switch (group) {
                case DOCUMENT_TYPE -> l.documentName();
                case STEP -> l.documentName() + " · " + l.stepName();
                case APPROVER -> l.approver() == null ? "Not yet decided" : l.approver();
                case OFFICE -> l.office() == null ? "All offices" : l.office();
            });
            grouped.computeIfAbsent(key, k -> new ArrayList<>()).add(l);
        }
        var now = clock.now();
        var rows = grouped.entrySet().stream().map(e -> row(e.getKey(), labels.get(e.getKey()), e.getValue(), now))
                .sorted(Comparator.comparing(Row::label)).toList();
        var breaches = lines.stream().filter(l -> late(l, now)).sorted(Comparator.comparing(Line::openedAt))
                .limit(MAX_BREACHES).map(l -> new Breach(l.documentName(), l.documentRef(), l.summary(), l.stepName(), l.approver(), l.office(),
                        l.openedAt(), l.dueAt(), l.actedAt(), hours(lateMinutes(l, now)), l.actedAt() == null))
                .toList();
        return new Report(f.from(), f.to(), group.name(), rows, row("", "All", lines, now), breaches, now, options(f, visible));
    }

    private Options options(Filter f, ph.gov.pcso.fas.shared.security.DataScope visible) {
        // offices, levels and approvers of the user's offices only (Inc 166)
        var of = ph.gov.pcso.fas.shared.security.OfficeFilter.of(visible, "i.org_unit_id", "i.fund_code", "sv");
        var zone = BusinessClock.BUSINESS_ZONE;
        var a = BusinessCalendar.utc(f.from().atStartOfDay(zone).toInstant());
        var b = BusinessCalendar.utc(f.to().plusDays(1).atStartOfDay(zone).toInstant());
        var types = definitions.findAllByOrderByDocumentTypeAsc().stream().map(d -> new Option(d.getDocumentType(), d.getName()))
                .sorted(Comparator.comparing(Option::name)).toList();
        var steps = jdbc.sql("SELECT DISTINCT t.step_name FROM wf.approval_task t JOIN wf.workflow_instance i ON i.id = t.instance_id"
                + " WHERE t.opened_at >= :a AND t.opened_at < :b AND " + of.sql() + " ORDER BY t.step_name")
                .param("a", a).param("b", b).params(of.params()).query(String.class).list();
        var approvers = jdbc.sql("""
                SELECT DISTINCT u.public_id, u.display_name FROM wf.approval_task t JOIN iam.fas_user u ON u.id = t.acted_by
                JOIN wf.workflow_instance i ON i.id = t.instance_id
                WHERE t.opened_at >= :a AND t.opened_at < :b AND\s""" + of.sql() + " ORDER BY u.display_name").param("a", a).param("b", b)
                .params(of.params()).query((rs, n) -> new Option(rs.getString(1).toLowerCase(java.util.Locale.ROOT), rs.getString(2))).list();
        var offices = jdbc.sql("""
                SELECT DISTINCT o.public_id, v.name FROM wf.workflow_instance i JOIN wf.approval_task t ON t.instance_id = i.id
                JOIN org.org_unit o ON o.id = i.org_unit_id JOIN org.v_unit v ON v.id = o.id
                WHERE t.opened_at >= :a AND t.opened_at < :b AND\s""" + of.sql() + " ORDER BY v.name").param("a", a).param("b", b)
                .params(of.params()).query((rs, n) -> new Option(rs.getString(1).toLowerCase(java.util.Locale.ROOT), rs.getString(2))).list();
        return new Options(types, steps, approvers, offices);
    }

    private List<Line> lines(Filter f, ph.gov.pcso.fas.shared.security.DataScope visible) {
        var zone = BusinessClock.BUSINESS_ZONE;
        var from = f.from().atStartOfDay(zone).toInstant();
        var to = f.to().plusDays(1).atStartOfDay(zone).toInstant();
        var cal = calendar.current();
        var names = new HashMap<String, String>();
        definitions.findAll().forEach(d -> names.put(d.getDocumentType(), d.getName()));
        Long approver = null;
        if (f.approverId() != null) {
            approver = jdbc.sql("SELECT id FROM iam.fas_user WHERE public_id = :id").param("id", f.approverId()).query(Long.class).optional()
                    .orElseThrow(() -> new Errors.NotFound("User"));
        }
        Long office = null;
        if (f.orgUnitId() != null) {
            office = jdbc.sql("SELECT id FROM org.org_unit WHERE public_id = :id").param("id", f.orgUnitId()).query(Long.class).optional()
                    .orElseThrow(() -> new Errors.NotFound("Office"));
        }
        var offices = new HashMap<Long, String>();
        var reminded = new java.util.HashSet<>(jdbc.sql("""
                SELECT DISTINCT e.task_id FROM wf.task_escalation e JOIN wf.approval_task t ON t.id = e.task_id
                WHERE e.kind = 'REMINDER' AND t.opened_at >= :a AND t.opened_at < :b""").param("a", BusinessCalendar.utc(from))
                .param("b", BusinessCalendar.utc(to)).query(Long.class).list());
        var instanceCache = new HashMap<Long, WorkflowInstance>();
        var out = new ArrayList<Line>();
        for (var t : tasks.findOpenedBetween(from, to)) {
            if (t.getStatus() == ApprovalTask.Status.CANCELLED) {
                continue; // withdrawn with its document: nobody was asked to decide it any more
            }
            var i = instanceCache.computeIfAbsent(t.getInstanceId(), id -> instances.findById(id).orElseThrow());
            if (!visible.allows(i.getOrgUnitId(), i.getFundCode())) {
                continue;
            }
            if (f.documentType() != null && !f.documentType().isBlank() && !f.documentType().equals(i.getDocumentType())) {
                continue;
            }
            if (f.stepName() != null && !f.stepName().isBlank() && !f.stepName().equalsIgnoreCase(t.getStepName())) {
                continue;
            }
            if (approver != null && !approver.equals(t.getActedBy())) {
                continue;
            }
            if (office != null && !office.equals(i.getOrgUnitId())) {
                continue;
            }
            var officeName = i.getOrgUnitId() == null ? null : offices.computeIfAbsent(i.getOrgUnitId(), id -> jdbc.sql(
                    "SELECT name FROM org.v_unit WHERE id = :id").param("id", id).query(String.class).optional().orElse("Office " + id));
            Long minutes = t.getActedAt() == null ? null : cal.minutesBetween(t.getOpenedAt(), t.getActedAt());
            out.add(new Line(i.getDocumentType(), names.getOrDefault(i.getDocumentType(), i.getDocumentType()), t.getStepName(),
                    t.getActedBy() == null ? null : engine.displayName(t.getActedBy()), officeName, t.getOpenedAt(), t.getDueAt(), t.getActedAt(),
                    minutes, t.getEscalatedAt() != null, reminded.contains(t.getId()), i.getDocumentRef(), i.getSummary()));
        }
        return out;
    }

    private static boolean late(Line l, Instant now) {
        if (l.dueAt() == null) {
            return false;
        }
        return l.actedAt() != null ? l.actedAt().isAfter(l.dueAt()) : now.isAfter(l.dueAt());
    }

    /** Calendar minutes late (the reader sees how long past the due time; working hours are in the turnaround). */
    private static long lateMinutes(Line l, Instant now) {
        var end = l.actedAt() != null ? l.actedAt() : now;
        return Math.max(0, java.time.Duration.between(l.dueAt(), end).toMinutes());
    }

    private static Row row(String key, String label, List<Line> lines, Instant now) {
        var decided = lines.stream().filter(l -> l.actedAt() != null).toList();
        var minutes = decided.stream().map(Line::minutes).sorted().toList();
        BigDecimal avg = minutes.isEmpty() ? null : hours(Math.round(minutes.stream().mapToLong(Long::longValue).average().orElse(0)));
        BigDecimal median = null;
        if (!minutes.isEmpty()) {
            int n = minutes.size();
            median = n % 2 == 1 ? hours(minutes.get(n / 2)) : hours((minutes.get(n / 2 - 1) + minutes.get(n / 2)) / 2);
        }
        var measured = lines.stream().filter(l -> l.dueAt() != null && (l.actedAt() != null || now.isAfter(l.dueAt()))).toList();
        int within = (int) measured.stream().filter(l -> l.actedAt() != null && !l.actedAt().isAfter(l.dueAt())).count();
        int breaches = (int) lines.stream().filter(l -> late(l, now)).count();
        var pct = measured.isEmpty() ? null : BigDecimal.valueOf(within * 100L).divide(BigDecimal.valueOf(measured.size()), 1, RoundingMode.HALF_UP);
        return new Row(key, label, lines.size(), decided.size(), lines.size() - decided.size(), avg, median, measured.size(), within, pct, breaches,
                (int) lines.stream().filter(Line::escalated).count(), (int) lines.stream().filter(Line::reminded).count());
    }

    private static BigDecimal hours(long minutes) {
        return BigDecimal.valueOf(minutes).divide(BigDecimal.valueOf(60), 2, RoundingMode.HALF_UP);
    }

    // --- exports ---

    static final List<String> HEADERS = List.of("Group", "Levels", "Decided", "Open", "Average hours", "Median hours", "With SLA", "Within SLA",
            "% within SLA", "Breaches", "Escalated", "Reminded");

    private static List<Object> cells(Row r) {
        return java.util.Arrays.asList(r.label(), r.tasks(), r.decided(), r.open(), r.averageHours(), r.medianHours(), r.withSla(), r.withinSla(),
                r.percentWithin(), r.breaches(), r.escalated(), r.reminded());
    }

    @Transactional(readOnly = true)
    public byte[] csv(Filter f) {
        var r = report(f);
        var sb = new StringBuilder();
        sb.append("Approval turnaround and SLA,").append(r.from()).append(" to ").append(r.to()).append(",by ").append(words(r.groupBy())).append("\r\n");
        sb.append(String.join(",", HEADERS)).append("\r\n");
        for (var row : r.rows()) {
            sb.append(csvLine(cells(row))).append("\r\n");
        }
        sb.append(csvLine(cells(r.total()))).append("\r\n\r\nBreaches\r\n");
        sb.append("Document,Reference,Summary,Level,Approver,Office,Opened,Due,Decided,Hours late\r\n");
        for (var b : r.breaches()) {
            sb.append(csvLine(java.util.Arrays.asList(b.documentType(), b.documentRef(), b.summary(), b.stepName(), b.approver(), b.office(),
                    b.openedAt(), b.dueAt(), b.actedAt() == null ? "open" : b.actedAt(), b.hoursLate()))).append("\r\n");
        }
        exported(f, "CSV");
        return ("﻿" + sb).getBytes(StandardCharsets.UTF_8);
    }

    @Transactional(readOnly = true)
    public byte[] xlsx(Filter f) {
        var r = report(f);
        try (Workbook wb = new XSSFWorkbook(); var out = new ByteArrayOutputStream()) {
            var bold = wb.createFont();
            bold.setBold(true);
            var head = wb.createCellStyle();
            head.setFont(bold);
            var sheet = wb.createSheet("SLA");
            int n = 0;
            var title = sheet.createRow(n++).createCell(0);
            title.setCellValue("Approval turnaround and SLA, " + r.from() + " to " + r.to() + ", by " + words(r.groupBy()));
            title.setCellStyle(head);
            sheet.createRow(n++).createCell(0).setCellValue("Hours are working hours of the business calendar (office hours, no weekends or holidays).");
            n = table(sheet, n + 1, HEADERS, r.rows().stream().map(SlaReports::cells).toList(), head);
            var total = sheet.createRow(n++);
            var tc = cells(r.total());
            for (int i = 0; i < tc.size(); i++) {
                set(total.createCell(i), tc.get(i));
                total.getCell(i).setCellStyle(head);
            }
            var b = wb.createSheet("Breaches");
            table(b, 0, List.of("Document", "Reference", "Summary", "Level", "Approver", "Office", "Opened", "Due", "Decided", "Hours late"),
                    r.breaches().stream().map(x -> (List<Object>) java.util.Arrays.<Object>asList(x.documentType(), x.documentRef(), x.summary(),
                            x.stepName(), x.approver(), x.office(), WorkflowTimes.manila(x.openedAt()), WorkflowTimes.manila(x.dueAt()),
                            x.actedAt() == null ? "open" : WorkflowTimes.manila(x.actedAt()), x.hoursLate())).toList(), head);
            for (int i = 0; i < HEADERS.size(); i++) {
                sheet.autoSizeColumn(i);
            }
            wb.write(out);
            exported(f, "XLSX");
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static int table(org.apache.poi.ss.usermodel.Sheet sheet, int start, List<String> headers, List<List<Object>> rows,
            org.apache.poi.ss.usermodel.CellStyle head) {
        int n = start;
        var h = sheet.createRow(n++);
        for (int i = 0; i < headers.size(); i++) {
            h.createCell(i).setCellValue(headers.get(i));
            h.getCell(i).setCellStyle(head);
        }
        for (var cells : rows) {
            var row = sheet.createRow(n++);
            for (int i = 0; i < cells.size(); i++) {
                set(row.createCell(i), cells.get(i));
            }
        }
        return n;
    }

    private static void set(org.apache.poi.ss.usermodel.Cell c, Object v) {
        if (v instanceof Number num) {
            c.setCellValue(num.doubleValue());
        } else {
            c.setCellValue(v == null ? "" : v.toString());
        }
    }

    private void exported(Filter f, String format) {
        audit.record(AuditEntry.of("workflow", "reports", "SLA_REPORT_EXPORTED")
                .after(Map.of("from", f.from().toString(), "to", f.to().toString(), "format", format)).build());
    }

    private static String csvLine(List<Object> cells) {
        var parts = new ArrayList<String>();
        for (var c : cells) {
            var s = c == null ? "" : c.toString();
            // a leading =, +, - or @ would be read as a formula by a spreadsheet
            if (!s.isEmpty() && "=+-@".indexOf(s.charAt(0)) >= 0 && !(c instanceof Number)) {
                s = "'" + s;
            }
            parts.add(s.contains(",") || s.contains("\"") || s.contains("\n") ? "\"" + s.replace("\"", "\"\"") + "\"" : s);
        }
        return String.join(",", parts);
    }

    private static String words(String code) {
        return code.toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
    }
}
