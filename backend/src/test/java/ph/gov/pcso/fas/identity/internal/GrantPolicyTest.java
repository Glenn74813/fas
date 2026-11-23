package ph.gov.pcso.fas.identity.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.shared.time.EffectivePeriod;

/** Separation of duties on role grants (F §4: SOD-01, SOD-08, SOD-10). */
@Tag("MP-15-04")
@Tag("MP-16.1-01")
class GrantPolicyTest {

    private static final long REQUESTER = 1, APPROVER = 2, GRANTEE = 3;
    private static final long MAKER = 10, APPROVER_ROLE = 11, AUDITOR = 12;
    private static final EffectivePeriod FROM_2027 = EffectivePeriod.openFrom(LocalDate.of(2027, 1, 1));
    private static final List<GrantPolicy.Conflict> CONFLICTS =
            List.of(new GrantPolicy.Conflict("SOD-06", MAKER, APPROVER_ROLE, "maker vs approver"));

    @Test
    void independentApproverWithNoConflictsPasses() {
        assertThat(GrantPolicy.checkApproval(APPROVER, REQUESTER, GRANTEE, MAKER, FROM_2027, List.of(), CONFLICTS)).isEmpty();
    }

    @Test
    void requesterCannotApprove() {
        assertThat(GrantPolicy.checkApproval(REQUESTER, REQUESTER, GRANTEE, MAKER, FROM_2027, List.of(), CONFLICTS))
                .extracting(GrantPolicy.Breach::rule).containsExactly("SOD-01");
    }

    @Test
    void nobodyApprovesTheirOwnAccess() {
        assertThat(GrantPolicy.checkApproval(GRANTEE, REQUESTER, GRANTEE, MAKER, FROM_2027, List.of(), CONFLICTS))
                .extracting(GrantPolicy.Breach::rule).containsExactly("SOD-08");
    }

    @Test
    void selfRequestedSelfApprovedBreaksBothRules() {
        assertThat(GrantPolicy.checkApproval(GRANTEE, GRANTEE, GRANTEE, MAKER, FROM_2027, List.of(), CONFLICTS))
                .extracting(GrantPolicy.Breach::rule).containsExactlyInAnyOrder("SOD-01", "SOD-08");
    }

    @Test
    void toxicCombinationOverlappingInTimeIsBlockedInEitherDirection() {
        var heldApprover = List.of(new GrantPolicy.HeldGrant(APPROVER_ROLE, "CONFIG_APPROVER", FROM_2027));
        assertThat(GrantPolicy.checkApproval(APPROVER, REQUESTER, GRANTEE, MAKER, FROM_2027, heldApprover, CONFLICTS))
                .extracting(GrantPolicy.Breach::rule).containsExactly("SOD-06");
        var heldMaker = List.of(new GrantPolicy.HeldGrant(MAKER, "CONFIG_MAKER", FROM_2027));
        assertThat(GrantPolicy.checkApproval(APPROVER, REQUESTER, GRANTEE, APPROVER_ROLE, FROM_2027, heldMaker, CONFLICTS))
                .extracting(GrantPolicy.Breach::rule).containsExactly("SOD-06");
    }

    @Test
    void toxicRolesInSeparatePeriodsAreAllowed() {
        var expired = List.of(new GrantPolicy.HeldGrant(APPROVER_ROLE, "CONFIG_APPROVER",
                new EffectivePeriod(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31))));
        assertThat(GrantPolicy.checkApproval(APPROVER, REQUESTER, GRANTEE, MAKER, FROM_2027, expired, CONFLICTS)).isEmpty();
    }

    @Test
    void unrelatedRolesDoNotConflict() {
        var held = List.of(new GrantPolicy.HeldGrant(AUDITOR, "AUDITOR", FROM_2027));
        assertThat(GrantPolicy.checkApproval(APPROVER, REQUESTER, GRANTEE, MAKER, FROM_2027, held, CONFLICTS)).isEmpty();
    }
}
