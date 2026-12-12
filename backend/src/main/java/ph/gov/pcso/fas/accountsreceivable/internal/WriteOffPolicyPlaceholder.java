package ph.gov.pcso.fas.accountsreceivable.internal;

import java.util.Map;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigPlaceholders;

/**
 * The placeholder write-off policy (Increment 160), offered on Settings and on the AR page's policy form as the starting
 * point. Not in force by itself: write-offs of dormant receivables need an approved policy, since each one is decided
 * under it.
 */
@Component
class WriteOffPolicyPlaceholder implements ConfigPlaceholders {

    static final String NOTE = "PLACEHOLDER — demo values for PCSO to confirm: COA Circular No. 2016-005 (dormant receivables: no movement for 10 years "
            + "or more and collection no longer expected), as amended by COA Circular No. 2023-008; recovery per COA Circular No. 2022-001; COA approving "
            + "authorities up to P100,000, up to P1,000,000 and above, per the COA Citizen's Charter 2024.";

    @Override
    public Map<String, Placeholder> placeholders() {
        return Map.of(ArSettings.WRITE_OFF_POLICY, new Placeholder(WriteOffPolicy.PLACEHOLDER, NOTE));
    }
}
