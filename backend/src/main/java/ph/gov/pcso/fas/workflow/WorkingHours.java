package ph.gov.pcso.fas.workflow;

import java.time.Instant;
import java.util.function.ToLongBiFunction;

/**
 * Office hours on working days, from the approved workflow calendar (office hours and holidays, TOR 1.17), for modules
 * that measure a target time in working hours (e.g. the time to prepare and release a check, TOR 10.1.14(10)).
 */
public interface WorkingHours {

    /** Counts the working minutes between two instants with the calendar in force now (read once, reuse for many pairs). */
    ToLongBiFunction<Instant, Instant> workingMinutes();
}
