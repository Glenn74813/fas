package ph.gov.pcso.fas.procurement.internal;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.DocumentDataSource;
import ph.gov.pcso.fas.documents.ReportDocuments;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The PPMP and APP printed through the document templates (TOR 24.2.13, 24.3, 1.22), each with a built-in placeholder
 * format after the GPPB forms until PCSO approves its own template. The ref is the as-of date (or {@code today}); params
 * {@code year} (the plan's year; the as-of date's year by default), {@code office} and {@code fund}.
 */
@Component
class ProcurementPlanDocuments implements DocumentDataSource {

    static final String PPMP = "PROC_PPMP";
    static final String APP = "PROC_APP";

    private static final String ROW = "projectType, quantitySize, mode, preProcurementConference, procurementStart, procurementEnd, deliveryPeriod, "
            + "earlyProcurement, postingSchedule, bidOpeningSchedule, awardSchedule, contractSchedule, sourceOfFunds, estimatedBudget, mooe, co, "
            + "supportingDocuments, remarks, planKind";
    private static final List<String> PPMP_FIELDS = List.of("yearNo", "asOf", "status", "layout", "agency",
            "plans[officeName, fundName, total, rows[no, itemCode, project, " + ROW + "]]", "total", "amendments", "supplementals", "printedBy",
            "printedAt");
    private static final List<String> APP_FIELDS = List.of("yearNo", "asOf", "status", "layout", "agency",
            "rows[no, papCode, project, endUser, " + ROW + "]", "funds[fundName, total, mooe, co]", "total", "mooe", "co", "amendments",
            "supplementals", "printedBy", "printedAt");

    private final ProcurementPlanForms forms;
    private final BusinessClock clock;

    ProcurementPlanDocuments(ProcurementPlanForms forms, BusinessClock clock) {
        this.forms = forms;
        this.clock = clock;
    }

    @Override
    public List<DocumentType> documentTypes() {
        var hint = "the as-of date (YYYY-MM-DD or today); params year, office and fund";
        return List.of(new DocumentType(PPMP, "Project Procurement Management Plan (PPMP)", hint, PPMP_FIELDS)
                        .withPlaceholder("documents/placeholders/PROC_PPMP.html"),
                new DocumentType(APP, "Annual Procurement Plan (APP)", hint, APP_FIELDS).withPlaceholder("documents/placeholders/PROC_APP.html"));
    }

    @Override
    public Map<String, Object> data(String documentType, String ref, Map<String, String> params) {
        var p = params == null ? Map.<String, String>of() : params;
        LocalDate asOf;
        try {
            asOf = ref == null || ref.isBlank() || ref.trim().equalsIgnoreCase("today") ? clock.today() : LocalDate.parse(ref.trim());
        } catch (DateTimeParseException e) {
            throw new Errors.NotFound("As-of date " + ref);
        }
        int year;
        try {
            year = p.get("year") == null || p.get("year").isBlank() ? asOf.getYear() : Integer.parseInt(p.get("year").trim());
        } catch (NumberFormatException e) {
            throw new Errors.NotFound("Plan year " + p.get("year"));
        }
        return switch (documentType) {
            case PPMP -> ppmp(forms.ppmp(year, asOf, p.get("office"), p.get("fund")));
            case APP -> app(forms.app(year, asOf, p.get("office"), p.get("fund")));
            default -> throw new Errors.NotFound("Document type " + documentType);
        };
    }

    private Map<String, Object> ppmp(ProcurementPlanForms.PpmpReport r) {
        var m = header(r.yearNo(), r.asOf(), r.status(), r.amendments(), r.supplementals());
        var plans = new ArrayList<Map<String, Object>>();
        for (var p : r.plans()) {
            var rows = new ArrayList<Map<String, Object>>();
            for (var row : p.rows()) {
                rows.add(row(rows.size() + 1, row));
            }
            plans.add(Map.of("officeName", p.officeName(), "fundName", p.fundName(), "total", ReportDocuments.amount(p.total()), "rows", rows));
        }
        m.put("plans", plans);
        m.put("total", ReportDocuments.amount(r.total()));
        return m;
    }

