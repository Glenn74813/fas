package ph.gov.pcso.fas.financialreporting.internal;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.ReportDocuments;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The financial statements and their notes as printed documents (PPSAS 1; GAM Vol. I ch. 19), so they print from an
 * approved template, are logged as copies, and export to a spreadsheet like every other report. A statement prints with
 * last year's figures beside this year's, and with its columns when it has them (the changes in net assets/equity by
 * component of equity).
 */
@Component
class StatementDocuments extends ReportDocuments {

    private static final DateTimeFormatter LONG = DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.ENGLISH);

    private final StatementService statements;
    private final CoaStatements coa;
    private final StatementNotes notes;
    private final BusinessClock clock;

    StatementDocuments(StatementService statements, CoaStatements coa, StatementNotes notes, BusinessClock clock) {
        this.statements = statements;
        this.coa = coa;
        this.notes = notes;
        this.clock = clock;
    }

    @Override
    protected LocalDate today() {
        return clock.today();
    }

    @Override
    protected List<Report> reports() {
        return List.of(
                new Report("FINANCIAL_STATEMENT", "Financial statement", "an as-of date (the end of a month, e.g. 2026-12-31); statement= the statement's code; fund=; dimensionUnitId= (and dimensionAsOf=REPORT_DATE or CURRENT) for the offices under a sector, region, branch …",
                        List.of("title", "asOf", "periodName", "fundLabel", "coverage", "currentYear", "priorYear", "hasPrior", "hasColumns", "columns[label]",
                                "rows[label, amount, prior, isHeader, isTotal, cells[value]]", "copyLabel", "printedBy", "printedAt"),
                        this::statement),
                new Report("NOTES_TO_FS", "Notes to the financial statements", "an as-of date (the end of the year, e.g. 2026-12-31)",
                        List.of("year", "asOf", "draft", "notes[noteNo, title, paragraphs[text], status, hasSchedule, scheduleTitle, headings[label], scheduleRows[cells[value]]]",
                                "copyLabel", "printedBy", "printedAt"),
                        this::notes));
    }

    private Map<String, Object> statement(Request r) {
        var code = r.param("statement");
        if (code == null) {
            throw new Errors.RuleViolation("REQUIRED", "Say which statement to print (statement= its code)");
        }
        var asOf = r.asOf();
        var upper = code.toUpperCase(Locale.ROOT);
        // the COA statements (their own page) print through the same template as the approved layouts
        var dimension = ph.gov.pcso.fas.organization.ReportingDimensions.By.of(r.param("dimensionUnitId"), r.param("dimensionAsOf"));
        var rep = upper.startsWith("COA_") ? coa.run(upper, asOf.getYear(), asOf.getMonthValue(), r.param("fund"), 1, dimension)
                : statements.run(upper, asOf.getYear(), asOf.getMonthValue(), r.param("fund"), 1, dimension);
        var prior = rep.comparatives().isEmpty() ? null : rep.comparatives().get(0);
        var rows = new ArrayList<Map<String, Object>>();
        for (int i = 0; i < rep.lines().size(); i++) {
            var l = rep.lines().get(i);
            var header = l.kind() == StatementLayout.Kind.HEADER;
            var cells = new ArrayList<Map<String, Object>>();
            if (!rep.columns().isEmpty()) {
                var byColumn = rep.columnAmounts().get(i);
                for (int c = 0; c < rep.columns().size(); c++) {
                    cells.add(row("value", byColumn == null ? "" : amount(byColumn.get(c))));
                }
            }
            var p = prior == null || header ? null : prior.amounts().get(i);
            rows.add(row("label", l.label(), "amount", header ? "" : amount(l.amount()), "prior", p == null ? "" : amount(p), "isHeader", header,
                    "isTotal", l.kind() == StatementLayout.Kind.TOTAL, "cells", cells));
        }
        var m = new HashMap<String, Object>();
        m.put("title", rep.name());
        m.put("asOf", LONG.format(rep.asOf()));
        m.put("periodName", rep.periodName());
        // the heading names the reporting dimension covered (TOR 1.2)
        var fundLabel = rep.fundCode() == null ? "All funds" : rep.fundCode();
        m.put("fundLabel", rep.coverage().isEmpty() ? fundLabel : fundLabel + " · " + rep.coverage());
        m.put("coverage", rep.coverage());
        m.put("currentYear", String.valueOf(asOf.getYear()));
        m.put("priorYear", prior == null ? "" : String.valueOf(prior.yearNo()));
        m.put("hasPrior", prior != null);
        m.put("hasColumns", !rep.columns().isEmpty());
        m.put("columns", rep.columns().stream().map(c -> row("label", (Object) c)).toList());
        m.put("rows", rows);
        return m;
    }

    private Map<String, Object> notes(Request r) {
        var asOf = r.asOf();
        var list = notes.list(asOf.getYear());
        var out = new ArrayList<Map<String, Object>>();
        for (var n : list) {
            var schedule = notes.schedule(n, asOf);
            var paragraphs = java.util.Arrays.stream(n.body().split("\\R\\s*\\R")).map(String::trim).filter(p -> !p.isEmpty())
                    .map(p -> row("text", (Object) p.replaceAll("\\s*\\R\\s*", " "))).toList();
            out.add(row("noteNo", String.valueOf(n.noteNo()), "title", n.title(), "paragraphs", paragraphs, "status", "APPROVED".equals(n.status()) ? "" : "Draft",
                    "hasSchedule", schedule != null, "scheduleTitle", schedule == null ? "" : schedule.title(),
                    "headings", schedule == null ? List.of() : schedule.columns().stream().map(c -> row("label", (Object) c)).toList(),
                    "scheduleRows", schedule == null ? List.of() : schedule.rows().stream()
                            .map(cells -> row("cells", (Object) cells.stream().map(c -> row("value", (Object) c)).toList())).toList()));
        }
        var m = new HashMap<String, Object>();
        m.put("year", String.valueOf(asOf.getYear()));
        m.put("asOf", LONG.format(asOf));
        m.put("draft", list.stream().anyMatch(n -> !"APPROVED".equals(n.status())));
        m.put("notes", out);
        return m;
    }
}
