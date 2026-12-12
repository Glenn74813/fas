package ph.gov.pcso.fas;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTag;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.springframework.data.repository.Repository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.RestController;

/** Coding rules from MP §4.4, §16.1 and §27, enforced on every build. */
@AnalyzeClasses(packages = "ph.gov.pcso.fas", importOptions = {ImportOption.DoNotIncludeTests.class, DoNotIncludeTestsInAnyBuildFolder.class})
class ArchitectureTest {

    // the one exception: drawing a printed form from its workbook measures the page in points (column widths, margins,
    // scale), not money (documents.internal.ExcelHtml)
    private static final String PAGE_GEOMETRY = ".*\\.documents\\.internal\\.ExcelHtml(\\$.*)?";

    /** MP §4.4: never floating point for amounts, rates or quantities. */
    @ArchTest
    @ArchTag("MP-4.4-03")
    static final ArchRule noFloatingPointFields = fields().that().areDeclaredInClassesThat().haveNameNotMatching(PAGE_GEOMETRY).should().notHaveRawType(double.class)
            .andShould().notHaveRawType(float.class).andShould().notHaveRawType(Double.class)
            .andShould().notHaveRawType(Float.class)
            .because("financial values use BigDecimal / DECIMAL (MP §4.4)");

    @ArchTest
    @ArchTag("MP-4.4-03")
    static final ArchRule noFloatingPointReturnTypes = noMethods().that().areDeclaredInClassesThat().haveNameNotMatching(PAGE_GEOMETRY)
            .should().haveRawReturnType(double.class)
            .orShould().haveRawReturnType(float.class).because("financial values use BigDecimal (MP §4.4)");

    /** MP §4.1: no business logic or persistence access in the web layer. */
    @ArchTest
    @ArchTag("MP-4.1-02")
    static final ArchRule controllersDoNotUseRepositories = noClasses().that().areAnnotatedWith(RestController.class)
            .should().dependOnClassesThat().areAssignableTo(Repository.class)
            .because("controllers delegate to application services (MP §4.1)");

    /** All SQL goes through JdbcClient/JPA with bound parameters; JdbcTemplate string APIs invite concatenation. */
    @ArchTest
    @ArchTag("MP-16.1-03")
    static final ArchRule noJdbcTemplate = noClasses().should().dependOnClassesThat().areAssignableTo(JdbcTemplate.class)
            .because("use JdbcClient with named parameters (MP §16.1, TOR 27.2.5)");

    /**
     * The waivers of GHSA-pc63-qcmh-9cmg and GHSA-j9f9-w8pj-32f8 (scripts/sca-allowlist.json) rest on the FAS not
     * rendering XSLT views or server-sent events with view fragments; Spring Framework 6.2 has no open-source fix.
     */
    @ArchTest
    @ArchTag("MP-23-32")
    static final ArchRule noXsltViewsOrServerSentEvents = noClasses().should().dependOnClassesThat()
            .haveFullyQualifiedName("org.springframework.web.servlet.view.xslt.XsltView")
            .orShould().dependOnClassesThat().resideInAPackage("org.springframework.web.servlet.view.xslt..")
            .orShould().dependOnClassesThat().haveFullyQualifiedName("org.springframework.web.servlet.mvc.method.annotation.SseEmitter")
            .orShould().dependOnClassesThat().haveFullyQualifiedName("org.springframework.web.servlet.view.FragmentsRendering")
            .because("the SCA waivers for Spring Framework 6.2 depend on it (scripts/sca-allowlist.json)");

    @ArchTest
    static final ArchRule noSystemOut = noClasses().should().accessField(System.class, "out")
            .orShould().accessField(System.class, "err").because("use the logger, which carries the correlation ID");
}
