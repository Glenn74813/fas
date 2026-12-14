package ph.gov.pcso.fas.assistant.internal;

import com.anthropic.core.JsonValue;
import com.anthropic.models.beta.messages.BetaTool;
import com.anthropic.models.beta.messages.BetaToolUseBlock;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.financialreporting.ReportingApi;
import ph.gov.pcso.fas.shared.error.DomainException;

/**
 * The assistant's read-only tools. Each runs as the signed-in user through {@link ReportingApi}, which applies the same
 * permission checks as the screens, and each call is recorded in the audit trail. None changes anything.
 */
@Component
class AssistantTools {

    private static final Logger log = LoggerFactory.getLogger(AssistantTools.class);

    static final String LIST_DATASETS = "list_report_datasets";
    static final String RUN_REPORT = "run_report";
    static final String MY_DASHBOARD = "my_dashboard";

    /** Rows of a report shown to the model; the user can open the full report in Ad hoc reports. */
    static final int MAX_ROWS = 200;

    /** What one tool call returned: the text for the model, and whether it failed. */
    record Outcome(String content, boolean error) {
    }

    private final ReportingApi reporting;
    private final AuditTrail audit;
    private final ObjectMapper json;

    AssistantTools(ReportingApi reporting, AuditTrail audit, ObjectMapper json) {
        this.reporting = reporting;
        this.audit = audit;
        this.json = json;
    }

    List<BetaTool> definitions() {
        return List.of(
                tool(LIST_DATASETS, """
                        Lists the sets of FAS records this user may report on (e.g. posted journal lines, disbursement vouchers, \
                        receivables), with each field's key, label, kind (TEXT, DATE, AMOUNT), the values a TEXT field takes, and \
                        the filter operators it accepts. Call this before run_report and use only the keys it returns.""",
                        Map.of(), List.of()),
                tool(RUN_REPORT, """
                        Runs a read-only ad hoc report over one dataset for a period, with this user's permissions, and returns \
                        the column headers, up to 200 rows and the totals. Columns are fields as they are, dates bucketed (DAY, \
                        MONTH, QUARTER, YEAR), or summaries (SUM, AVG, MIN, MAX of an AMOUNT; COUNT of records, with field \
                        omitted, or of a field). When any column is a summary, the other columns group the rows. The period \
                        (from, to) applies to the dataset's period field and may span at most five years.""",
                        Map.of("dataset", Map.of("type", "string", "description", "Dataset code from list_report_datasets"),
                                "columns", Map.of("type", "array", "minItems", 1, "items", Map.of("type", "object", "properties", Map.of(
                                        "field", Map.of("type", "string", "description", "Field key; omit for COUNT of records"),
                                        "aggregate", Map.of("type", "string", "enum", List.of("SUM", "AVG", "MIN", "MAX", "COUNT")),
                                        "bucket", Map.of("type", "string", "enum", List.of("DAY", "MONTH", "QUARTER", "YEAR"))))),
                                "filters", Map.of("type", "array", "items", Map.of("type", "object", "properties", Map.of(
                                        "field", Map.of("type", "string"),
                                        "op", Map.of("type", "string", "description", "An operator the field accepts, e.g. EQ, IN, CONTAINS, GT, BETWEEN"),
                                        "values", Map.of("type", "array", "items", Map.of("type", "string"))), "required", List.of("field", "op"))),
                                "sort", Map.of("type", "array", "items", Map.of("type", "object", "properties", Map.of(
                                        "column", Map.of("type", "integer", "description", "0-based index into columns"),
                                        "direction", Map.of("type", "string", "enum", List.of("ASC", "DESC"))), "required", List.of("column"))),
                                "from", Map.of("type", "string", "format", "date", "description", "First day of the period, YYYY-MM-DD"),
                                "to", Map.of("type", "string", "format", "date", "description", "Last day of the period, YYYY-MM-DD")),
                        List.of("dataset", "columns", "from", "to")),
                tool(MY_DASHBOARD, """
                        Returns the figures on this user's role dashboard (e.g. vouchers approved but not yet paid, checks to \
                        release), each with its area, label, value, kind (COUNT or AMOUNT), and whether it needs attention.""",
                        Map.of(), List.of()));
    }

