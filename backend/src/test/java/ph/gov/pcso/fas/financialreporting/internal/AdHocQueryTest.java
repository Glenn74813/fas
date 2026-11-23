package ph.gov.pcso.fas.financialreporting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.financialreporting.internal.AdHocQuery.Column;
import ph.gov.pcso.fas.financialreporting.internal.AdHocQuery.Definition;
import ph.gov.pcso.fas.financialreporting.internal.AdHocQuery.Filter;
import ph.gov.pcso.fas.financialreporting.internal.AdHocQuery.Sort;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.reporting.AdHocDataset;

/** The ad hoc query builder (MP-5.6-21): only the dataset's own expressions reach the SQL, and every value is bound. */
@Tag("MP-5.6-21")
class AdHocQueryTest {

    static final LocalDate FROM = LocalDate.of(2026, 1, 1);
    static final LocalDate TO = LocalDate.of(2026, 12, 31);

    static final AdHocDataset DS = new AdHocDataset() {
        public String code() { return "T"; }
        public String name() { return "Test"; }
        public String description() { return "test"; }
        public String readPermission() { return "t:read"; }
        public String from() { return "t.thing x"; }
        public String where() { return "x.live = 1"; }
        public String periodField() { return "day"; }
        public List<Field> fields() {
            return List.of(Field.date("day", "Day", "x.day"), Field.text("name", "Name", "x.name"),
                    Field.choice("status", "Status", "x.status", List.of("A", "B")), Field.amount("amount", "Amount", "x.amount"));
        }
        public List<String> defaultFields() { return List.of("day", "name"); }
    };

    private static Definition def(List<Column> cols, List<Filter> filters, List<Sort> sort) {
        return new Definition("T", cols, filters, sort);
    }

    @Test
    void aListingSelectsTheChosenFieldsInPeriodOrderAndTotalsAmounts() {
        var q = AdHocQuery.compile(DS, def(List.of(new Column("day", null, null), new Column("name", null, null), new Column("amount", null, null)),
                List.of(), List.of()), FROM, TO, 101);
        assertThat(q.sql()).isEqualTo("""
                SELECT TOP (101) x.day AS c0, x.name AS c1, x.amount AS c2
                FROM t.thing x
                WHERE (x.live = 1)
                  AND x.day BETWEEN :p_from AND :p_to
                ORDER BY x.day""");
        assertThat(q.grouped()).isFalse();
        assertThat(q.headers()).extracting(AdHocQuery.Header::total).containsExactly(false, false, true);
        assertThat(q.totalsSql()).startsWith("SELECT NULL, NULL, SUM(x.amount)\nFROM t.thing x");
        assertThat(q.params()).containsEntry("p_from", FROM).containsEntry("p_to", TO);
    }

    @Test
    void summariesGroupByTheOtherColumnsWithDateBuckets() {
        var q = AdHocQuery.compile(DS, def(List.of(new Column("day", null, "month"), new Column("status", null, null),
                new Column("amount", "sum", null), new Column(null, "COUNT", null), new Column("amount", "AVG", null)),
                List.of(), List.of(new Sort(2, "desc"))), FROM, TO, 10);
        assertThat(q.sql()).contains("SELECT TOP (10) CONVERT(CHAR(7), x.day, 126) AS c0, x.status AS c1, SUM(x.amount) AS c2, COUNT(*) AS c3, AVG(x.amount) AS c4")
                .contains("GROUP BY CONVERT(CHAR(7), x.day, 126), x.status").endsWith("ORDER BY c2 DESC");
        assertThat(q.headers()).extracting(AdHocQuery.Header::label)
                .containsExactly("Day (month)", "Status", "Total amount", "Number of records", "Average amount");
        assertThat(q.headers()).extracting(AdHocQuery.Header::total).containsExactly(false, false, true, true, false);
        assertThat(q.totalsSql()).startsWith("SELECT NULL, NULL, SUM(x.amount), COUNT(*), NULL");
    }

