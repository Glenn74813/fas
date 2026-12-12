package ph.gov.pcso.fas.suppliers.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Account-group rules, the field-level change log and name matching (TOR 12.2-12.4, 12.7). Pure. */
class SupplierMasterRulesTest {

    @Test
    void builtInGroupsAreValidAndCoverSuppliersAndClaimants() {
        assertThat(SupplierAccountGroups.problems(SupplierAccountGroups.DEFAULTS)).isEmpty();
        assertThat(SupplierAccountGroups.DEFAULTS).anySatisfy(g -> assertThat(g.claimant() && g.confidential()).isTrue());
        assertThat(SupplierAccountGroups.DEFAULTS).filteredOn(SupplierAccountGroups.Group::oneTime).singleElement()
                .satisfies(g -> assertThat(g.maxVouchers()).isEqualTo(1));
    }

    @Test
    void badGroupsAreExplained() {
        var bad = new SupplierAccountGroups.Group("x", "", "VENDOR", false, null, null, List.of("shoeSize"), 0, false, false, true);
        assertThat(SupplierAccountGroups.problems(List.of(bad))).hasSize(6);
        assertThat(SupplierAccountGroups.problems(List.of())).containsExactly("List at least one account group");
    }

    @Test
    void fieldChangesListOnlyWhatDiffers() {
        var a = new SupplierService.Details("A Co", null, "CORPORATION", "123456789000", "VAT", "Manila", "a@x.example", "1", null, "Ann", null,
                30, "REGULAR", null, null);
        var b = new SupplierService.Details("A Co", null, "CORPORATION", "123456789000", "VAT", "Pasig", "a@x.example", "1", null, "Ann", null,
                45, "REGULAR", null, null);
        assertThat(SupplierService.fieldChanges(a, b)).extracting(SupplierService.FieldChange::field).containsExactly("address", "paymentTermsDays");
        assertThat(SupplierService.fieldChanges(null, a)).extracting(SupplierService.FieldChange::field).contains("name", "tin").doesNotContain("fax");
    }

    @Test
    void namesMatchWithoutPunctuationOrCompanySuffixes() {
        assertThat(SupplierService.nameKey("The Bright Spark Co., Inc.")).isEqualTo("bright spark");
        assertThat(SupplierService.nameKey(" ")).isNull();
    }
}
