package ph.gov.pcso.fas.financialreporting;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Read-only reporting the other modules may call on the signed-in user's behalf (e.g. the AI assistant): the ad hoc
 * report builder's records and the role dashboard figures. Every call checks the caller's own permissions exactly as the
 * screens do, and a report is compiled from the records' descriptions only, so nothing a caller sends becomes SQL.
 */
public interface ReportingApi {

    /** One field of a dataset: its kind (TEXT, DATE or AMOUNT), the values a pick list offers, and the filters it takes. */
    record Field(String key, String label, String kind, List<String> choices, List<String> operators) {
    }

    /** A set of records the user may report on. {@code periodField} is the date a report's period applies to. */
    record Dataset(String code, String name, String description, String periodField, List<Field> fields, List<String> defaultFields) {
    }

    /** One output column: a field as it is, bucketed by DAY/MONTH/QUARTER/YEAR (dates), or summarised (SUM, AVG, MIN, MAX, COUNT). */
    record Column(String field, String aggregate, String bucket) {
    }

    record Filter(String field, String op, List<String> values) {
    }

    /** Sort by the column at {@code column} (0-based), ASC or DESC. */
    record Sort(int column, String direction) {
    }

    record Query(String dataset, List<Column> columns, List<Filter> filters, List<Sort> sort, LocalDate from, LocalDate to) {
    }

    /** What a result column holds: TEXT, DATE, AMOUNT or COUNT. */
    record Header(String label, String kind) {
    }

    /** A report's rows (at most {@code limit}; {@code truncated} when there were more) and its totals row, if any. */
    record Table(String dataset, String datasetName, LocalDate from, LocalDate to, List<Header> headers, List<List<Object>> rows,
            List<Object> totals, boolean truncated, int limit) {
    }

    /** A role dashboard figure, e.g. vouchers approved but not yet paid. */
    record Figure(String area, String label, BigDecimal value, String kind, String note, boolean attention, String link) {
    }

    /** The datasets the signed-in user may report on. */
    List<Dataset> reportDatasets();

    /** Runs a report for the signed-in user; refused unless they may run ad hoc reports and read the dataset. */
    Table runReport(Query query);

    /** The signed-in user's role dashboard figures. */
    List<Figure> myDashboard();
}
