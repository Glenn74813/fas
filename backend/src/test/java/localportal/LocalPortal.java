package localportal;

import org.springframework.boot.SpringApplication;
import ph.gov.pcso.fas.FasApplication;

/**
 * Runs the whole FAS backend on a developer machine for demos and manual testing:
 * {@code ./mvnw spring-boot:test-run -Dspring-boot.run.main-class=localportal.LocalPortal}.
 *
 * <p>Lives in the test sources on purpose, so nothing here can reach the production artifact. It starts SQL Server in
 * Docker (a fresh, throw-away database each run), loads synthetic demo data and replaces Entra ID sign-in with a
 * "choose a demo user" page. It is not a way to run FAS with real data.
 */
public final class LocalPortal {

    private LocalPortal() {
    }

    public static void main(String[] args) {
        SpringApplication.from(FasApplication::main).with(LocalPortalConfig.class).run(args);
    }
}
