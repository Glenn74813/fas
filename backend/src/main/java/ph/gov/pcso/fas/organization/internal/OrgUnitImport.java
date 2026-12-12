package ph.gov.pcso.fas.organization.internal;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.imports.ImportType;

/**
 * Bulk creation of org units (e.g. the branch and satellite offices of TOR 29.6) through the standard import
 * pipeline. A parent may be an existing unit or one created by an earlier row of the same file.
 */
@Component
class OrgUnitImport implements ImportType {

    private final OrgService org;
    private final JdbcClient jdbc;

    OrgUnitImport(OrgService org, JdbcClient jdbc) {
        this.org = org;
        this.jdbc = jdbc;
    }

    /** Units created by the upload (their first version's reason names it). */
    @Override
    public Optional<Reconciliation> reconcile(String jobId) {
        return Optional.of(new Reconciliation(jdbc.sql("SELECT COUNT(DISTINCT org_unit_id) FROM org.org_unit_version WHERE change_reason LIKE :r")
                .param("r", "%(import " + jobId + ")").query(Long.class).single(), null));
    }

    @Override
    public String code() {
        return "ORG_UNITS";
    }

    @Override
    public String name() {
        return "Organization units";
    }

    @Override
    public String requiredPermission() {
        return OrgService.MANAGE;
    }

    @Override
    public List<Column> columns() {
        return List.of(
                new Column("code", true, ColumnType.CODE, 30, "Permanent unit code, e.g. a branch code"),
                new Column("name", true, ColumnType.TEXT, 200, "Unit name"),
                new Column("unit_type", true, ColumnType.CODE, 30, "HEAD_OFFICE, SECTOR, DEPARTMENT, DIVISION, UNIT, AREA, REGION, BRANCH or SATELLITE_OFFICE"),
                new Column("parent_code", false, ColumnType.CODE, 30, "Code of the parent unit (existing, or an earlier row); empty for top level"),
                new Column("effective_from", true, ColumnType.DATE, 10, "Date the unit exists from (yyyy-mm-dd)"),
                new Column("reason", true, ColumnType.TEXT, 500, "Reason or authority, e.g. board resolution number"));
    }

    @Override
    public List<String> validate(Map<String, String> row, ValidationContext ctx) {
        var errors = new ArrayList<String>();
        if (!org.unitTypeExists(row.get("unit_type"))) {
            errors.add("Unknown unit_type " + row.get("unit_type"));
        }
        var parent = row.get("parent_code");
        if (!parent.isEmpty()) {
            var from = LocalDate.parse(row.get("effective_from"));
            if (parent.equals(row.get("code"))) {
                errors.add("A unit cannot be its own parent");
            } else if (!ctx.earlierKeys().contains(parent) && !org.existsOn(parent, from)) {
                errors.add("parent_code " + parent + " does not exist on " + from + " and is not an earlier row");
            }
        }
        return errors;
    }

    @Override
    public String duplicateKey(Map<String, String> row) {
        return row.get("code");
    }

    @Override
    public boolean alreadyCommitted(String code) {
        return org.publicIdByCode(code).isPresent();
    }

    @Override
    public void commit(List<Map<String, String>> rows, CommitContext ctx) {
        for (var row : rows) {
            var parent = row.get("parent_code");
            var parentId = parent.isEmpty() ? null
                    : org.publicIdByCode(parent).orElseThrow(() -> new IllegalStateException("Parent " + parent + " vanished"));
            org.createUnchecked(new OrgService.NewUnit(row.get("code"), row.get("name"), row.get("unit_type"), parentId,
                    LocalDate.parse(row.get("effective_from")), row.get("reason") + " (import " + ctx.jobId() + ")"),
                    "ORG_UNIT_IMPORTED");
        }
    }
}
