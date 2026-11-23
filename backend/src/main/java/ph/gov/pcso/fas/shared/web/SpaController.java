package ph.gov.pcso.fas.shared.web;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Serves the single-page application packed into the backend ({@code -Pspa} build): browser routes such as
 * {@code /billing} are forwarded to {@code index.html}, and the React router takes over. API, sign-in, actuator and
 * API-documentation paths, and anything with a file extension (the hashed assets), are never forwarded. Signing in is
 * still required: the security filter runs before this controller.
 */
@Controller
class SpaController {

    private static final String ROUTE = "^(?!api$|oauth2$|login$|logout$|actuator$|v3$|swagger-ui$|error$|dev-login$|assets$)[^.]+";
    private static final String SEGMENT = "[^.]+";

    @GetMapping({"/{a:" + ROUTE + "}", "/{a:" + ROUTE + "}/{b:" + SEGMENT + "}", "/{a:" + ROUTE + "}/{b:" + SEGMENT + "}/{c:" + SEGMENT + "}"})
    String route() {
        return "forward:/index.html";
    }
}
