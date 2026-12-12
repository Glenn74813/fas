package ph.gov.pcso.fas.imports;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

/**
 * The records an upload created or changed (TOR 9.2: the upload history leads to what each upload wrote), e.g. the
 * journals of a journal upload or the remittances of a remittance file. Implemented by the module that owns the upload
 * types, reading its own tables by the upload's job ID, as {@link ImportType#reconcile} does.
 */
public interface UploadedRecords {

    /**
     * @param kind        what the record is, e.g. "Journal"
     * @param reference   its number or code
     * @param description what it says, e.g. the journal description or the agency name
     * @param amount      its amount, when it has one
     * @param path        the screen that shows it, e.g. {@code /journals?id=...}
     */
    record Link(String kind, String reference, String description, BigDecimal amount, String path) {
    }

    /** The upload types this bean answers for. */
    Set<String> typeCodes();

    /** At most {@code limit} records written by the upload {@code jobId} of type {@code typeCode}, in a stable order. */
    List<Link> records(String typeCode, String jobId, int limit);
}
