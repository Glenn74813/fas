package ph.gov.pcso.fas.shared.time;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.springframework.stereotype.Component;

/**
 * Single source of "now". Timestamps are stored in UTC; business dates (document, posting, effective dates)
 * are taken in the PCSO business time zone (D §1). Tests substitute a fixed {@link Clock}.
 */
@Component
public class BusinessClock {

    public static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Manila");

    private final Clock clock;

    public BusinessClock(Clock clock) {
        this.clock = clock;
    }

    public Instant now() {
        return clock.instant();
    }

    public LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), BUSINESS_ZONE);
    }
}
