package ph.gov.pcso.fas.shared.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.shared.security.DataScope.Reach;

/** Branch-scoped access (Inc 162): what a scope lets through, and the SQL condition it becomes. */
@Tag("TOR-27.2.10")
class DataScopeTest {

    static final long CEBU = 10, CEBU_SATELLITE = 11, DAVAO = 20;

    @Test
    void anUnlimitedGrantIsEverything() {
        var s = DataScope.of(List.of(new Reach(Set.of(CEBU), null), new Reach(null, null)));
        assertThat(s.everything()).isTrue();
        assertThat(s.allows(DAVAO, "PRIZE")).isTrue();
        assertThat(s.allows(null, null)).isTrue();
        assertThat(s.orgUnitIds()).isNull();
    }

    @Test
    void aBranchGrantReachesOnlyItsOffices() {
        var s = DataScope.of(List.of(new Reach(Set.of(CEBU, CEBU_SATELLITE), null)));
        assertThat(s.allows(CEBU, "OPERATING")).isTrue();
        assertThat(s.allows(CEBU_SATELLITE, "PRIZE")).isTrue();
        assertThat(s.allows(DAVAO, "OPERATING")).isFalse();
        assertThat(s.allows(null, "OPERATING")).as("a record without an office").isFalse();
        assertThat(s.allowsUnit(CEBU)).isTrue();
        assertThat(s.orgUnitIds()).containsExactlyInAnyOrder(CEBU, CEBU_SATELLITE);
    }

    @Test
    void grantsAreNotMixed() {
        // Cebu in the Prize Fund and Davao in the Charity Fund never give Cebu's Charity Fund.
        var s = DataScope.of(List.of(new Reach(Set.of(CEBU), "PRIZE"), new Reach(Set.of(DAVAO), "CHARITY")));
        assertThat(s.allows(CEBU, "PRIZE")).isTrue();
        assertThat(s.allows(DAVAO, "CHARITY")).isTrue();
        assertThat(s.allows(CEBU, "CHARITY")).isFalse();
        assertThat(s.allowsUnit(CEBU)).isTrue();
    }

    @Test
    void aFundOnlyGrantReachesEveryOfficeInThatFund() {
        var s = DataScope.of(List.of(new Reach(null, "PRIZE")));
        assertThat(s.everything()).isFalse();
        assertThat(s.allows(DAVAO, "PRIZE")).isTrue();
        assertThat(s.allows(DAVAO, "CHARITY")).isFalse();
        assertThat(s.orgUnitIds()).isNull();
    }

    @Test
    void noGrantIsNothing() {
        assertThat(DataScope.of(List.of()).isEmpty()).isTrue();
        assertThat(DataScope.none().allows(CEBU, null)).isFalse();
    }

    @Test
    void reportsAreNarrowedToTheUsersOffices() {
        var branch = DataScope.of(List.of(new Reach(Set.of(CEBU, CEBU_SATELLITE), null)));
        assertThat(branch.narrow(null, null)).isEqualTo(new DataScope.Narrowed(Set.of(CEBU, CEBU_SATELLITE), null));
        assertThat(branch.narrow(Set.of(CEBU, DAVAO), "PRIZE")).isEqualTo(new DataScope.Narrowed(Set.of(CEBU), "PRIZE"));
        assertThat(branch.narrow(Set.of(DAVAO), null).orgUnitIds()).as("another branch only: nothing").isEmpty();
        assertThat(DataScope.all().narrow(null, null)).isEqualTo(new DataScope.Narrowed(null, null));
    }

    @Test
    void fundLimitedGrantsNarrowTheFundToo() {
        var prize = DataScope.of(List.of(new Reach(Set.of(CEBU), "PRIZE")));
        assertThat(prize.narrow(null, null)).isEqualTo(new DataScope.Narrowed(Set.of(CEBU), "PRIZE"));
        assertThat(prize.narrow(null, "CHARITY").orgUnitIds()).isEmpty();
        var mixed = DataScope.of(List.of(new Reach(Set.of(CEBU), "PRIZE"), new Reach(Set.of(DAVAO), "CHARITY")));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> mixed.narrow(null, null))
                .isInstanceOf(ph.gov.pcso.fas.shared.error.Errors.RuleViolation.class);
        assertThat(mixed.narrow(null, "CHARITY")).isEqualTo(new DataScope.Narrowed(Set.of(DAVAO), "CHARITY"));
    }

    @Test
    void filterForEverythingAndNothing() {
        assertThat(OfficeFilter.of(DataScope.all(), "r.org_unit_id", "r.fund_code", "sc").sql()).isEqualTo("1 = 1");
        assertThat(OfficeFilter.of(DataScope.none(), "r.org_unit_id", "r.fund_code", "sc").sql()).isEqualTo("1 = 0");
    }

    @Test
    void filterForOneBranchUsesOneParameter() {
        var f = OfficeFilter.of(DataScope.of(List.of(new Reach(Set.of(CEBU_SATELLITE, CEBU), null))), "r.org_unit_id", "r.fund_code", "sc");
        assertThat(f.sql()).isEqualTo("(r.org_unit_id IN (SELECT CAST(value AS BIGINT) FROM STRING_SPLIT(:sc_u0, ',')))");
        assertThat(f.params()).containsExactlyEntriesOf(java.util.Map.of("sc_u0", "10,11"));
    }

    @Test
    void filterKeepsGrantsApart() {
        var f = OfficeFilter.of(DataScope.of(List.of(new Reach(Set.of(CEBU), "PRIZE"), new Reach(null, "CHARITY"))),
                "r.org_unit_id", "r.fund_code", "sc");
        assertThat(f.sql()).isEqualTo("((r.org_unit_id IN (SELECT CAST(value AS BIGINT) FROM STRING_SPLIT(:sc_u0, ',')) "
                + "AND r.fund_code = :sc_f0) OR (r.fund_code = :sc_f1))");
        assertThat(f.params()).containsOnlyKeys("sc_u0", "sc_f0", "sc_f1").containsEntry("sc_f1", "CHARITY");
    }

    @Test
    void aFundLimitOnRecordsWithoutFundsReachesNothing() {
        var f = OfficeFilter.of(DataScope.of(List.of(new Reach(null, "PRIZE"))), "w.org_unit_id", "sc");
        assertThat(f.sql()).isEqualTo("1 = 0");
    }
}