    private Map<String, Object> app(ProcurementPlanForms.AppReport r) {
        var m = header(r.yearNo(), r.asOf(), r.status(), r.amendments(), r.supplementals());
        var rows = new ArrayList<Map<String, Object>>();
        for (var row : r.rows()) {
            rows.add(row(rows.size() + 1, row));
        }
        m.put("rows", rows);
        m.put("funds", r.funds().stream().map(f -> Map.<String, Object>of("fundName", f.fundName(), "total", ReportDocuments.amount(f.total()), "mooe",
                ReportDocuments.amount(f.mooe()), "co", ReportDocuments.amount(f.co()))).toList());
        m.put("total", ReportDocuments.amount(r.total()));
        m.put("mooe", ReportDocuments.amount(r.mooe()));
        m.put("co", ReportDocuments.amount(r.co()));
        return m;
    }

    private static Map<String, Object> header(int year, LocalDate asOf, String status, int amendments, int supplementals) {
        var m = new HashMap<String, Object>();
        m.put("yearNo", String.valueOf(year));
        m.put("asOf", ReportDocuments.date(asOf));
        m.put("status", status);
        m.put("layout", ProcurementPlanForms.LAYOUT);
        m.put("agency", "Philippine Charity Sweepstakes Office");
        m.put("amendments", String.valueOf(amendments));
        m.put("supplementals", String.valueOf(supplementals));
        m.put(DOCUMENT_DATE, asOf);
        return m;
    }

    private static Map<String, Object> row(int no, ProcurementPlanForms.PlanRow r) {
        var m = new HashMap<String, Object>();
        m.put("no", String.valueOf(no));
        m.put("papCode", ReportDocuments.text(r.papCode()));
        m.put("itemCode", r.itemCode());
        m.put("project", r.project());
        m.put("endUser", r.officeName());
        m.put("projectType", typeName(r.projectType()));
        m.put("quantitySize", r.quantitySize());
        m.put("mode", ReportDocuments.text(r.mode()));
        m.put("preProcurementConference", r.preProcurementConference() ? "Yes" : "No");
        m.put("procurementStart", ReportDocuments.text(r.procurementStart()));
        m.put("procurementEnd", ReportDocuments.text(r.procurementEnd()));
        m.put("deliveryPeriod", ReportDocuments.text(r.deliveryPeriod()));
        m.put("earlyProcurement", r.earlyProcurement() ? "Yes" : "No");
        m.put("postingSchedule", ReportDocuments.text(r.postingSchedule()));
        m.put("bidOpeningSchedule", ReportDocuments.text(r.bidOpeningSchedule()));
        m.put("awardSchedule", ReportDocuments.text(r.awardSchedule()));
        m.put("contractSchedule", ReportDocuments.text(r.contractSchedule()));
        m.put("sourceOfFunds", r.fundName());
        m.put("estimatedBudget", ReportDocuments.amount(r.estimatedBudget()));
        m.put("mooe", ReportDocuments.amountOrBlank(r.mooe()));
        m.put("co", ReportDocuments.amountOrBlank(r.co()));
        m.put("supportingDocuments", ReportDocuments.text(r.supportingDocuments()));
        m.put("remarks", remarks(r));
        m.put("planKind", ReportDocuments.words(r.planKind()));
        return m;
    }

    /** The remarks, with the amendment or supplemental it comes from (RA 12009 IRR: the APP is updated by amendments). */
    static String remarks(ProcurementPlanForms.PlanRow r) {
        var kind = switch (r.planKind()) {
            case "AMENDMENT" -> "Amendment " + r.revisionNo() + ", " + ReportDocuments.date(r.approvedOn());
            case "SUPPLEMENTAL" -> "Supplemental, " + ReportDocuments.date(r.approvedOn());
            default -> "";
        };
        var text = r.remarks() == null ? "" : r.remarks();
        return kind.isEmpty() ? text : text.isEmpty() ? kind : kind + ": " + text;
    }

    static String typeName(String type) {
        return switch (type) {
            case "INFRASTRUCTURE" -> "Infrastructure";
            case "CONSULTING" -> "Consulting services";
            default -> "Goods";
        };
    }

    @Override
    public Map<String, Object> sample(String documentType) {
        var s = ReportDocuments.sampleOf(PPMP.equals(documentType) ? PPMP_FIELDS : APP_FIELDS);
        if (PPMP.equals(documentType)) {
            var row = ReportDocuments.sampleOf(List.of(("no, itemCode, project, " + ROW).split(",\\s*")));
            var plan = new HashMap<String, Object>(ReportDocuments.sampleOf(List.of("officeName", "fundName", "total")));
            plan.put("rows", List.of(row));
            s = new HashMap<>(s);
            s.put("plans", List.of(plan));
        }
        return s;
    }
}
