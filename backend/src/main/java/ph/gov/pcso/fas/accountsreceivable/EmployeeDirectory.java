package ph.gov.pcso.fas.accountsreceivable;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Lookups on the employee master (kept with employee receivables, TOR 25.4) for other modules, e.g. property accountability. */
public interface EmployeeDirectory {

    /** {@code employmentType}: PLANTILLA, CONTRACT_OF_SERVICE or JOB_ORDER. */
    record EmployeeRef(long id, UUID publicId, String employeeNo, String name, long orgUnitId, String position, boolean active, String employmentType) {

        /** Not a plantilla employee, so not a regular accountable officer (COA Circular 2022-004). */
        public boolean contractual() {
            return !"PLANTILLA".equals(employmentType);
        }
    }

    Optional<EmployeeRef> find(UUID publicId);

    Optional<EmployeeRef> findById(long id);

    /** The employee record linked to a FAS sign-in, for self-service (TOR 22.3.3). */
    Optional<EmployeeRef> findByUser(long userId);

    /** Active employees, by employee number. */
    List<EmployeeRef> active();
}
