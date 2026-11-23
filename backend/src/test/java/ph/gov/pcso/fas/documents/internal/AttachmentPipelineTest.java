package ph.gov.pcso.fas.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/** Upload validation, malware scanning and integrity (TOR 12.3, 24.4; MP §16.1 secure uploads). */
@Tag("MP-12.3-01")
@Tag("MP-12.3-02")
@Tag("MP-16.1-06")
class AttachmentPipelineTest {

    @TempDir
    Path dir;
    AttachmentService service;
    AttachmentRepository repo;

    @BeforeEach
    void setUp() throws Exception {
        repo = mock(AttachmentRepository.class);
        when(repo.save(any())).thenAnswer(i -> i.getArgument(0));
        service = new AttachmentService(repo, new FileSystemFileStore(dir), Optional.of(new SimulatedScanner()), List.of(),
                new BusinessClock(Clock.fixed(Instant.parse("2027-01-01T00:00:00Z"), ZoneOffset.UTC)), mock(AuditTrail.class),
                1024 * 1024);
    }

    private Errors.RuleViolation rejected(String name, byte[] content) {
        return (Errors.RuleViolation) org.assertj.core.api.Assertions.catchThrowable(
                () -> service.store("TEST", "1", name, new ByteArrayInputStream(content)));
    }

    @Test
    void acceptsAValidPdfAndRecordsItsHash() throws Exception {
        var stored = service.store("TEST", "1", "report.pdf", new ByteArrayInputStream("%PDF-1.7\n...".getBytes()));
        assertThat(stored.contentType()).isEqualTo("application/pdf");
        assertThat(stored.sha256()).hasSize(64);
        try (var in = new FileSystemFileStore(dir).get(stored.sha256())) {
            assertThat(new String(in.readAllBytes())).startsWith("%PDF-");
        }
    }

    @Test
    void rejectsExtensionsOutsideTheAllowList() {
        assertThat(rejected("tool.exe", new byte[] {'M', 'Z'}).code()).isEqualTo("FILE_TYPE_NOT_ALLOWED");
        assertThat(rejected("macro.xlsm", new byte[] {'P', 'K', 3, 4}).code()).isEqualTo("FILE_TYPE_NOT_ALLOWED");
    }

    @Test
    void rejectsContentThatDoesNotMatchTheExtension() {
        assertThat(rejected("invoice.pdf", new byte[] {'M', 'Z', 0, 0}).code()).isEqualTo("CONTENT_MISMATCH");
        assertThat(rejected("list.csv", new byte[] {1, 0, 2, 0}).code()).isEqualTo("CONTENT_MISMATCH");
    }

    @Test
    void rejectsMalware() {
        assertThat(rejected("eicar.txt", SimulatedScanner.EICAR.getBytes(StandardCharsets.US_ASCII)).code())
                .isEqualTo("MALWARE_DETECTED");
        assertThat(dir.resolve(".incoming")).isEmptyDirectory();
    }

    @Test
    void rejectsOversizedAndEmptyFiles() {
        assertThat(rejected("big.txt", new byte[1024 * 1024 + 1]).code()).isEqualTo("FILE_TOO_LARGE");
        assertThat(rejected("empty.txt", new byte[0]).code()).isEqualTo("EMPTY_FILE");
    }

    @Test
    void officeFilesMustBeRealDocumentsWithoutMacros() throws Exception {
        assertThat(rejected("fake.docx", zip("hello.txt", "[Content_Types].xml")).code()).isEqualTo("INVALID_DOCUMENT");
        assertThat(rejected("macro.docx", zip("[Content_Types].xml", "word/document.xml", "word/vbaProject.bin")).code())
                .isEqualTo("INVALID_DOCUMENT");
        assertThat(service.store("TEST", "1", "ok.docx", new ByteArrayInputStream(zip("[Content_Types].xml", "word/document.xml")))
                .contentType()).contains("wordprocessingml");
    }

    @Test
    void uploadsAreRefusedWhenNoScannerIsConfigured() throws Exception {
        var noScanner = new AttachmentService(repo, new FileSystemFileStore(dir), Optional.empty(), List.of(),
                new BusinessClock(Clock.systemUTC()), mock(AuditTrail.class), 1024);
        assertThatThrownBy(() -> noScanner.store("TEST", "1", "a.txt", new ByteArrayInputStream("hi".getBytes())))
                .hasFieldOrPropertyWithValue("code", "SCANNER_UNAVAILABLE");
    }

    @Test
    void downloadNamesAreSanitized() {
        assertThat(FileTypes.sanitizeName("../../etc/passwd")).isEqualTo("passwd");
        assertThat(FileTypes.sanitizeName("C:\\x\\a\"b<c>.pdf")).isEqualTo("a_b_c_.pdf");
        assertThat(FileTypes.sanitizeName("..")).isEqualTo("file");
    }

    @Test
    void storedFilesAreImmutableAndDeduplicated() throws Exception {
        var a = service.store("TEST", "1", "a.txt", new ByteArrayInputStream("same".getBytes()));
        var b = service.store("TEST", "2", "b.txt", new ByteArrayInputStream("same".getBytes()));
        assertThat(a.sha256()).isEqualTo(b.sha256());
        try (var files = Files.walk(dir)) {
            assertThat(files.filter(Files::isRegularFile).count()).isEqualTo(1);
        }
    }

    private static byte[] zip(String... entries) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var z = new ZipOutputStream(bytes)) {
            for (var e : entries) {
                z.putNextEntry(new ZipEntry(e));
                z.write("<x/>".getBytes());
                z.closeEntry();
            }
        }
        return bytes.toByteArray();
    }
}
