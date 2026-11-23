package ph.gov.pcso.fas.shared.error;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/** The settings and permission catalogues word the refusals: no setting key or permission code reaches the screen. */
@Tag("MP-21-05")
@Tag("MP-17-02")
class MessageWordingIT extends SqlServerIntegrationTest {

    @Autowired
    ProblemDetailsAdvice advice;

    @Test
    void settingKeysAndPermissionCodesAreNamed() {
        var out = advice.reword("Approve ap.late-delivery-penalty (rate per day, grace days and cap) first; "
                + "it must be approved by someone holding acct:period:post_soft_closed");
        assertThat(out).doesNotContain("ap.late-delivery-penalty").doesNotContain("acct:period:post_soft_closed")
                .contains("the setting “").contains("(Administration › Configuration)").contains("the permission “");
        // dotted words that are not settings stay as they are
        assertThat(advice.reword("Upload statement.csv again, e.g. after fixing row 3")).isEqualTo("Upload statement.csv again, e.g. after fixing row 3");
    }
}
