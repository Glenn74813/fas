package ph.gov.pcso.fas.shared.reporting;

import java.util.Collection;
import java.util.Map;
import java.util.Set;

/**
 * Names the parties of subsidiary ledgers for the printed books (GAM Appendix 6, "Account of" and "Office/Address"):
 * the module that keeps a party (a supplier, an agent, an employee, a customer …) gives its name and address for the
 * reference written on journal lines ({@code subledger_ref}). A reference no module knows prints as it is.
 */
public interface SubledgerParties {

    /** A party: registered name and address (either may be empty). */
    record Party(String name, String address) {
    }

    /** The subledger types this module names, e.g. {@code SUPPLIER}. */
    Set<String> subledgerTypes();

    /** The parties of these references of a type; references not found are left out. */
    Map<String, Party> parties(String subledgerType, Collection<String> refs);
}
