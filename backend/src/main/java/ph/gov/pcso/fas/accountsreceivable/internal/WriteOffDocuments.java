package ph.gov.pcso.fas.accountsreceivable.internal;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.DocumentDataSource;
import ph.gov.pcso.fas.documents.ReportDocuments;
import ph.gov.pcso.fas.documents.SupportingDocumentsApi;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The printed write-off papers (Increment 160), each with a built-in placeholder format until PCSO approves its own: the
 * write-off request with its schedule of accounts written off (the request and schedule COA Circular No. 2016-005 asks the
 * agency to submit with the supporting documents), and the report of accounts written off and recovered in a period.
 */
@Component
class WriteOffDocuments implements DocumentDataSource {

    static final String REQUEST = "AR_WRITE_OFF_REQUEST";
    static final String REPORT = "AR_WRITTEN_OFF_ACCOUNTS";

    private static final List<String> REQUEST_FIELDS = List.of("requestNo", "requestDate", "debtorKind", "partyName", "partyRef", "office", "groundName",
            "reason", "total", "method", "status", "bandAuthority", "basis", "externalRef", "externalDate", "postedOn",
            "lines[no, reference, description, fund, account, incurredOn, lastMovementOn, amount]", "documents[kind]", "missing[kind]", "hasMissing", "copyLabel",
            "printedBy", "printedAt");
    private static final List<String> REPORT_FIELDS = List.of("period", "rows[requestNo, debtorKind, partyName, ground, postedOn, authority, externalRef, amount, "
            + "recovered, outstanding]", "recoveries[requestNo, partyName, recoveredOn, receiptRef, amount]", "totalWrittenOff", "totalRecovered", "printedBy",
            "printedAt");

    private final WriteOffRequestService requests;
    private final SupportingDocumentsApi documents;
    private final BusinessClock clock;

    WriteOffDocuments(WriteOffRequestService requests, SupportingDocumentsApi documents, BusinessClock clock) {
        this.requests = requests;
        this.documents = documents;
        this.clock = clock;
    }

    @Override
    public List<DocumentType> documentTypes() {
        return List.of(new DocumentType(REQUEST, "Write-off request and schedule of accounts", "the write-off request's ID", REQUEST_FIELDS)
                        .withPlaceholder("documents/placeholders/AR_WRITE_OFF_REQUEST.html"),
                new DocumentType(REPORT, "Report of accounts written off and recovered", "a period (YYYY-MM-DD:YYYY-MM-DD) or a date (its year to that date)",
                        REPORT_FIELDS).withPlaceholder("documents/placeholders/AR_WRITTEN_OFF_ACCOUNTS.html"));
    }

    @Override
    public Map<String, String> timelinePermissions() {
        return Map.of(WriteOffRequestService.WORKFLOW, AgentService.READ, WriteOffRequestService.RECOVERY_WORKFLOW, AgentService.READ);
    }

    @Override
    public Map<String, Object> data(String documentType, String ref, Map<String, String> params) {
        return switch (documentType) {
            case REQUEST -> request(ref);
            case REPORT -> report(ref);
            default -> throw new Errors.NotFound("Document type " + documentType);
        };
    }

