package ph.gov.pcso.fas.workflow.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Amount/fund routing and who may act (MP §15, F §4-§5). Thresholds here are synthetic, not PCSO policy. */
@Tag("MP-15-01")
@Tag("MP-15-02")
@Tag("MP-15-03")
@Tag("MP-15-04")
class WorkflowRulesTest {

    @Nested
    class Routing {
        // Step 1 always; step 2 from 100,000; step 3 from 1,000,000; step 4 only for the Charity Fund.
        final List<RoutePlanner.StepRule> steps = List.of(
                new RoutePlanner.StepRule(1, null, null),
                new RoutePlanner.StepRule(2, new BigDecimal("100000.00"), null),
                new RoutePlanner.StepRule(3, new BigDecimal("1000000.00"), null),
                new RoutePlanner.StepRule(4, null, "CHARITY"));

        @Test
        void smallAmountsNeedOnlyTheBaseStep() {
            assertThat(RoutePlanner.plan(steps, new BigDecimal("99999.99"), "OPERATING")).containsExactly(1);
        }

        @Test
        void thresholdsAreInclusive() {
            assertThat(RoutePlanner.plan(steps, new BigDecimal("100000.0000"), "OPERATING")).containsExactly(1, 2);
            assertThat(RoutePlanner.plan(steps, new BigDecimal("1000000"), "OPERATING")).containsExactly(1, 2, 3);
        }

        @Test
        void fundFilteredStepsApplyOnlyToThatFund() {
            assertThat(RoutePlanner.plan(steps, BigDecimal.ONE, "CHARITY")).containsExactly(1, 4);
        }

        @Test
        void unknownAmountNeverSatisfiesAThreshold() {
            assertThat(RoutePlanner.plan(steps, null, null)).containsExactly(1);
        }
    }

    @Nested
    class Acting {
        static final long INITIATOR = 1, APPROVER = 2, DELEGATOR = 3, EARLIER = 4, GRANTEE = 5;

        ActionPolicy.Facts facts(long actor) {
            return new ActionPolicy.Facts(actor, INITIATOR, Set.of(GRANTEE), Set.of(EARLIER), null);
        }

        ActionPolicy.Authority holders(Long... ids) {
            var set = Set.of(ids);
            return set::contains;
        }

        @Test
        void holderOfTheAuthorityMayAct() {
            assertThat(ActionPolicy.decide(facts(APPROVER), holders(APPROVER), List.of()))
                    .isEqualTo(new ActionPolicy.Allowed(null));
        }

        @Test
        void initiatorNeverApprovesEvenWithAuthority_SOD01() {
            assertThat(ActionPolicy.decide(facts(INITIATOR), holders(INITIATOR), List.of()))
                    .extracting(d -> ((ActionPolicy.Refused) d).rule()).isEqualTo("SOD-01");
        }

        @Test
        void excludedPeopleCannotAct_SOD08() {
            assertThat(ActionPolicy.decide(facts(GRANTEE), holders(GRANTEE), List.of()))
                    .extracting(d -> ((ActionPolicy.Refused) d).rule()).isEqualTo("SOD-08");
        }

        @Test
        void oneLevelPerPersonPerDocument_SOD02() {
            assertThat(ActionPolicy.decide(facts(EARLIER), holders(EARLIER), List.of()))
                    .extracting(d -> ((ActionPolicy.Refused) d).rule()).isEqualTo("SOD-02");
        }

        @Test
        void delegateActsOnTheDelegatorsAuthority() {
            assertThat(ActionPolicy.decide(facts(APPROVER), holders(DELEGATOR), List.of(DELEGATOR)))
                    .isEqualTo(new ActionPolicy.Allowed(DELEGATOR));
        }

        @Test
        void delegationCannotLaunderAnIneligibleDelegator() {
            // The initiator delegated to someone: the delegate still may not approve the initiator's own document.
            assertThat(ActionPolicy.decide(facts(APPROVER), holders(INITIATOR), List.of(INITIATOR)))
                    .isInstanceOf(ActionPolicy.Refused.class);
            // An earlier approver's delegate cannot add a second level for them.
            assertThat(ActionPolicy.decide(facts(APPROVER), holders(EARLIER), List.of(EARLIER)))
                    .isInstanceOf(ActionPolicy.Refused.class);
        }

        @Test
        void withoutAuthorityTheActorIsRefused() {
            assertThat(ActionPolicy.decide(facts(APPROVER), holders(), List.of()))
                    .extracting(d -> ((ActionPolicy.Refused) d).rule()).isEqualTo("NO_AUTHORITY");
        }

        @Test
        void taskAssignedToSomeoneElseCannotBeTaken() {
            var assigned = new ActionPolicy.Facts(APPROVER, INITIATOR, Set.of(), Set.of(), 99L);
            assertThat(ActionPolicy.decide(assigned, holders(APPROVER), List.of()))
                    .extracting(d -> ((ActionPolicy.Refused) d).rule()).isEqualTo("ASSIGNED_ELSEWHERE");
        }
    }
}
