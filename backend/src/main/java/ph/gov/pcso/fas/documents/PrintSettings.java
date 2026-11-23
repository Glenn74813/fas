package ph.gov.pcso.fas.documents;

import java.time.LocalDate;
import java.util.Optional;

/**
 * The approved settings printed on documents (the BIR header: taxpayer name, address, TIN, Acknowledgment Certificate),
 * supplied by the configuration module so that printing does not depend on it.
 */
public interface PrintSettings {

    /** The value of an approved setting in force on {@code on}, if there is one. */
    Optional<String> value(String key, LocalDate on);
}
