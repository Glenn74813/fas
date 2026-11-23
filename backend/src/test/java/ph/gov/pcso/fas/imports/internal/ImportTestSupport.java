package ph.gov.pcso.fas.imports.internal;

import java.io.InputStream;
import java.util.UUID;
import org.springframework.context.ApplicationContext;

/** Test access to the package-private import service for integration tests in owning modules. */
public final class ImportTestSupport {

    public record Job(UUID id, String status, int validRows, int invalidRows, int duplicateRows) {
    }

    private ImportTestSupport() {
    }

    private static Job job(ImportService.JobView v) {
        return new Job(v.id(), v.status(), v.validRows(), v.invalidRows(), v.duplicateRows());
    }

    public static Job upload(ApplicationContext ctx, String type, String fileName, InputStream content) {
        try {
            return job(ctx.getBean(ImportService.class).upload(type, fileName, content, null, null));
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static Job submit(ApplicationContext ctx, UUID id) {
        return job(ctx.getBean(ImportService.class).submit(id));
    }

    public static String errors(ApplicationContext ctx, UUID id) {
        try {
            return ctx.getBean(ImportService.class).errorReportCsv(id);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
