package ph.gov.pcso.fas.shared.integrity;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * A kind of record a module keeps (TOR 1.13; MP 19-06; RA 9470 and the NAP General Records Disposition Schedule), for
 * the records retention schedule: how many records each year holds, and record by record when the retention clock
 * started and whether the record is finally settled, so operations can copy it to the archive and, after the retention
 * period and with NAP's authority, mark it disposed. Each module answers from its own tables (see
 * {@link RetainedTable}); operations never reads them itself. Nothing is ever deleted: source-document tables refuse
 * deletes in the database.
 */
public interface RetainedRecords {

    record YearCount(int year, long records) {
    }

    /**
     * One record: its key, its number as printed, its business date, the date its retention clock starts (null while
     * it has not started, e.g. an asset still in use), its amount and party, and whether it is finally settled (no
     * further action can change it: paid, cancelled, liquidated, closed).
     */
    record Item(String ref, String number, LocalDate date, LocalDate clockDate, BigDecimal amount, String party, boolean settled) {
    }

    /** Which records to list: blank criteria are left out; {@code settledOnly} keeps finally settled records only. */
    record Query(LocalDate clockOnOrBefore, String number, LocalDate from, LocalDate to, String party, boolean settledOnly, int offset, int limit) {

        public static Query page(LocalDate clockOnOrBefore, boolean settledOnly, int offset, int limit) {
            return new Query(clockOnOrBefore, null, null, null, null, settledOnly, offset, limit);
        }
    }

    /** A stable code, e.g. {@code JOURNALS}; legal holds and the retention schedule name it. */
    String family();

    String name();

    /** Records per calendar year of their business date, oldest first. */
    List<YearCount> byYear();

    /** The module that keeps the records, e.g. "Accounts payable". */
    default String module() {
        return "";
    }

    /** The table holding the records (schema.table), for the database's no-delete guard; blank when not one table. */
    default String table() {
        return "";
    }

    /** When the retention clock starts, in words, e.g. "the voucher date". */
    default String clockRule() {
        return "the record's date";
    }

    /** When a record counts as finally settled, in words, e.g. "paid or cancelled". */
    default String settledRule() {
        return "always";
    }

    /** Whether the records can be listed one by one (archive and disposal need it). */
    default boolean itemised() {
        return false;
    }

    /** The records matching the query, ordered by the start of their retention clock. */
    default List<Item> items(Query query) {
        return List.of();
    }

    default Optional<Item> item(String ref) {
        return Optional.empty();
    }

    /** The whole record with its lines as JSON, for the archive copy and its checksum. */
    default Optional<String> content(String ref) {
        return Optional.empty();
    }
}
