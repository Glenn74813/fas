package ph.gov.pcso.fas.shared.error;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** Refusals read in words, never codes (the screens show the message as it is). */
@Tag("MP-21-05")
@Tag("MP-17-02")
class MessageWordingTest {

    @Test
    void aMissingPermissionIsNamedByWhatItAllows() {
        assertThat(Errors.Forbidden.message("acct:journal:approve", "Approve journal entries"))
                .isEqualTo("Your roles do not allow this: approve journal entries.");
        assertThat(Errors.Forbidden.message("acct:journal:approve", null)).isEqualTo("Your roles do not allow this action.");
        assertThat(Errors.Forbidden.message("preparer of this budget proposal", null)).isEqualTo("Only the preparer of this budget proposal may do this.");
        assertThat(Errors.Forbidden.message("authenticated FAS user", null)).isEqualTo("Sign in with an active FAS account to do this.");
    }

    @Test
    void statusCodesBecomeWordsAndClarificationNumbersAreDropped() {
        var advice = new ProblemDetailsAdvice(new StaticListableBeanFactory().getBeanProvider(ErrorRecorder.class),
                new StaticListableBeanFactory().getBeanProvider(MessageWording.class));
        assertThat(advice.reword("Period 2026-10 is HARD_CLOSED (CL-013)")).isEqualTo("Period 2026-10 is hard closed");
        assertThat(advice.reword("No approved posting rule for the event “AP_VOUCHER” and role “WITHHOLDING”"))
                .isEqualTo("No approved posting rule for the event “AP_VOUCHER” and role “WITHHOLDING”");
        assertThat(advice.reword("Voucher DV-OPERATING-2026-00001 is approved")).isEqualTo("Voucher DV-OPERATING-2026-00001 is approved");
    }

    @Test
    void eachModulesWordingIsApplied() {
        var beans = new StaticListableBeanFactory();
        beans.addBean("w", (MessageWording) m -> m.replace("ap.late-delivery-penalty", "the setting “Late-delivery penalty”"));
        var advice = new ProblemDetailsAdvice(beans.getBeanProvider(ErrorRecorder.class), beans.getBeanProvider(MessageWording.class));
        assertThat(advice.reword("Approve ap.late-delivery-penalty first")).isEqualTo("Approve the setting “Late-delivery penalty” first");
    }
}