    /** Runs one tool call. A refusal or a rule the request breaks goes back to the model as an error it can explain. */
    Outcome run(BetaToolUseBlock call) {
        try {
            return switch (call.name()) {
                case LIST_DATASETS -> {
                    record("AI_TOOL_DATASETS_LISTED", null);
                    yield ok(reporting.reportDatasets());
                }
                case RUN_REPORT -> {
                    var q = parseQuery(call._input());
                    var table = reporting.runReport(q);
                    record("AI_TOOL_REPORT_RUN", q.dataset());
                    yield ok(forModel(table));
                }
                case MY_DASHBOARD -> {
                    record("AI_TOOL_DASHBOARD_READ", null);
                    yield ok(reporting.myDashboard());
                }
                default -> new Outcome("Unknown tool " + call.name(), true);
            };
        } catch (DomainException e) {
            return new Outcome(e.getMessage(), true);
        } catch (IllegalArgumentException e) {
            return new Outcome("The tool input is not valid: " + e.getMessage(), true);
        } catch (RuntimeException e) {
            log.warn("Assistant tool {} failed", call.name(), e);
            return new Outcome("The lookup failed; tell the user to try the screen instead.", true);
        }
    }

    ReportingApi.Query parseQuery(JsonValue input) {
        RunReportInput in = json.convertValue(input.convert(Map.class), RunReportInput.class);
        if (in.dataset() == null || in.dataset().isBlank()) {
            throw new IllegalArgumentException("dataset is required");
        }
        if (in.from() == null || in.to() == null) {
            throw new IllegalArgumentException("from and to are required");
        }
        return new ReportingApi.Query(in.dataset(), in.columns() == null ? List.of() : in.columns(), in.filters() == null ? List.of() : in.filters(),
                in.sort() == null ? List.of() : in.sort(), in.from(), in.to());
    }

    /** At most {@link #MAX_ROWS} rows go to the model, with a note when there were more. */
    static Map<String, Object> forModel(ReportingApi.Table t) {
        var rows = t.rows().size() > MAX_ROWS ? t.rows().subList(0, MAX_ROWS) : t.rows();
        var out = new LinkedHashMap<String, Object>();
        out.put("dataset", t.datasetName());
        out.put("from", t.from());
        out.put("to", t.to());
        out.put("columns", t.headers());
        out.put("rows", rows);
        if (t.totals() != null) {
            out.put("totals", t.totals());
        }
        var cut = t.truncated() || t.rows().size() > MAX_ROWS;
        out.put("rowsShown", rows.size());
        if (cut) {
            out.put("note", "Only the first " + rows.size() + " rows are shown; the full report has more. Totals cover only the rows the report returned"
                    + (t.truncated() ? " (the report itself stopped at " + t.limit() + " rows)." : "."));
        }
        return out;
    }

    record RunReportInput(String dataset, List<ReportingApi.Column> columns, List<ReportingApi.Filter> filters, List<ReportingApi.Sort> sort,
            LocalDate from, LocalDate to) {
    }

    private Outcome ok(Object value) {
        try {
            return new Outcome(json.writeValueAsString(value), false);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private void record(String action, String dataset) {
        var entry = AuditEntry.of("assistant", "tools", action);
        if (dataset != null) {
            entry.object("AdHocDataset", dataset);
        }
        audit.recordIndependently(entry.build());
    }

    private static BetaTool tool(String name, String description, Map<String, Object> properties, List<String> required) {
        var schema = BetaTool.InputSchema.builder()
                .properties(BetaTool.InputSchema.Properties.builder().putAllAdditionalProperties(toJson(properties)).build());
        if (!required.isEmpty()) {
            schema.required(required);
        }
        return BetaTool.builder().name(name).description(description).inputSchema(schema.build()).build();
    }

    private static Map<String, JsonValue> toJson(Map<String, Object> properties) {
        var out = new LinkedHashMap<String, JsonValue>();
        properties.forEach((k, v) -> out.put(k, JsonValue.from(v)));
        return out;
    }
}
