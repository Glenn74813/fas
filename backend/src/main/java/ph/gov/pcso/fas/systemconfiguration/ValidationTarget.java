package ph.gov.pcso.fas.systemconfiguration;

import java.util.List;

/**
 * A kind of record that users may give their own validation rules (TOR 1.12): manual journals, disbursement vouchers,
 * suppliers … The owning module describes the fields a rule may test and calls {@link DataValidation} where the record
 * is saved or submitted. Rules themselves are configuration: proposed, approved and effective-dated (G §7).
 */
public interface ValidationTarget {

    enum Kind { TEXT, AMOUNT, DATE }

    /** A field a rule may test; {@code line} fields belong to each line of the record (e.g. a journal line's account). */
    record Field(String key, String label, Kind kind, boolean line) {
        public static Field text(String key, String label) {
            return new Field(key, label, Kind.TEXT, false);
        }

        public static Field amount(String key, String label) {
            return new Field(key, label, Kind.AMOUNT, false);
        }

        public static Field date(String key, String label) {
            return new Field(key, label, Kind.DATE, false);
        }

        public Field onLines() {
            return new Field(key, label, kind, true);
        }
    }

    /** A stable code, e.g. {@code JOURNAL}; the rules are kept under the setting {@code validation.<code>}. */
    String code();

    /** The name shown to users, e.g. "Manual journal entries". */
    String name();

    /** When the rules are applied, e.g. "when the journal is submitted". */
    String appliedWhen();

    List<Field> fields();

    /**
     * A target described by data, for a module that registers several targets as {@code @Bean}s (each module keeps its
     * targets with the documents they describe).
     */
    static ValidationTarget of(String code, String name, String appliedWhen, Field... fields) {
        return new Described(code, name, appliedWhen, List.of(fields));
    }

    record Described(String code, String name, String appliedWhen, List<Field> fields) implements ValidationTarget {
    }
}
