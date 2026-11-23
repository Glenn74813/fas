/**
 * Operations: the error and transaction logs (TOR 27.4), request rate limiting and security monitoring with alerts to
 * administrators (MP-16.1-05; TOR 27.5.4-27.5.6, 27.6.6, 27.6.16). It implements the shared {@code ErrorRecorder} and
 * {@code SecurityEvents} interfaces, so no business module depends on it.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Operations")
package ph.gov.pcso.fas.operations;
