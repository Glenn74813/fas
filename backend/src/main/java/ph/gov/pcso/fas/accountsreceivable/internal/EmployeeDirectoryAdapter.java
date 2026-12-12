package ph.gov.pcso.fas.accountsreceivable.internal;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accountsreceivable.EmployeeDirectory;

@Component
class EmployeeDirectoryAdapter implements EmployeeDirectory {

    private final EmployeeRepository employees;

    EmployeeDirectoryAdapter(EmployeeRepository employees) {
        this.employees = employees;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<EmployeeRef> find(UUID publicId) {
        return employees.findByPublicId(publicId).map(EmployeeDirectoryAdapter::ref);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<EmployeeRef> findById(long id) {
        return employees.findById(id).map(EmployeeDirectoryAdapter::ref);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<EmployeeRef> findByUser(long userId) {
        return employees.findByFasUserId(userId).map(EmployeeDirectoryAdapter::ref);
    }

    @Override
    @Transactional(readOnly = true)
    public List<EmployeeRef> active() {
        return employees.findAllByOrderByEmployeeNoAsc().stream().filter(Employee::active).map(EmployeeDirectoryAdapter::ref).toList();
    }

    private static EmployeeRef ref(Employee e) {
        return new EmployeeRef(e.getId(), e.getPublicId(), e.getEmployeeNo(), e.getName(), e.getOrgUnitId(), e.getPosition(), e.active(), e.getEmploymentType());
    }
}
