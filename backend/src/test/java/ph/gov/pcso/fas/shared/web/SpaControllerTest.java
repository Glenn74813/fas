package ph.gov.pcso.fas.shared.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.web.servlet.MockMvc;

/** Which paths the packed SPA answers: browser routes yes; API, sign-in, docs and files no. Security is tested elsewhere. */
@WebMvcTest(controllers = SpaController.class)
@AutoConfigureMockMvc(addFilters = false)
class SpaControllerTest {

    @Autowired
    MockMvc mvc;

    @Test
    void browserRoutesGetTheApp() throws Exception {
        for (var path : new String[] {"/billing", "/payables", "/inventory/anything", "/property/x/y"}) {
            mvc.perform(get(path)).andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
        }
    }

    @Test
    void apiSignInDocsAndFilesAreNotForwarded() throws Exception {
        for (var path : new String[] {"/api/v1/nothing", "/oauth2/authorization/entra", "/login/oauth2/code/entra", "/actuator/health", "/v3/api-docs",
                "/assets/index-abc.js", "/favicon.svg"}) {
            mvc.perform(get(path)).andExpect(forwardedUrl(null));
        }
    }
}
