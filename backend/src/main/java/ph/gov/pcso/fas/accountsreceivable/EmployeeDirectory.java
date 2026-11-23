package ph.gov.pcso.fas.accountsreceivable;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Lookups on the employee master (kept with employee receivables, TOR 25.4) for other modules, e.g. property accountability. */
public interface EmployeeDirectory {

    record EmployeeRef(long id, UUID publicId, String employeeNo, String name, long orgUnitId, String position, boolean active) {
    }

    Optional<EmployeeRef> find(UUID publicId);

    Optional<EmployeeRef> findById(long id);

    /** The employee record linked to a FAS sign-in, for self-service (TOR 22.3.3). */
    Optional<EmployeeRef> findByUser(long userId);

    /** Active employees, by employee number. */
    List<EmployeeRef> active();
}
