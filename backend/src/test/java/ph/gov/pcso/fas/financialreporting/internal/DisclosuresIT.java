package ph.gov.pcso.fas.financialreporting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.financialreporting.internal.Disclosures.DisclosureInput;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/** Provisions, contingencies, related parties and events after the reporting period (PAS 37, 24, 10; TOR 1.1). */
class DisclosuresIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    Disclosures disclosures;
    @Autowired
    ProvisionsSchedule provisions;
    @Autowired
    RelatedPartiesSchedule related;
    @Autowired
    SubsequentEventsSchedule events;
    @Autowired
    ContingenciesSchedule contingencies;

    @Test
    void disclosuresAreCheckedApprovedByAnotherAndPrintInTheNotes() {
        var fx = new IdentityFixtures(ctx);
        var chief = fx.user("Chief Accountant");
        var controller = fx.user("Controller");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        fx.activeGrant(controller, "CONTROLLER");
        int year = 2193;
        var end = LocalDate.of(year, 12, 31);

        // each kind's own rules
        assertThatThrownBy(() -> Actors.as(chief, () -> disclosures.create(input(year, "PROVISION", null, null, null, null, null))))
                .isInstanceOf(Errors.RuleViolation.class).hasMessageContaining("best estimate");
        assertThatThrownBy(() -> Actors.as(chief, () -> disclosures.create(input(year, "RELATED_PARTY", null, null, "100.00", null, null))))
                .isInstanceOf(Errors.RuleViolation.class).hasMessageContaining("related party");
        assertThatThrownBy(() -> Actors.as(chief, () -> disclosures.create(input(year, "SUBSEQUENT_EVENT", null, null, null, end, true))))
                .isInstanceOf(Errors.RuleViolation.class).hasMessageContaining("after December 31");
        assertThatThrownBy(() -> Actors.as(chief, () -> disclosures.create(input(year, "SUBSEQUENT_EVENT", null, null, null, end.plusDays(20), null))))
                .isInstanceOf(Errors.RuleViolation.class).hasMessageContaining("adjusting");

        var provision = Actors.as(chief, () -> disclosures.create(input(year, "PROVISION", null, null, "250000.00", null, null)));
        var party = Actors.as(chief, () -> disclosures.create(input(year, "RELATED_PARTY", "Key management personnel", "Directors and officers", "1200000.00", null, null)));
        var event = Actors.as(chief, () -> disclosures.create(input(year, "SUBSEQUENT_EVENT", null, null, null, end.plusDays(20), false)));
        var contingent = Actors.as(chief, () -> disclosures.create(input(year, "CONTINGENT_LIABILITY", null, null, null, null, null)));
        assertThat(party.party()).isEqualTo("Key management personnel");
        assertThat(provision.eventDate()).as("fields of other kinds are not kept").isNull();

        // drafts do not print; the writer cannot approve
        assertThat(Actors.as(chief, () -> provisions.rows(end))).isEmpty();
        assertThatThrownBy(() -> Actors.as(chief, () -> disclosures.approve(provision.id()))).isInstanceOfAny(Errors.SodViolation.class, Errors.Forbidden.class);
        for (var d : new Disclosures.DisclosureView[] {provision, party, event, contingent}) {
            Actors.as(controller, () -> disclosures.approve(d.id()));
        }
        assertThat(Actors.as(chief, () -> provisions.rows(end))).extracting(r -> r.get(2)).containsExactly("250,000.00", "250,000.00");
        assertThat(Actors.as(chief, () -> related.rows(end))).singleElement().satisfies(r -> assertThat(r.get(1)).isEqualTo("Directors and officers"));
        assertThat(Actors.as(chief, () -> events.rows(end))).singleElement().satisfies(r -> assertThat(r.get(2)).startsWith("Non-adjusting"));
        assertThat(Actors.as(chief, () -> contingencies.rows(end))).singleElement().satisfies(r -> assertThat(r.get(3)).isEqualTo("Cannot be estimated"));
        assertThat(Actors.as(chief, () -> provisions.rows(end.minusYears(1)))).as("another year's").isEmpty();

        // an approved disclosure is kept; changing it makes it a draft again
        assertThatThrownBy(() -> Actors.as(chief, () -> { disclosures.delete(provision.id()); return null; })).isInstanceOf(Errors.RuleViolation.class);
        var changed = Actors.as(chief, () -> disclosures.update(provision.id(), input(year, "PROVISION", null, null, "300000.00", null, null)));
        assertThat(changed.status()).isEqualTo("DRAFT");
        assertThat(Actors.as(chief, () -> provisions.rows(end))).isEmpty();
        assertThat(Actors.as(chief, () -> disclosures.list(year))).hasSize(4);
    }

    private static DisclosureInput input(int year, String kind, String party, String relationship, String amount, LocalDate date, Boolean adjusting) {
        return new DisclosureInput(year, kind, "Item " + kind, "Details of " + kind, party, relationship, amount == null ? null : new BigDecimal(amount),
                null, date, adjusting, null);
    }
}
