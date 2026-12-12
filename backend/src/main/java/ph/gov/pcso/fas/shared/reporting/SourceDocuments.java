package ph.gov.pcso.fas.shared.reporting;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * The drilldown from a journal to the document it was posted from (TOR 7.2): a module that posts journals names its
 * source documents for the reference written on the journal ({@code sourceType} + {@code sourceRef}): number, date,
 * party, amount, status and the screen that opens it. A type no module names is shown from its journals alone.
 */
public interface SourceDocuments {

    /**
     * A source document as the drilldown shows it.
     *
     * @param title  the kind of document in words, e.g. "Disbursement voucher"
     * @param path   the screen that opens it (with the document selected where the screen allows), e.g. {@code /payables?id=…}
     */
    record Header(String title, String number, LocalDate date, String party, BigDecimal amount, String status, String particulars,
            String fundCode, String path) {
    }

    /** The source types this module names, e.g. {@code DISBURSEMENT_VOUCHER}. */
    Set<String> sourceTypes();

    /** The document behind a journal's source reference, if this module still holds it. */
    Optional<Header> find(String sourceType, String sourceRef);

    static SourceDocuments of(String sourceType, Function<String, Optional<Header>> lookup) {
        return new SourceDocuments() {
            @Override
            public Set<String> sourceTypes() {
                return Set.of(sourceType);
            }

            @Override
            public Optional<Header> find(String type, String ref) {
                return sourceType.equals(type) ? lookup.apply(ref) : Optional.empty();
            }
        };
    }
}
