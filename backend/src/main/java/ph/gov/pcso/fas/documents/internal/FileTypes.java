package ph.gov.pcso.fas.documents.internal;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Allow-listed file types, identified by extension <em>and</em> content (MP §16.1 upload validation; F §8). A file
 * whose bytes do not match its extension is rejected, so a renamed executable cannot pass as a PDF. Macro-enabled
 * Office formats (.docm, .xlsm, .pptm) are not on the list.
 */
final class FileTypes {

    enum Kind {
        PDF("application/pdf"),
        DOCX("application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
        XLSX("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
        PPTX("application/vnd.openxmlformats-officedocument.presentationml.presentation"),
        DOC("application/msword"),
        XLS("application/vnd.ms-excel"),
        PPT("application/vnd.ms-powerpoint"),
        PNG("image/png"),
        JPEG("image/jpeg"),
        CSV("text/csv"),
        TXT("text/plain");

        final String contentType;

        Kind(String contentType) {
            this.contentType = contentType;
        }
    }

    static final Map<String, Kind> BY_EXTENSION = Map.ofEntries(
            Map.entry("pdf", Kind.PDF), Map.entry("docx", Kind.DOCX), Map.entry("xlsx", Kind.XLSX),
            Map.entry("pptx", Kind.PPTX), Map.entry("doc", Kind.DOC), Map.entry("xls", Kind.XLS),
            Map.entry("ppt", Kind.PPT), Map.entry("png", Kind.PNG), Map.entry("jpg", Kind.JPEG),
            Map.entry("jpeg", Kind.JPEG), Map.entry("csv", Kind.CSV), Map.entry("txt", Kind.TXT));

    static final int MAX_ZIP_ENTRIES = 10_000;
    static final long MAX_UNZIPPED_BYTES = 200L * 1024 * 1024;

    private FileTypes() {
    }

    static Optional<Kind> byExtension(String fileName) {
        int dot = fileName == null ? -1 : fileName.lastIndexOf('.');
        return dot < 0 ? Optional.empty() : Optional.ofNullable(BY_EXTENSION.get(fileName.substring(dot + 1).toLowerCase(Locale.ROOT)));
    }

    /** Checks that {@code head} (the first bytes, up to 64 KiB) is consistent with {@code kind}. */
    static boolean contentMatches(Kind kind, byte[] head) {
        return switch (kind) {
            case PDF -> startsWith(head, "%PDF-".getBytes(StandardCharsets.US_ASCII));
            case DOCX, XLSX, PPTX -> startsWith(head, new byte[] {'P', 'K', 3, 4});
            case DOC, XLS, PPT -> startsWith(head, new byte[] {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0,
                    (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1});
            case PNG -> startsWith(head, new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
            case JPEG -> startsWith(head, new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF});
            case CSV, TXT -> isText(head);
        };
    }

    /**
     * For OOXML: the archive must be a real Office document of the claimed kind, within entry-count and expanded-size
     * limits (zip-bomb guard), with no macro project.
     */
    static Optional<String> ooxmlProblem(Kind kind, InputStream zip) throws IOException {
        var names = new HashSet<String>();
        long expanded = 0;
        var buffer = new byte[8192];
        try (var in = new ZipInputStream(zip)) {
            ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                if (names.size() >= MAX_ZIP_ENTRIES) {
                    return Optional.of("Too many entries in the document");
                }
                names.add(e.getName());
                int n;
                while ((n = in.read(buffer)) > 0) {
                    expanded += n;
                    if (expanded > MAX_UNZIPPED_BYTES) {
                        return Optional.of("Document expands to more than " + (MAX_UNZIPPED_BYTES >> 20) + " MiB");
                    }
                }
            }
        } catch (java.util.zip.ZipException ex) {
            return Optional.of("Not a valid Office document");
        }
        if (!names.contains("[Content_Types].xml")) {
            return Optional.of("Not a valid Office document");
        }
        var prefix = switch (kind) {
            case DOCX -> "word/";
            case XLSX -> "xl/";
            case PPTX -> "ppt/";
            default -> throw new IllegalArgumentException(kind.name());
        };
        if (names.stream().noneMatch(n -> n.startsWith(prefix))) {
            return Optional.of("The file content does not match its ." + kind.name().toLowerCase() + " extension");
        }
        if (names.stream().anyMatch(n -> n.toLowerCase(Locale.ROOT).endsWith("vbaproject.bin"))) {
            return Optional.of("Documents with macros are not accepted");
        }
        return Optional.empty();
    }

    /** Safe download name: path separators, control characters and quotes removed, length capped. */
    static String sanitizeName(String fileName) {
        var base = fileName == null ? "file" : fileName.replace('\\', '/');
        base = base.substring(base.lastIndexOf('/') + 1);
        base = base.replaceAll("[\\p{Cntrl}\"<>:|?*]", "_").trim();
        if (base.isEmpty() || base.equals(".") || base.equals("..")) {
            base = "file";
        }
        return base.length() > 200 ? base.substring(base.length() - 200) : base;
    }

    private static boolean startsWith(byte[] data, byte[] prefix) {
        return data.length >= prefix.length && Arrays.equals(Arrays.copyOf(data, prefix.length), prefix);
    }

    /** UTF-8 text without NUL bytes (a trailing partial character from truncation is tolerated). */
    private static boolean isText(byte[] head) {
        for (byte b : head) {
            if (b == 0) {
                return false;
            }
        }
        var decoder = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        for (int trim = 0; trim < 4 && trim <= head.length; trim++) {
            try {
                decoder.reset().decode(ByteBuffer.wrap(head, 0, head.length - trim));
                return true;
            } catch (CharacterCodingException ex) {
                // retry without a possibly truncated trailing multi-byte character
            }
        }
        return false;
    }
}
