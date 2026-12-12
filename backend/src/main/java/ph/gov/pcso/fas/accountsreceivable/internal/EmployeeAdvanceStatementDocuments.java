package ph.gov.pcso.fas.accountsreceivable.internal;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.ReportDocuments;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The account statement of an employee's overdue unliquidated cash advances (TOR 16.2(a); COA Circular 97-002 on the
 * liquidation of cash advances), printed through PCSO's approved template, one employee a page with an acknowledgment
 * slip. The ref is an employee number, or {@code batch} for every employee with an overdue advance (parameter
 * {@code office}: an office code); either may end in {@code @YYYY-MM-DD}, the statement date (parameter {@code asOf}
 * otherwise).
 */
@Component
class EmployeeAdvanceStatementDocuments extends ReportDocuments {

    static final String TYPE = "EMPLOYEE_ADVANCE_STATEMENT";

    private static final List<String> TOP = List.of("title", "asOf", "selection", "count", "hasStatements", "grandTotal");
    private static final List<String> STATEMENT = List.of("employeeNo", "employeeName",
            "rows[caNo, caDate, liquidationDue, amount, liquidated, refunded, unliquidated, daysOverdue]", "position", "office", "totalUnliquidated",
            "maxDaysOverdue");

    private final EmployeeAdvanceService advances;
    private final OrgDirectory org;
    private final BusinessClock clock;

    EmployeeAdvanceStatementDocuments(EmployeeAdvanceService advances, OrgDirectory org, BusinessClock clock) {
        this.advances = advances;
        this.org = org;
        this.clock = clock;
    }

    @Override
    protected LocalDate today() {
        return clock.today();
    }

    @Override
    protected List<Report> reports() {
        var fields = new ArrayList<>(TOP);
        fields.add("groups[" + String.join(", ", STATEMENT) + "]");
        return List.of(new Report(TYPE, "Statement of overdue cash advances (employee)",
                "an employee number or batch; @YYYY-MM-DD may follow (the statement date)", fields, this::fill));
    }

    @Override
    public Map<String, Object> sample(String documentType) {
        if (!TYPE.equals(documentType)) {
            return Map.of();
        }
        var m = sampleOf(TOP);
        m.put("groups", List.of(sampleOf(STATEMENT)));
        return m;
    }

    private Map<String, Object> fill(Request r) {
        var ref = r.ref();
        var at = ref.indexOf('@');
        var asOf = parse(r.param("asOf"));
        if (at >= 0) {
            asOf = parse(ref.substring(at + 1));
            ref = ref.substring(0, at).trim();
        }
        if (asOf == null) {
            asOf = r.today();
        }
        var batch = ref.isBlank() || ref.equalsIgnoreCase("batch");
        var office = batch ? r.param("office") : null;
        var employee = ref;
        var list = advances.overdueStatements(asOf, office).stream().filter(s -> batch || s.employeeNo().equalsIgnoreCase(employee)).toList();
        if (!batch && list.isEmpty()) {
            throw new Errors.NotFound("Overdue cash advances of employee " + employee + " as of " + date(asOf));
        }
        var on = asOf;
        var m = new HashMap<String, Object>();
        m.put("title", "STATEMENT OF OVERDUE CASH ADVANCES");
        m.put("asOf", date(asOf));
        m.put("selection", batch ? (office == null ? "All offices" : "Office: " + officeName(office, on)) : "");
        m.put("count", String.valueOf(list.size()));
        m.put("hasStatements", !list.isEmpty());
        m.put("grandTotal", amount(sum(list.stream().map(EmployeeAdvanceService.OverdueStatement::totalUnliquidated).toList())));
        m.put("groups", list.stream().map(s -> {
            var g = new LinkedHashMap<String, Object>();
            g.put("employeeNo", s.employeeNo());
            g.put("employeeName", s.employeeName());
            g.put("rows", s.advances().stream().map(a -> row("caNo", a.caNo(), "caDate", date(a.caDate()), "liquidationDue", date(a.liquidationDue()), "amount",
                    amount(a.amount()), "liquidated", amountOrBlank(a.liquidated()), "refunded", amountOrBlank(a.refunded()), "unliquidated",
                    amount(a.unliquidated()), "daysOverdue", String.valueOf(a.daysOverdue()))).toList());
            g.put("position", text(s.position()));
            g.put("office", officeName(s.orgUnitCode(), on));
            g.put("totalUnliquidated", amount(s.totalUnliquidated()));
            g.put("maxDaysOverdue", String.valueOf(s.maxDaysOverdue()));
            return (Map<String, Object>) g;
        }).toList());
        m.put(DOCUMENT_DATE, asOf);
        return m;
    }

    private String officeName(String code, LocalDate on) {
        return code == null ? "" : org.unitByCodeOn(code, on).map(OrgDirectory.UnitRef::name).orElse(code);
    }

    private static LocalDate parse(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(s.trim());
        } catch (DateTimeParseException e) {
            throw new Errors.RuleViolation("DATE_INVALID", "Give the date as YYYY-MM-DD: " + s);
        }
    }
}
