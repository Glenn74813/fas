package ph.gov.pcso.fas;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Properties;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Branch-scoped access (Inc 162, F-security-model section 1): permission checks without an office ({@code
 * access.require(PERMISSION)}, {@code access.can(PERMISSION)} or {@code Scope.ANY}) only pass for head-office grants, so
 * a screen that uses them is closed to branch users and its lists are not filtered by office. Office data must use
 * {@code requireAny} / {@code scopeOf} with {@code OfficeFilter} for lists and {@code requireRecord} for one record.
 *
 * <p>This ratchet counts the unscoped checks per module and fails when a module has more than its baseline in
 * {@code src/test/resources/unscoped-checks-baseline.properties}. Increments 163-166 convert modules and lower the
 * numbers; checks of SYSTEM permissions (configuration, chart of accounts, users, consolidation ...) legitimately stay.
 * After converting, rewrite the baseline with {@code -Dfas.ratchet.write=true}; never raise a number without saying in
 * the increment's notes which SYSTEM permission the new check is for.
 */
class UnscopedChecksRatchetTest {

    static final Path SOURCES = Path.of("src", "main", "java", "ph", "gov", "pcso", "fas");
    static final Path BASELINE = Path.of("src", "test", "resources", "unscoped-checks-baseline.properties");

    /** {@code .require(X)} / {@code .can(X)} with one argument, and every {@code Scope.ANY}. */
    static final Pattern UNSCOPED = Pattern.compile(
            "\\.(?:require|can)\\(\\s*[A-Za-z_][A-Za-z0-9_.]*\\s*\\)|\\.(?:require|can)\\(\\s*\"[a-z0-9:-]+\"\\s*\\)|Scope\\.ANY\\b");

    @Test
    void noModuleAddsUnscopedChecks() throws IOException {
        var counts = count();
        if (Boolean.getBoolean("fas.ratchet.write")) {
            var sb = new StringBuilder("""
                    # Unscoped permission checks per module (UnscopedChecksRatchetTest, Inc 162). Only lower these numbers:
                    # convert office data to requireAny / scopeOf / requireRecord, then rewrite with -Dfas.ratchet.write=true.
                    """);
            counts.forEach((m, n) -> sb.append(m).append('=').append(n).append('\n'));
            Files.writeString(BASELINE, sb.toString(), StandardCharsets.UTF_8);
        }
        var baseline = new Properties();
        try (var in = Files.newBufferedReader(BASELINE, StandardCharsets.UTF_8)) {
            baseline.load(in);
        }
        var over = new ArrayList<String>();
        counts.forEach((module, n) -> {
            int allowed = Integer.parseInt(baseline.getProperty(module, "0"));
            if (n > allowed) {
                over.add(module + ": " + n + " unscoped checks, baseline " + allowed);
            }
        });
        assertThat(over).as("modules with more unscoped permission checks than their baseline (use requireAny / scopeOf / "
                + "requireRecord for office data; see this test's Javadoc)").isEmpty();
    }

    static TreeMap<String, Integer> count() throws IOException {
        var counts = new TreeMap<String, Integer>();
        try (Stream<Path> modules = Files.list(SOURCES)) {
            for (var module : modules.filter(Files::isDirectory).toList()) {
                int n = 0;
                try (Stream<Path> files = Files.walk(module)) {
                    for (var f : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                        var m = UNSCOPED.matcher(Files.readString(f, StandardCharsets.UTF_8));
                        while (m.find()) {
                            n++;
                        }
                    }
                }
                counts.put(module.getFileName().toString(), n);
            }
        }
        return counts;
    }
}
