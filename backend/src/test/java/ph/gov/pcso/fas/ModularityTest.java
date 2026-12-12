package ph.gov.pcso.fas;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;
import org.springframework.modulith.docs.Documenter;

/**
 * Module boundaries (E §2, MP §4.1): no cycles, and modules touch each other only through published API packages.
 * Also regenerates the module diagrams under target/spring-modulith-docs.
 */
@Tag("MP-4.2-02")
@Tag("MP-4.1-02")
class ModularityTest {

    private final ApplicationModules modules = ApplicationModules.of(FasApplication.class, new DoNotIncludeTestsInAnyBuildFolder());

    @Test
    void moduleBoundariesAreRespected() {
        modules.verify();
    }

    @Test
    void writeModuleDocumentation() {
        new Documenter(modules).writeModulesAsPlantUml().writeIndividualModulesAsPlantUml();
    }
}
