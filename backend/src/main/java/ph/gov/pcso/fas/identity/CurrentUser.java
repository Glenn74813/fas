package ph.gov.pcso.fas.identity;

import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.Errors;

/** The signed-in FAS user for the current request, as resolved from the Entra ID object ID. */
@Component
public class CurrentUser {

    /** Internal user ID of the caller; fails with 403 if the request is not from a resolved, active user. */
    public long requireId() {
        var id = RequestContext.current().actorUserId();
        if (id == null) {
            throw new Errors.Forbidden("authenticated FAS user");
        }
        return id;
    }
}
