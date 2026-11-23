package ph.gov.pcso.fas;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.modulith.Modulithic;

/**
 * PCSO Financial Accounting System.
 *
 * <p>A modular monolith: every top-level package under {@code ph.gov.pcso.fas} is an application module
 * (see docs/phase0/E-module-dependencies.md). Module boundaries are verified by {@code ModularityTest}.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@Modulithic(sharedModules = "shared")
public class FasApplication {

    public static void main(String[] args) {
        SpringApplication.run(FasApplication.class, args);
    }
}