    @Test
    void filterValuesAreBoundNeverWrittenIntoTheSql() {
        var evil = "x'; DROP TABLE t.thing; --";
        var q = AdHocQuery.compile(DS, def(List.of(new Column("name", null, null)), List.of(
                new Filter("name", "CONTAINS", List.of(evil)),
                new Filter("status", "IN", List.of("A", "B")),
                new Filter("amount", "BETWEEN", List.of("1,000", "2000.50")),
                new Filter("day", "ON_OR_AFTER", List.of("2026-03-01")),
                new Filter("name", "NOT_BLANK", List.of())), List.of()), FROM, TO, 10);
        assertThat(q.sql()).doesNotContain("DROP").contains("x.name LIKE :v2 ESCAPE '\\'").contains("x.status IN (:v3, :v4)")
                .contains("x.amount BETWEEN :v5 AND :v6").contains("x.day >= :v7").contains("(x.name IS NOT NULL AND x.name <> '')");
        assertThat(q.params()).containsEntry("v2", "%" + evil + "%").containsEntry("v3", "A").containsEntry("v5", new BigDecimal("1000"))
                .containsEntry("v6", new BigDecimal("2000.50")).containsEntry("v7", LocalDate.of(2026, 3, 1));
        assertThat(AdHocQuery.likeEscape("50%_off[1]")).isEqualTo("50\\%\\_off\\[1]");
    }

    @Test
    void onlyKnownFieldsOperatorsAndSummariesAreAccepted() {
        var cols = List.of(new Column("name", null, null));
        assertThatThrownBy(() -> AdHocQuery.compile(DS, def(List.of(new Column("x.name; DROP TABLE y", null, null)), List.of(), List.of()), FROM, TO, 10))
                .isInstanceOf(Errors.RuleViolation.class).hasMessageContaining("Unknown field");
        assertThatThrownBy(() -> AdHocQuery.compile(DS, def(cols, List.of(new Filter("amount", "CONTAINS", List.of("1"))), List.of()), FROM, TO, 10))
                .hasMessageContaining("cannot be filtered");
        assertThatThrownBy(() -> AdHocQuery.compile(DS, def(List.of(new Column("name", "SUM", null)), List.of(), List.of()), FROM, TO, 10))
                .hasMessageContaining("cannot be summarised");
        assertThatThrownBy(() -> AdHocQuery.compile(DS, def(List.of(new Column("name", null, "MONTH")), List.of(), List.of()), FROM, TO, 10))
                .hasMessageContaining("Only dates");
        assertThatThrownBy(() -> AdHocQuery.compile(DS, def(cols, List.of(), List.of(new Sort(3, "ASC"))), FROM, TO, 10))
                .hasMessageContaining("one of the report's columns");
        assertThatThrownBy(() -> AdHocQuery.compile(DS, def(cols, List.of(), List.of(new Sort(0, "ASC; DROP"))), FROM, TO, 10))
                .hasMessageContaining("ascending or descending");
        assertThatThrownBy(() -> AdHocQuery.compile(DS, def(cols, List.of(new Filter("day", "EQ", List.of("31/12/2026"))), List.of()), FROM, TO, 10))
                .hasMessageContaining("is not a date");
        assertThatThrownBy(() -> AdHocQuery.compile(DS, def(cols, List.of(new Filter("amount", "BETWEEN", List.of("1"))), List.of()), FROM, TO, 10))
                .hasMessageContaining("lower and an upper");
        assertThatThrownBy(() -> AdHocQuery.compile(DS, def(List.of(), List.of(), List.of()), FROM, TO, 10)).hasMessageContaining("Choose 1 to 40");
        assertThatThrownBy(() -> AdHocQuery.compile(DS, def(cols, List.of(), List.of()), TO, FROM, 10)).hasMessageContaining("from not after to");
        assertThatThrownBy(() -> AdHocQuery.compile(DS, def(cols, List.of(), List.of()), FROM, FROM.plusYears(6), 10)).hasMessageContaining("at most 5 years");
    }

    @Test
    void spreadsheetFormulasInTextAreDefused() {
        assertThat(AdHocReportService.cell("=HYPERLINK(\"x\")", true)).isEqualTo("\"'=HYPERLINK(\"\"x\"\")\"");
        assertThat(AdHocReportService.cell("-5", false)).isEqualTo("\"-5\"");
        assertThat(AdHocReportService.cell("Bond paper", true)).isEqualTo("\"Bond paper\"");
    }
}
