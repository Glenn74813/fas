package ph.gov.pcso.fas.accounting.internal;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.SupportingDocumentsApi;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.systemconfiguration.DataValidation;

/**
 * A journal as the user-defined validation rules of {@link JournalValidationTarget} see it (TOR 1.12, 2.1.11, 2.1.12),
 * the same whether it is keyed on the screen, uploaded or sent through the journal API: its header, its tag and entry
 * kind, the number of supporting documents attached, and per line the account with its type and group, the currency
 * and the reporting dimensions of the office.
 */
@Component
class JournalRuleSubjects {

    /** The reporting dimensions a rule may test on a line (the code of the unit the office falls under). */
    static final List<String> DIMENSIONS = List.of("SECTOR", "DEPARTMENT", "DIVISION", "AREA", "REGION", "BRANCH");

    private final ChartService chart;
    private final OrgDirectory org;
    private final ReportingDimensions dimensions;
    private final ObjectProvider<SupportingDocumentsApi> documents; // lazily: document policies reach modules that post
    private final JdbcClient jdbc;

    JournalRuleSubjects(ChartService chart, OrgDirectory org, ReportingDimensions dimensions, ObjectProvider<SupportingDocumentsApi> documents,
            JdbcClient jdbc) {
        this.chart = chart;
        this.org = org;
        this.dimensions = dimensions;
        this.documents = documents;
        this.jdbc = jdbc;
    }

    static String dimensionKey(String dimension) {
        return dimension.toLowerCase(java.util.Locale.ROOT);
    }

    /** The tag as a rule names it (rules compare text without regard to case). */
    static String tagName(String kind) {
        return switch (kind) {
            case "PRIOR_PERIOD_ERROR" -> "Prior-period error";
            case "CHANGE_IN_ACCOUNTING_POLICY" -> "Change in accounting policy";
            case "CHANGE_IN_ESTIMATE" -> "Change in estimate";
            default -> "COA audit adjustment";
        };
    }

    DataValidation.Subject subject(Journal j) {
        var values = new HashMap<String, Object>();
        values.put("description", j.getDescription());
        values.put("documentDate", j.getDocumentDate());
        values.put("postingDate", j.getPostingDate());
        values.put("totalDebit", j.getTotalDebit());
        values.put("adjustment", j.isAdjustment() ? "Yes" : "No");
        values.put("entryKind", j.getEntryKind());
        values.put("autoReverseOn", j.getAutoReverseOn());
        values.put("tag", j.getId() == null ? null : jdbc.sql("SELECT kind FROM acct.journal_tag WHERE journal_id = :j")
                .param("j", j.getId()).query(String.class).optional().map(JournalRuleSubjects::tagName).orElse(null));
        values.put("attachments", j.getPublicId() == null ? 0 : documents.getObject().count(JournalSupportingDocuments.OWNER, j.getPublicId().toString()));
        var codes = chart.codes(new HashSet<>(j.getLines().stream().map(JournalLine::getAccountId).toList()));
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : j.getLines()) {
            var line = new HashMap<String, Object>();
            line.put("accountCode", codes.get(l.getAccountId()));
            line.put("fund", l.getFundCode());
            line.put("officeCode", org.unit(l.getOrgUnitId()).map(OrgDirectory.UnitRef::code).orElse(null));
            line.put("particulars", l.getDescription());
            line.put("debit", l.getDebit());
            line.put("credit", l.getCredit());
            line.put("subledgerType", l.getSubledgerType());
            line.put("subledgerRef", l.getSubledgerRef());
            lines.add(line);
        }
        enrich(j, lines);
        return new DataValidation.Subject(values, lines);
    }

    /**
     * A journal posted by another module ({@link ModuleJournalValidationTarget}): the request's own values, with the
     * entry kind and, per line, the account type and group, the currency and the reporting dimensions taken from the
     * journal built from it (its lines in the same order).
     */
    DataValidation.Subject subject(ph.gov.pcso.fas.accounting.PostingApi.PostingRequest r, List<String> officeCodes, Journal j) {
        var base = ModuleJournalValidationTarget.subject(r, officeCodes);
        var values = new HashMap<>(base.values());
        values.put("adjustment", r.adjustment() ? "Yes" : "No");
        values.put("entryKind", j.getEntryKind());
        var lines = new ArrayList<Map<String, Object>>();
        base.lines().forEach(l -> lines.add(new HashMap<>(l)));
        enrich(j, lines);
        return new DataValidation.Subject(values, lines);
    }

    /** Adds to each line (in the journal's line order) its account type and group, currency and reporting dimensions. */
    private void enrich(Journal j, List<Map<String, Object>> lines) {
        var groups = new HashMap<Long, String[]>(); // account → type, group (parent account code)
        var offices = new HashMap<Long, Map<String, ReportingDimensions.Value>>();
        var date = j.getPostingDate();
        for (int i = 0; i < lines.size() && i < j.getLines().size(); i++) {
            var l = j.getLines().get(i);
            var line = lines.get(i);
            var group = groups.computeIfAbsent(l.getAccountId(), id -> chart.resolve(id, date).map(r -> new String[] {r.account().getType().name(),
                    r.version().getParentAccountId() == null ? null : chart.codes(java.util.Set.of(r.version().getParentAccountId()))
                            .get(r.version().getParentAccountId())}).orElse(new String[2]));
            line.put("accountType", group[0]);
            line.put("accountGroup", group[1]);
            var dims = offices.computeIfAbsent(l.getOrgUnitId(), u -> dimensions.dimensionsOf(u, date));
            for (var d : DIMENSIONS) {
                var v = dims.get(d);
                line.put(dimensionKey(d), v == null ? null : v.code());
            }
            line.put("currency", l.getFcCurrency() == null ? ExchangeRateService.FUNCTIONAL : l.getFcCurrency());
        }
    }
}
