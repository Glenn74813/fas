package ph.gov.pcso.fas.documents.internal;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Where file bytes live. Content-addressed by SHA-256, write-once (C §7). */
interface FileStore {

    /** Moves {@code source} into the store under {@code sha256}; a no-op if identical content is already stored. */
    void put(String sha256, Path source) throws IOException;

    InputStream get(String sha256) throws IOException;

    /** A temp file on the same volume, so {@link #put} can move it atomically. */
    Path newTempFile() throws IOException;
}

/** Malware scanning port (TOR 12.3). */
interface MalwareScanner {

    record Result(boolean clean, String signature) {
    }

    Result scan(Path file) throws IOException;

    String engine();
}

/** Local or mounted file system (on-prem share or a cloud volume). Azure Blob / S3 adapters can replace it (CL-007). */
class FileSystemFileStore implements FileStore {

    private final Path root;

    FileSystemFileStore(Path root) throws IOException {
        this.root = Files.createDirectories(root.toAbsolutePath().normalize());
    }

    private Path pathFor(String sha256) {
        if (!sha256.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Invalid content hash");
        }
        return root.resolve(sha256.substring(0, 2)).resolve(sha256.substring(2, 4)).resolve(sha256);
    }

    @Override
    public void put(String sha256, Path source) throws IOException {
        var target = pathFor(sha256);
        if (Files.exists(target)) {
            Files.deleteIfExists(source);
            return;
        }
        Files.createDirectories(target.getParent());
        Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
        target.toFile().setReadOnly();
    }

    @Override
    public InputStream get(String sha256) throws IOException {
        return Files.newInputStream(pathFor(sha256));
    }

    @Override
    public Path newTempFile() throws IOException {
        return Files.createTempFile(Files.createDirectories(root.resolve(".incoming")), "upload-", ".tmp");
    }
}

/** ClamAV daemon over its documented INSTREAM protocol (one candidate product; the approved scanner is CL-042). */
class ClamdScanner implements MalwareScanner {

    private final String host;
    private final int port;
    private final int timeoutMillis;

    ClamdScanner(String host, int port, int timeoutMillis) {
        this.host = host;
        this.port = port;
        this.timeoutMillis = timeoutMillis;
    }

    @Override
    public Result scan(Path file) throws IOException {
        try (var socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), timeoutMillis);
            socket.setSoTimeout(timeoutMillis);
            var out = new DataOutputStream(socket.getOutputStream());
            out.write("zINSTREAM\0".getBytes(StandardCharsets.US_ASCII));
            try (var in = Files.newInputStream(file)) {
                var buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.writeInt(n);
                    out.write(buf, 0, n);
                }
            }
            out.writeInt(0);
            out.flush();
            var reply = new ByteArrayOutputStream();
            var in = socket.getInputStream();
            int b;
            while ((b = in.read()) > 0) {
                reply.write(b);
            }
            var text = reply.toString(StandardCharsets.US_ASCII).trim();
            if (text.endsWith("OK")) {
                return new Result(true, null);
            }
            if (text.endsWith("FOUND")) {
                return new Result(false, text.replaceFirst("^stream:\\s*", "").replaceFirst("\\s*FOUND$", ""));
            }
            throw new IOException("Unexpected scanner reply: " + text);
        }
    }

    @Override
    public String engine() {
        return "clamd@" + host + ":" + port;
    }
}

/** SIMULATOR – NOT VALIDATED. Flags the standard EICAR test file only. */
class SimulatedScanner implements MalwareScanner {

    static final String EICAR = "X5O!P%@AP[4\\PZX54(P^)7CC)7}$EICAR-STANDARD-ANTIVIRUS-TEST-FILE!$H+H*";

    @Override
    public Result scan(Path file) throws IOException {
        var content = new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
        return content.contains(EICAR) ? new Result(false, "Eicar-Test-Signature") : new Result(true, null);
    }

    @Override
    public String engine() {
        return "SIMULATOR";
    }
}

@Configuration(proxyBeanMethods = false)
class StorageConfig {

    @Bean
    FileStore fileStore(@Value("${fas.attachments.storage-path:data/attachments}") String path) throws IOException {
        return new FileSystemFileStore(Path.of(path));
    }

    @Bean
    @ConditionalOnProperty(name = "fas.attachments.clamd.host")
    MalwareScanner clamdScanner(@Value("${fas.attachments.clamd.host}") String host,
            @Value("${fas.attachments.clamd.port:3310}") int port,
            @Value("${fas.attachments.clamd.timeout-ms:30000}") int timeout) {
        return new ClamdScanner(host, port, timeout);
    }

    @Bean
    @ConditionalOnMissingBean(MalwareScanner.class)
    @ConditionalOnProperty(name = "fas.integrations.allow-simulators", havingValue = "true")
    MalwareScanner simulatedScanner() {
        return new SimulatedScanner();
    }
}
