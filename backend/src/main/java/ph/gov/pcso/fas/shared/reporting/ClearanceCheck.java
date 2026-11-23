package ph.gov.pcso.fas.shared.reporting;

import java.math.BigDecimal;
import java.util.List;

/**
 * What an officer or employee still answers for in one module, for the clearance of an outgoing accountable officer
 * (PD 1445 s.101; GAM Vol. I ch. 6 and 10): unliquidated cash advances, property issued to them, a petty cash fund they
 * keep, collections not yet deposited. An officer is cleared when no module lists anything.
 */
public interface ClearanceCheck {

    /** One open accountability: what it is, its document and amount. */
    record Item(String area, String what, String reference, BigDecimal amount) {
    }

    /** The open accountabilities of an employee ({@code ar.employee}), and of their FAS user account if they have one. */
    List<Item> open(long employeeId, Long fasUserId);
}
