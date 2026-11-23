package ph.gov.pcso.fas.financialreporting.internal;

import java.time.LocalDate;
import java.util.List;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.financialreporting.internal.StatementLayout.Basis;
import ph.gov.pcso.fas.financialreporting.internal.StatementLayout.Kind;
import ph.gov.pcso.fas.financialreporting.internal.StatementLayout.Line;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/** Statement layouts for the local demo portal (synthetic, not COA formats). */
public final class StatementTestSupport {

    private final ApplicationContext ctx;
    private final StatementService statements;

    public StatementTestSupport(ApplicationContext ctx) {
        this.ctx = ctx;
        this.statements = ctx.getBean(StatementService.class);
    }

    /** A demo cash flow statement (direct method) over the demo chart, approved. */
    public void demoCashFlow(long preparer, long approver, LocalDate from, String revenue, String expense, String equity, List<String> cash) {
        var v = Actors.as(preparer, () -> statements.propose(new StatementService.LayoutInput("CF-DEMO", "Statement of cash flows (demo layout)", "CASH_FLOW",
                from, List.of(
                        new Line(10, "Cash flows from operating activities", Kind.HEADER, null, null, false),
                        new Line(20, "Receipts from collections", Kind.ACCOUNTS, List.of(revenue), null, false),
                        new Line(30, "Payments for expenses", Kind.ACCOUNTS, List.of(expense), null, false),
                        new Line(40, "Net cash from operating activities", Kind.TOTAL, null, List.of(20, 30), false),
                        new Line(50, "Contributions and other equity", Kind.ACCOUNTS, List.of(equity), null, false),
                        new Line(60, "Net increase in cash", Kind.TOTAL, null, List.of(40, 50), false),
                        new Line(70, "Cash at the beginning of the year", Kind.ACCOUNTS, cash, null, false, Basis.OPENING),
                        new Line(80, "Cash at the end of the period", Kind.TOTAL, null, List.of(60, 70), false),
                        new Line(90, "Cash per books", Kind.ACCOUNTS, cash, null, false, Basis.CLOSING)),
                "Demo layout for the local portal, not a COA format")));
        new WorkflowFixtures(ctx).approve(StatementService.WORKFLOW, v.id(), approver);
    }

    /** Proposes a one-basis layout of ACCOUNTS lines (one list of account codes per line); returns the refusal's violation codes, or none. */
    public List<String> proposeProblems(long preparer, String code, LocalDate from, List<List<String>> lines) {
        var out = new java.util.ArrayList<Line>();
        for (int i = 0; i < lines.size(); i++) {
            out.add(new Line((i + 1) * 10, "Line " + (i + 1), Kind.ACCOUNTS, lines.get(i), null, false));
        }
        try {
            Actors.as(preparer, () -> statements.propose(new StatementService.LayoutInput(code, "Test layout", "BALANCE", from, out, "test")));
            return List.of();
        } catch (ph.gov.pcso.fas.shared.error.DomainException e) {
            return e.violations().stream().map(ph.gov.pcso.fas.shared.error.DomainException.Violation::code).toList();
        }
    }

    /** A note to the statements of a year, optionally with a module schedule, and approved by {@code approver} when given; returns its ID. */
    public java.util.UUID note(long writer, Long approver, int year, int noteNo, String title, String body, List<String> accounts, String schedule) {
        var notes = ctx.getBean(StatementNotes.class);
        var n = Actors.as(writer, () -> notes.create(new StatementNotes.NoteInput(year, noteNo, title, body, accounts, schedule)));
        if (approver != null) {
            Actors.as(approver, () -> notes.approve(n.id()));
        }
        return n.id();
    }

    /** A statement as printed data: its lines and, when it has them, the amounts per column. */
    public StatementService.Report run(long reader, String code, int year, int period) {
        return Actors.as(reader, () -> statements.run(code, year, period, null, 1));
    }

    /** Proposes a layout with columns (the changes in equity by component) and approves it. */
    public void columnLayout(long preparer, long approver, String code, String name, LocalDate from, List<Line> lines, List<StatementLayout.Column> columns) {
        var v = Actors.as(preparer, () -> statements.propose(new StatementService.LayoutInput(code, name, "BALANCE", from, lines, "Demo layout by component (demo)",
                columns)));
        new WorkflowFixtures(ctx).approve(StatementService.WORKFLOW, v.id(), approver);
    }
}
