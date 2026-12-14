package ph.gov.pcso.fas.accountsreceivable.internal;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.ReportDocuments;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/** The Liquidation Report of a cash advance (GAM Vol. II), printed through PCSO's approved template. */
@Component
class LiquidationDocuments extends ReportDocuments {

    private final LiquidationRepository liquidations;
    private final CashAdvanceRepository advances;
    private final EmployeeRepository employees;
    private final OrgDirectory org;
    private final AccessGuard access;
    private final BusinessClock clock;

    LiquidationDocuments(LiquidationRepository liquidations, CashAdvanceRepository advances, EmployeeRepository employees, OrgDirectory org, AccessGuard access,
            BusinessClock clock) {
        this.liquidations = liquidations;
        this.advances = advances;
        this.employees = employees;
        this.org = org;
        this.access = access;
        this.clock = clock;
    }

    @Override
    protected LocalDate today() {
        return clock.today();
    }

    @Override
    protected List<Report> reports() {
        return List.of(new Report("LIQUIDATION_REPORT", "Liquidation Report (LR)", "the liquidation's ID",
                List.of("lrDate", "caNo", "caDate", "fundCluster", "responsibilityCenter", "employeeName", "position", "purpose",
                        "lines[description, documentRef, accountCode, amount]", "totalExpenses", "advanceAmount", "refund", "refundReference", "balance",
                        "status", "copyLabel", "printedBy", "printedAt"),
                this::report));
    }

    private Map<String, Object> report(Request r) {
        access.requireAny(AgentService.READ);
        var l = liquidations.findByPublicId(r.id("Liquidation")).orElseThrow(() -> new Errors.NotFound("Liquidation"));
        var ca = advances.findById(l.getCashAdvanceId()).orElseThrow();
        access.requireRecord(AgentService.READ, ca.getOrgUnitId(), ca.getFundCode(), "Liquidation");
        var emp = employees.findById(ca.getEmployeeId()).orElseThrow();
        var lines = l.getLines().stream().map(x -> row("description", x.getDescription(), "documentRef", x.getDocumentRef(), "accountCode", x.getAccountCode(),
                "amount", amount(x.getAmount()))).toList();
        var m = new HashMap<String, Object>();
        m.put("lrDate", date(l.getLiquidationDate()));
        m.put("caNo", ca.getCaNo());
        m.put("caDate", date(ca.getCaDate()));
        m.put("fundCluster", ca.getFundCode());
        m.put("responsibilityCenter", org.unit(ca.getOrgUnitId()).map(OrgDirectory.UnitRef::code).orElse(""));
        m.put("employeeName", emp.getName());
        m.put("position", emp.getPosition() == null ? "" : emp.getPosition());
        m.put("purpose", ca.getPurpose());
        m.put("lines", lines);
        m.put("totalExpenses", amount(l.expenses()));
        m.put("advanceAmount", amount(ca.getAmount()));
        m.put("refund", amountOrBlank(l.getRefundAmount()));
        m.put("refundReference", l.getRefundReference() == null ? "" : l.getRefundReference());
        m.put("balance", amount(ca.getAmount().subtract(l.expenses()).subtract(l.getRefundAmount() == null ? java.math.BigDecimal.ZERO : l.getRefundAmount())));
        m.put("status", words(l.getStatus()));
        return m;
    }
}
