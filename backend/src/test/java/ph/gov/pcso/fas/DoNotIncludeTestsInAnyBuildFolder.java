package ph.gov.pcso.fas;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.core.importer.Location;
import java.util.regex.Pattern;

/**
 * ArchUnit's {@link ImportOption.DoNotIncludeTests} recognises only {@code target/test-classes}, so builds into another
 * folder ({@code -Pcheck..} → {@code target-check4/test-classes}, the IDE's {@code target-ide}) analysed the test classes
 * as if they were production code: test-only helpers that a test in another module uses (for example
 * {@code financialreporting.internal.ReportingTestSupport} used by {@code accounting...PostingIntegrityIT}) and the tests
 * that read the catalogue with {@code JdbcTemplate} then broke the production rules. The rules themselves are unchanged:
 * they apply to every production class, exactly as in the default {@code target} build.
 */
public final class DoNotIncludeTestsInAnyBuildFolder implements ImportOption {

    private static final Pattern TESTS = Pattern.compile(".*/target[^/]*/test-classes/.*");
    private static final ImportOption DEFAULT = new ImportOption.DoNotIncludeTests();

    @Override
    public boolean includes(Location location) {
        return DEFAULT.includes(location) && !location.matches(TESTS);
    }
}
