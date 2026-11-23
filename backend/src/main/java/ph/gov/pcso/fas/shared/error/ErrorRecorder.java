package ph.gov.pcso.fas.shared.error;

/**
 * Writes the error log (TOR 27.4.4, 27.5.4, 27.5.5). Implemented by the operations module; defined here so the error
 * advice and every module's background jobs can record failures without depending on it. Recording never throws: a
 * failure to log is itself only written to the application log.
 */
public interface ErrorRecorder {

    enum Severity { WARNING, ERROR, CRITICAL }

    /**
     * One failure. {@code source} is the component (handler method or job), {@code resource} what was being worked on
     * (e.g. the request route or a message reference) and {@code actionTaken} what the system did about it.
     */
    record Failure(Severity severity, String code, String message, String source, String resource, String actionTaken, Throwable error) {
    }

    void record(Failure failure);

    /** Does nothing; for slices and tests without the operations module. */
    ErrorRecorder NONE = f -> {
    };
}
