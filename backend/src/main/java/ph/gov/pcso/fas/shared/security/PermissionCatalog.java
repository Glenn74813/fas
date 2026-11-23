package ph.gov.pcso.fas.shared.security;

/** Whether a permission code exists, so configuration (e.g. workflow steps) cannot name a permission nobody can hold. */
public interface PermissionCatalog {

    boolean exists(String permissionCode);
}
