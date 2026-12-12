package ph.gov.pcso.fas.financialreporting.internal;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.imports.internal.ImportTestSupport;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/** Grants, accrued leave, income tax and disclosures from tests outside the module (the demo portal). */
public final class PfrsTestSupport {

    private final ApplicationContext ctx;

    public PfrsTestSupport(ApplicationContext ctx) {
        this.ctx = ctx;
    }

    /** Records a grant, approves its receipt and, if {@code recognise} is given, takes that much to income; returns the grant. */
    public UUID grant(long preparer, long approver, String grantor, String purpose, String conditions, String amount, LocalDate received, String fund,
            UUID unit, String recognise, LocalDate recognisedOn, String basis) {
        var grants = ctx.getBean(GovernmentGrantService.class);
        var g = Actors.as(preparer, () -> grants.create(new GovernmentGrantService.GrantInput(grantor, purpose, conditions, new BigDecimal(amount), received, fund, unit)));
        Actors.as(approver, () -> grants.approve(g.id()));
        if (recognise != null) {
            var after = Actors.as(preparer, () -> grants.recognise(g.id(), new GovernmentGrantService.RecognitionInput(recognisedOn, new BigDecimal(recognise), basis)));
            Actors.as(approver, () -> grants.approveRecognition(after.recognitions().get(0).id()));
        }
        return g.id();
    }

    /**
     * Uploads leave credits through the import pipeline (LEAVE_BALANCES) as {@code preparer} and approves the upload
     * as {@code approver}: each row employee number, vacation days, sick days, monthly salary.
     */
    public void leaveBalances(long preparer, long approver, LocalDate asOf, String source, List<String[]> rows) {
        var csv = new StringBuilder("as_of,employee_no,vacation_days,sick_days,monthly_salary,source\n");
        for (var r : rows) {
            csv.append(asOf).append(',').append(r[0]).append(',').append(r[1]).append(',').append(r[2]).append(',').append(r[3]).append(",\"")
                    .append(source.replace("\"", "\"\"")).append("\"\n");
        }
        var job = Actors.as(preparer, () -> ImportTestSupport.upload(ctx, "LEAVE_BALANCES", "leave-" + asOf + ".csv",
                new ByteArrayInputStream(csv.toString().getBytes(StandardCharsets.UTF_8))));
        if (job.invalidRows() > 0 || !"VALIDATED".equals(job.status())) {
            throw new IllegalStateException("Leave balances upload " + job.status() + ": " + ImportTestSupport.errors(ctx, job.id()));
        }
        Actors.as(preparer, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_LEAVE_BALANCES", job.id(), approver);
    }

    /** Proposes the accrual and, with {@code approver}, approves it; returns the adjustment posted. */
    public BigDecimal leaveAccrual(long preparer, Long approver, LocalDate asOf, String fund, UUID unit) {
        var leave = ctx.getBean(LeaveAccrualService.class);
        var a = Actors.as(preparer, () -> leave.propose(new LeaveAccrualService.AccrualInput(asOf, fund, unit)));
        if (approver != null) {
            Actors.as((long) approver, () -> leave.approve(a.id()));
        }
        return a.adjustment();
    }

    /** Each item: description, PERMANENT or TEMPORARY, amount, closing difference (or null). */
    public IncomeTaxService.Computation incomeTax(long preparer, Long approver, int year, String fund, UUID unit, List<String[]> items, boolean recoverable) {
        var tax = ctx.getBean(IncomeTaxService.class);
        var t = Actors.as(preparer, () -> tax.propose(new IncomeTaxService.TaxInput(year, fund, unit, items.stream().map(i -> new IncomeTaxService.Item(i[0], i[1],
                new BigDecimal(i[2]), i[3] == null ? null : new BigDecimal(i[3]))).toList(), recoverable)));
        if (approver != null) {
            Actors.as((long) approver, () -> tax.approve(t.id()));
        }
        return t.computation();
    }

    /** Records and approves a disclosure. */
    public void disclosure(long writer, long approver, int year, String kind, String title, String details, String party, String relationship, String amount,
            String balance, LocalDate eventDate, Boolean adjusting, String journalNo) {
        var d = ctx.getBean(Disclosures.class);
        var v = Actors.as(writer, () -> d.create(new Disclosures.DisclosureInput(year, kind, title, details, party, relationship,
                amount == null ? null : new BigDecimal(amount), balance == null ? null : new BigDecimal(balance), eventDate, adjusting, journalNo)));
        Actors.as(approver, () -> d.approve(v.id()));
    }
}
