package ph.gov.pcso.fas.documents.internal;

import java.io.IOException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.integrity.IntegrityCheck;

/**
 * Stored documents as a recovery check (MP 19-07): every attached file is in the file store and still matches the
 * SHA-256 recorded at upload, so a restored database and a restored file store belong together.
 */
@Configuration(proxyBeanMethods = false)
class DocumentChecks {

    @Bean
    IntegrityCheck attachedFilesPresent(JdbcClient jdbc, FileStore store) {
        return IntegrityCheck.of("DOC_FILES", "Documents", "Every attached file is in the file store and matches its recorded fingerprint",
                "Restore the file store from the backup taken with the database, then run the checks again.", () -> {
                    var missing = new ArrayList<String>();
                    for (var sha : jdbc.sql("SELECT DISTINCT sha256 FROM doc.attachment").query(String.class).list()) {
                        try (var in = store.get(sha.trim())) {
                            var digest = MessageDigest.getInstance("SHA-256");
                            var buf = new byte[65536];
                            for (int n; (n = in.read(buf)) > 0;) {
                                digest.update(buf, 0, n);
                            }
                            if (!HexFormat.of().formatHex(digest.digest()).equalsIgnoreCase(sha.trim())) {
                                missing.add("file " + sha.trim().substring(0, 12) + "… altered");
                            }
                        } catch (IOException e) {
                            missing.add("file " + sha.trim().substring(0, 12) + "… missing");
                        } catch (java.security.NoSuchAlgorithmException e) {
                            throw new IllegalStateException(e);
                        }
                    }
                    return missing;
                });
    }
}
