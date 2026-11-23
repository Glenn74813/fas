package ph.gov.pcso.fas.documents;

/**
 * Implemented by a module whose documents carry supporting documents (PD 1445 s.4(6): claims supported by complete
 * documentation): journal vouchers, disbursement vouchers, supplier invoices, official receipts, liquidations. The
 * module decides who may see and who may add them; downloads follow {@link #canRead}.
 */
public interface SupportingDocumentPolicy extends AttachmentAccessPolicy {

    /** What the owner is called on screen, e.g. "Disbursement voucher". */
    String ownerName();

    /** Whether the current user may add a supporting document to {@code ownerRef}; throws NotFound if it does not exist. */
    boolean canAttach(String ownerRef);
}
