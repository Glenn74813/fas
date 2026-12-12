package ph.gov.pcso.fas.shared.security;

import java.util.List;

/** Whether a permission code exists, so configuration (e.g. workflow steps) cannot name a permission nobody can hold. */
public interface PermissionCatalog {

    boolean exists(String permissionCode);

    /** Every permission with the module it belongs to and what it allows in plain words, for choosing one from a list. */
    List<Entry> all();

    record Entry(String code, String module, String description) {
    }

    /** Names of the active roles that hold the permission (e.g. who may propose or approve a setting), by name. */
    default List<String> rolesHolding(String permissionCode) {
        return List.of();
    }
}
