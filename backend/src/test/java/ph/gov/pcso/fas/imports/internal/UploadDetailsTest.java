package ph.gov.pcso.fas.imports.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.imports.ImportType;
import ph.gov.pcso.fas.shared.error.Errors;

/**
 * The details stated with an upload (TOR 9.3): the fund and office fill blank cells and must agree with the others,
 * every row falls in the stated period, and the details' own form is checked. Synthetic data.
 */
@Tag("TOR-9.3")
@Tag("MP-18-02")
class UploadDetailsTest {

    /** A journal-like type with a fund, an office and a posting date. */
    static final ImportType TYPE = new ImportType() {
        public String code() { return "DETAILS_TEST"; }
        public String name() { return "Details test"; }
        public String requiredPermission() { return "x"; }
        public List<Column> columns() {
            return List.of(new Column("ref", true, ColumnType.CODE, 10, ""),
                    new Column("posting_date", true, ColumnType.DATE, 10, ""),
                    new Column("fund_code", true, ColumnType.CODE, 30, ""),
                    new Column("org_unit_code", true, ColumnType.CODE, 30, ""),
                    new Column("effective_from", false, ColumnType.DATE, 10, ""),
                    new Column("amount", true, ColumnType.DECIMAL, 20, ""));
        }
        public List<String> validate(Map<String, String> row, ValidationContext ctx) { return List.of(); }
        public String duplicateKey(Map<String, String> row) { return row.get("ref"); }
        public boolean alreadyCommitted(String key) { return false; }
        public Optional<String> controlTotalColumn() { return Optional.of("amount"); }
        public void commit(List<Map<String, String>> rows, CommitContext ctx) { }
    };

    static final List<String> HEADER = List.of("ref", "posting_date", "fund_code", "org_unit_code", "amount");

    static ImportValidator.Result run(List<String> header, List<List<String>> rows, UploadDetails details) {
        return ImportValidator.validate(TYPE, header, rows, rows.size(), null, null, LocalDate.of(2027, 1, 31), 1000, details);
    }

    @Test
    void theStatedFundAndOfficeFillBlankCells() {
        var d = UploadDetails.of(" ref-1 ", "2027-01", "operating", "ho", "Monthly upload (test)");
        var r = run(HEADER, List.of(List.of("A1", "2027-01-05", "", "", "10.00"), List.of("A2", "2027-01-06", "OPERATING", "HO", "5.00")), d);
        assertThat(r.submittable()).isTrue();
        assertThat(r.rows()).allSatisfy(row -> assertThat(row.values()).containsEntry("fund_code", "OPERATING").containsEntry("org_unit_code", "HO"));
        assertThat(r.controlTotal()).isEqualByComparingTo(new BigDecimal("15.00"));
        assertThat(d.reference()).isEqualTo("ref-1");
        assertThat(d.period()).isEqualTo(YearMonth.of(2027, 1));
    }

    @Test
    void aFundOrOfficeColumnMayBeLeftOutWhenTheUploadStatesIt() {
        var d = UploadDetails.of(null, null, "CHARITY", "BR1", null);
        var r = run(List.of("ref", "posting_date", "amount"), List.of(List.of("A1", "2027-01-05", "10.00")), d);
        assertThat(r.fileErrors()).isEmpty();
        assertThat(r.rows().get(0).values()).containsEntry("fund_code", "CHARITY").containsEntry("org_unit_code", "BR1");
        // without the details the columns are required
        var none = run(List.of("ref", "posting_date", "amount"), List.of(List.of("A1", "2027-01-05", "10.00")), UploadDetails.NONE);
        assertThat(none.fileErrors()).anyMatch(e -> e.contains("\"fund_code\" is missing")).anyMatch(e -> e.contains("\"org_unit_code\" is missing"));
    }

    @Test
    void rowsThatDisagreeWithTheDetailsAreErrorsNamingTheColumn() {
        var d = UploadDetails.of(null, "2027-01", "OPERATING", "HO", null);
        var r = run(HEADER, List.of(List.of("A1", "2027-02-01", "PRIZE", "BR9", "10.00")), d);
        assertThat(r.submittable()).isFalse();
        assertThat(r.rows().get(0).status()).isEqualTo(ImportValidator.RowStatus.INVALID);
        assertThat(r.rows().get(0).errors())
                .anyMatch(e -> e.startsWith("fund_code PRIZE") && e.contains("(OPERATING)"))
                .anyMatch(e -> e.startsWith("org_unit_code BR9") && e.contains("(HO)"))
                .anyMatch(e -> e.startsWith("posting_date 2027-02-01") && e.contains("(2027-01)"));
    }

    @Test
    void thePeriodIsCheckedOnTheFirstRequiredDateThatIsNotAnEffectivityDate() {
        assertThat(TYPE.periodColumn()).contains("posting_date");
        var d = UploadDetails.of(null, "2027-01", null, null, null);
        assertThat(d.check(TYPE, Map.of("posting_date", "2027-01-31", "effective_from", "2030-01-01"))).isEmpty();
    }

    @Test
    void theDetailsThemselvesAreChecked() {
        assertThatThrownBy(() -> UploadDetails.of(null, "January 2027", null, null, null)).isInstanceOf(Errors.RuleViolation.class)
                .hasMessageContaining("yyyy-mm");
        assertThatThrownBy(() -> UploadDetails.of("x".repeat(61), null, null, null, null)).isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> UploadDetails.of(null, null, "OPER ATING", null, null)).isInstanceOf(Errors.RuleViolation.class);
        assertThat(UploadDetails.of(" ", "", null, "  ", null).stated()).isFalse();
    }

    @Test
    void withoutDetailsNothingChanges() {
        var r = run(HEADER, List.of(List.of("A1", "2030-05-05", "PRIZE", "BR9", "10.00")), UploadDetails.NONE);
        assertThat(r.submittable()).isTrue();
    }
}
