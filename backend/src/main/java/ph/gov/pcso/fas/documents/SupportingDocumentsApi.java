package ph.gov.pcso.fas.documents;

import java.util.Set;

/** The supporting documents filed with a business document, for checks such as a claim's required documents. */
public interface SupportingDocumentsApi {

    /** The kinds of document attached to the owner, e.g. "Sales invoice". */
    Set<String> kinds(String ownerType, String ownerRef);
}
