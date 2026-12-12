package ph.gov.pcso.fas.billing.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;

/**
 * Increment 94 (TOR 16.4, 16.5) for the demo portal and tests: a customer with its own collection instructions, and a
 * finalized bill with a long narrative whose wording is revised once.
 */
public final class BillWordingDemoSupport {

    public static final String NARRATIVE = """
            Use of the PCSO Main Office function hall for the lessee's annual planning seminar (demo):

            1. Function hall, 8:00 AM to 5:00 PM, with sound system and projector.
            2. Two coffee breaks and lunch for 60 participants.
            3. Janitorial and security services for the day.

            Rates follow the schedule of fees for the use of PCSO facilities (demo).""";

    private final ApplicationContext ctx;

    public BillWordingDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
    }

    /** Gives a customer its own collection instructions. */
    public void customerInstructions(long officer, String customerNo, String text) {
        var master = ctx.getBean(MasterService.class);
        var c = Actors.as(officer, () -> master.customers(customerNo)).stream().filter(x -> x.customerNo().equals(customerNo)).findFirst().orElseThrow();
        Actors.as(officer, () -> master.saveCustomer(c.id(), new MasterService.CustomerInput(c.customerNo(), c.name(), c.tin(), c.address(), c.email(), c.phone(),
                c.customerType(), true, text)));
    }

    /** A finalized bill with the narrative above; with {@code revision}, its wording revised once with that reason. Returns the bill's ID. */
    public UUID revisedBill(long officer, String customerNo, UUID office, LocalDate date, String particulars, String revision) {
        var bills = ctx.getBean(BillService.class);
        var customer = Actors.as(officer, () -> ctx.getBean(MasterService.class).customers(customerNo)).stream().filter(x -> x.customerNo().equals(customerNo))
                .findFirst().orElseThrow().id();
        var draft = Actors.as(officer, () -> bills.create(new BillService.BillInput(customer, "OPERATING", office, date, date.plusDays(30), particulars,
                List.of(new BillService.LineInput("ITEM", "PRINCIPAL", "RENT", "Function hall, 1 day (demo)", BigDecimal.ONE, new BigDecimal("25000.00"), null, null)),
                null, null, null, NARRATIVE, null, null)));
        var b = Actors.as(officer, () -> bills.finalizeBill(draft.id()));
        if (revision != null) {
            Actors.as(officer, () -> bills.revise(b.id(), particulars + ", 60 participants", NARRATIVE.replace("60 participants", "65 participants"),
                    b.collectionInstructions(), revision));
        }
        return b.id();
    }
}
