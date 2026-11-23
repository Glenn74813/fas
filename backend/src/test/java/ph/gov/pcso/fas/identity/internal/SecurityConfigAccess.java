package ph.gov.pcso.fas.identity.internal;

/** Test access to the security configuration's constants. */
public final class SecurityConfigAccess {

    private SecurityConfigAccess() {
    }

    public static String csp() {
        return SecurityConfig.CSP;
    }
}