    private Map<String, Object> request(String ref) {
        UUID id;
        try {
            id = UUID.fromString(ref == null ? "" : ref.trim());
        } catch (IllegalArgumentException e) {
            throw new Errors.NotFound("Write-off request " + ref);
        }
        var r = requests.get(id);
        var check = requests.check(id);
        var m = new HashMap<String, Object>();
        m.put("requestNo", r.requestNo());
        var date = r.requestedAt().atZone(BusinessClock.BUSINESS_ZONE).toLocalDate();
        m.put("requestDate", ReportDocuments.date(date));
        m.put("debtorKind", kind(r.debtorType()));
        m.put("partyName", r.partyName());
        m.put("partyRef", r.partyRef());
        m.put("office", r.office());
        m.put("groundName", r.groundName());
        m.put("reason", r.reason());
        m.put("total", ReportDocuments.amount(r.amount()));
        var method = r.method() != null ? r.method() : check.method();
        m.put("method", "DIRECT".equals(method) ? "Directly as an expense" : "Against the allowance for impairment");
        m.put("status", ReportDocuments.words(r.status()));
        m.put("bandAuthority", ReportDocuments.text(r.bandAuthority() != null ? r.bandAuthority() : check.authority()));
        m.put("basis", "Write-off policy (ar.writeoff-policy) in force; COA Circular No. 2016-005 as amended by COA Circular No. 2023-008");
        m.put("externalRef", ReportDocuments.text(r.externalRef()));
        m.put("externalDate", r.externalDate() == null ? "" : ReportDocuments.date(r.externalDate()));
        m.put("postedOn", r.postedOn() == null ? "" : ReportDocuments.date(r.postedOn()));
        m.put("lines", r.lines().stream().map(l -> ReportDocuments.row("no", String.valueOf(l.lineNo()), "reference", l.reference(), "description",
                l.description(), "fund", l.fundCode(), "account", l.accountCode(), "incurredOn", ReportDocuments.date(l.incurredOn()), "lastMovementOn",
                l.lastMovementOn() == null ? "none" : ReportDocuments.date(l.lastMovementOn()), "amount", ReportDocuments.amount(l.amount()))).toList());
        m.put("documents", documents.kinds(WriteOffRequestDocuments.OWNER, id.toString()).stream().map(k -> ReportDocuments.row("kind", k)).toList());
        var missing = "DRAFT".equals(r.status()) ? check.missingDocuments() : List.<String>of();
        m.put("missing", missing.stream().map(k -> ReportDocuments.row("kind", k)).toList());
        m.put("hasMissing", !missing.isEmpty());
        m.put(DOCUMENT_DATE, date);
        if (!"POSTED".equals(r.status())) {
            m.put(NOT_FINAL, "NOT YET APPROVED AND POSTED");
        }
        return ReportDocuments.trail(m, List.of(WriteOffRequestService.WORKFLOW), r.id(), r.requestNo());
    }

    private Map<String, Object> report(String ref) {
        LocalDate from;
        LocalDate to;
        var s = ref == null ? "" : ref.trim();
        try {
            if (s.contains(":")) {
                from = LocalDate.parse(s.substring(0, s.indexOf(':')));
                to = LocalDate.parse(s.substring(s.indexOf(':') + 1));
            } else {
                to = s.isEmpty() || s.equalsIgnoreCase("today") ? clock.today() : LocalDate.parse(s);
                from = to.withDayOfYear(1);
            }
        } catch (java.time.format.DateTimeParseException e) {
            throw new Errors.RuleViolation("DATE_INVALID", "Give the period as YYYY-MM-DD:YYYY-MM-DD");
        }
        var rep = requests.report(from, to);
        var m = new HashMap<String, Object>();
        m.put("period", ReportDocuments.periodLabel(new LocalDate[] {rep.from(), rep.to()}));
        m.put("rows", rep.writtenOff().stream().map(r -> ReportDocuments.row("requestNo", r.requestNo(), "debtorKind", kind(r.debtorType()), "partyName",
                r.partyName(), "ground", r.ground(), "postedOn", ReportDocuments.date(r.postedOn()), "authority", r.authority(), "externalRef", r.externalRef(),
                "amount", ReportDocuments.amount(r.amount()), "recovered", ReportDocuments.amount(r.recovered()), "outstanding",
                ReportDocuments.amount(r.outstanding()))).toList());
        m.put("recoveries", rep.recovered().stream().map(c -> ReportDocuments.row("requestNo", c.requestNo(), "partyName", c.partyName(), "recoveredOn",
                ReportDocuments.date(c.recoveredOn()), "receiptRef", c.receiptRef(), "amount", ReportDocuments.amount(c.amount()))).toList());
        m.put("totalWrittenOff", ReportDocuments.amount(rep.totalWrittenOff()));
        m.put("totalRecovered", ReportDocuments.amount(rep.totalRecovered()));
        m.put(DOCUMENT_DATE, rep.to());
        return m;
    }

    static String kind(String type) {
        return switch (type == null ? "" : type) {
            case "AGENT" -> "Agent";
            case "EMPLOYEE" -> "Officer or employee";
            case "CUSTOMER" -> "Billing customer";
            default -> "Other debtor";
        };
    }

    @Override
    public Map<String, Object> sample(String documentType) {
        return ReportDocuments.sampleOf(REQUEST.equals(documentType) ? REQUEST_FIELDS : REPORT_FIELDS);
    }
}
