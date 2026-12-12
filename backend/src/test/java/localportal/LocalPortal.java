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

    /** The online demo (cloudflare/README.md), whose address e-invoice links and QR codes carry. */
    static final String DEMO_SITE = "https://fas-demo.pages.dev";

    public static void main(String[] args) {
        // Buyers' e-invoice links and QR codes point at the online demo, which forwards them here, so they open from
        // any phone. FAS_PUBLIC_BASE_URL (or -Dfas.public-base-url) overrides it.
        if (System.getenv("FAS_PUBLIC_BASE_URL") == null && System.getProperty("fas.public-base-url") == null) {
            System.setProperty("fas.public-base-url", DEMO_SITE);
        }
        // Demo sessions last a working day of inactivity (production keeps FAS_SESSION_IDLE_TIMEOUT, 30 min by default),
        // so a demo left open is not signed out; the page also renews the session while the user works.
        if (System.getenv("FAS_SESSION_IDLE_TIMEOUT") == null && System.getProperty("spring.session.timeout") == null) {
            System.setProperty("spring.session.timeout", "8h");
            System.setProperty("server.servlet.session.timeout", "8h");
        }
        SpringApplication.from(FasApplication::main).with(LocalPortalConfig.class).run(args);
    }
}
