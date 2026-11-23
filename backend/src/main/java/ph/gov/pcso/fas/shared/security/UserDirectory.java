package ph.gov.pcso.fas.shared.security;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Read-only user lookups for modules that sit below identity in the dependency graph (workflow, notifications,
 * documents). Implemented by the identity module.
 */
public interface UserDirectory {

    /** Contact details are personal data (RA 10173): use them only to deliver what the user needs to receive. */
    record UserRef(long id, UUID publicId, String displayName, String email, String mobileNumber, boolean active) {
    }

    Optional<UserRef> find(long userId);

    Optional<UserRef> findByPublicId(UUID publicId);

    /** The one active user with exactly this sign-in name (Entra UPN), ignoring case; no partial matches, and empty if ambiguous. */
    Optional<UserRef> findByUpn(String upn);

    /** Active users who hold {@code permission} for {@code scope} today (e.g. everyone who can act on a task). */
    List<UserRef> holders(String permission, AccessGuard.Scope scope);
}
