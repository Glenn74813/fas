package ph.gov.pcso.fas.documents;

import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;

/**
 * Secure storage for uploaded files (TOR 12.3/24.4: type and size validation, malware scanning, audit; 22.4.5 asset
 * images; 24.1.6 Word/Excel/PowerPoint/PDF). Files are owned by a business object ({@code ownerType} +
 * {@code ownerRef}); the owning module decides who may read them through an {@link AttachmentAccessPolicy}.
 */
public interface AttachmentApi {

    record StoredFile(UUID id, String fileName, String contentType, long sizeBytes, String sha256) {
    }

    /**
     * Validates, scans and stores a file in the caller's transaction. Rejects disallowed types, content that does not
     * match its extension, oversized or zip-bomb files, and anything the scanner flags.
     */
    StoredFile store(String ownerType, String ownerRef, String fileName, InputStream content) throws IOException;

    /** Opens a stored file for the owning module's own processing (e.g. parsing an import). No access check. */
    InputStream open(UUID attachmentId) throws IOException;

    StoredFile describe(UUID attachmentId);
}
