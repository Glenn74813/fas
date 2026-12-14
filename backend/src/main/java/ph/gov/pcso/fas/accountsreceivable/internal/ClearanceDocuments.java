package ph.gov.pcso.fas.accountsreceivable.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.ReportDocuments;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.reporting.ClearanceCheck;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The clearance of an outgoing accountable officer (PD 1445 s.101; GAM Vol. I ch. 6): what they still answer for in
 * every module (cash advances, property, petty cash, collections), or that they are cleared of money and property
 * accountability as of the date it is printed.
 */
@Component
class ClearanceDocuments extends ReportDocuments {

    private final JdbcClient jdbc;
    private final List<ClearanceCheck> checks;
    private final AccessGuard access;
    private final BusinessClock clock;

    ClearanceDocuments(JdbcClient jdbc, List<ClearanceCheck> checks, AccessGuard access, BusinessClock clock) {
        this.jdbc = jdbc;
        this.checks = checks;
        this.access = access;
        this.clock = clock;
    }

    /** Readers of the receivables screens see the history of these documents (TOR 1.8); pseudo-types without a workflow show the audit trail. */
    @Override
    public Map<String, String> timelinePermissions() {
        return Map.of("AR_REMITTANCE_TRANSFER", AgentService.READ, "AR_WRITE_OFF", AgentService.READ, "AR_FEE", AgentService.READ, "AR_LIQUIDATION",
                AgentService.READ, "AR_ALLOWANCE", AgentService.READ, "AR_LETTER_RELEASE", AgentService.READ, "AR_CASH_ADVANCE", AgentService.READ);
    }

    @Override
    protected LocalDate today() {
        return clock.today();
    }

    @Override
    protected List<Report> reports() {
        return List.of(new Report("OFFICER_CLEARANCE", "Clearance of money and property accountability", "the employee's ID",
                List.of("employeeName", "employeeNo", "position", "office", "asOf", "cleared", "count", "total", "items[area, what, reference, amount]", "copyLabel",
                        "printedBy", "printedAt"),
                this::clearance));
    }

    private Map<String, Object> clearance(Request r) {
        access.requireAny(EmployeeAdvanceService.MANAGE);
        var id = r.id("Employee");
        var e = jdbc.sql("""
                SELECT e.id, e.employee_no, e.name, e.position, u.name, e.fas_user_id, e.org_unit_id FROM ar.employee e JOIN org.v_unit u ON u.id = e.org_unit_id
                WHERE e.public_id = :id""").param("id", id).query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                    rs.getString(5), rs.getObject(6) == null ? null : rs.getLong(6), rs.getLong(7)}).optional().orElseThrow(() -> new Errors.NotFound("Employee " + id));
        ArScopes.requireUnit(access, EmployeeAdvanceService.MANAGE, (Long) e[6], "Employee " + id);
        var items = new ArrayList<ClearanceCheck.Item>();
        checks.forEach(c -> items.addAll(c.open((Long) e[0], (Long) e[5])));
        items.sort(java.util.Comparator.comparing(ClearanceCheck.Item::area));
        var m = new HashMap<String, Object>();
        m.put("employeeName", e[2]);
        m.put("employeeNo", e[1]);
        m.put("position", text(e[3]));
        m.put("office", text(e[4]));
        m.put("asOf", date(clock.today()));
        m.put("cleared", items.isEmpty());
        m.put("count", String.valueOf(items.size()));
        m.put("total", amount(sum(items.stream().map(i -> i.amount() == null ? BigDecimal.ZERO : i.amount()).toList())));
        m.put("items", items.stream().map(i -> row("area", i.area(), "what", i.what(), "reference", text(i.reference()), "amount", amount(i.amount()))).toList());
        return m;
    }
}
