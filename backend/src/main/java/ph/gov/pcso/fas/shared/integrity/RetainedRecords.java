package ph.gov.pcso.fas.shared.integrity;

import java.util.List;

/**
 * A kind of record a module keeps (MP 19-06), counted by year for the retention schedule: how many records each year
 * holds and when, under the approved retention period, they may be offloaded to archive storage. Nothing is deleted.
 */
public interface RetainedRecords {

    record YearCount(int year, long records) {
    }

    /** A stable code, e.g. {@code JOURNALS}; legal holds name it. */
    String family();

    String name();

    /** Records per calendar year of their business date, oldest first. */
    List<YearCount> byYear();
}
