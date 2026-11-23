package ph.gov.pcso.fas.shared.reporting;

import java.time.LocalDate;
import java.util.List;

/**
 * A schedule a module adds to the notes to the financial statements (PPSAS 1; GAM Vol. I ch. 19), e.g. the property,
 * plant and equipment rolled forward from the start of the year: a table the accountant attaches to a note by its code.
 */
public interface NoteSchedule {

    /** A stable code, e.g. {@code PPE_ROLL_FORWARD}. */
    String code();

    /** What the schedule shows, e.g. "Property, plant and equipment: movements for the year". */
    String title();

    /** The permission to see it. */
    String permission();

    /** The column headings. */
    List<String> columns();

    /** The rows up to a date (from the start of its fiscal year), each with one text per column; amounts as printed. */
    List<List<String>> rows(LocalDate asOf);
}
