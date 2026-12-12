package ph.gov.pcso.fas.documents;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Every file stored through {@link AttachmentApi} (supporting documents, procurement papers, asset images, logos,
 * uploaded import files …) as an upload record (TOR 9.2): who uploaded it and when, its name, type, size and SHA-256.
 * Metadata only; the content is downloaded through the attachment endpoint, which applies the owner's access policy.
 */
public interface UploadedFilesApi {

    record UploadedFile(UUID id, String ownerType, String ownerRef, String fileName, String contentType, long sizeBytes, String sha256,
            Long uploadedBy, String uploadedByName, Instant uploadedAt) {
    }

    /**
     * Files uploaded in {@code [from, to)} (either may be null), optionally of one owner type, by one user, or whose file
     * name contains {@code text}; newest first, at most {@code limit}. No access check: the caller decides who may list.
     */
    List<UploadedFile> uploads(Instant from, Instant to, String ownerType, Long uploadedBy, String text, int limit);
}
