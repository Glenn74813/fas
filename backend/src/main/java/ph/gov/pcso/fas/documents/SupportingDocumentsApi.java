package ph.gov.pcso.fas.documents;

import java.util.Set;

/** The supporting documents filed with a business document, for checks such as a claim's required documents. */
public interface SupportingDocumentsApi {

    /** The kinds of document attached to the owner, e.g. "Sales invoice". */
    Set<String> kinds(String ownerType, String ownerRef);

    /** How many supporting documents are attached to the owner (e.g. for a validation rule on attachments). */
    default int count(String ownerType, String ownerRef) {
        return kinds(ownerType, ownerRef).size();
    }
}
