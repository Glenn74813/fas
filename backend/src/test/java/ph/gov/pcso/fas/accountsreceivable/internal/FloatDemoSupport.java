package ph.gov.pcso.fas.accountsreceivable.internal;

import java.time.LocalDate;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.support.Actors;

/** Test and demo access to the float and Not-on-Us report (Increment 183) from outside the package. */
public final class FloatDemoSupport {

    private final FloatNotOnUsReport report;
    private final JdbcClient jdbc;

    public FloatDemoSupport(ApplicationContext ctx) {
        this.report = ctx.getBean(FloatNotOnUsReport.class);
        this.jdbc = ctx.getBean(JdbcClient.class);
    }

    /** Records the bank's clearing advice of the remittance with this bank reference. */
    public void clearing(long actor, String bankRef, String instrument, String draweeBank, String checkNo, String status, LocalDate date,
            String returnReason, String note) {
        var id = jdbc.sql("SELECT public_id FROM ar.remittance WHERE bank_ref = :r").param("r", bankRef).query(UUID.class).single();
        Actors.as(actor, () -> report.recordClearing(id, new FloatNotOnUsReport.ClearingInput(instrument, draweeBank, checkNo, status, date,
                returnReason, note)));
    }
}
