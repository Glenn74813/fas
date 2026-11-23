package ph.gov.pcso.fas.documents;

/**
 * Implemented by each module that owns attachments. Without a policy for an owner type, nobody can download its
 * files: access is denied by default.
 */
public interface AttachmentAccessPolicy {

    String ownerType();

    /** Whether the current user may download files attached to {@code ownerRef}. */
    boolean canRead(String ownerRef);
}
