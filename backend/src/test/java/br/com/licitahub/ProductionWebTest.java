package br.com.licitahub;

import br.com.licitahub.status.StatusController;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.core.env.Environment;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureMockMvc(addFilters = false)
@WebMvcTest(StatusController.class)
@ActiveProfiles("prod")
class ProductionWebTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private Environment environment;

    @Test
    void hidesDevelopmentStatusRoute() throws Exception {
        mvc.perform(get("/api/v1/status")).andExpect(status().isNotFound());
    }

    @Test
    void requiresCleanDocumentScanInProductionProfile() {
        org.assertj.core.api.Assertions.assertThat(environment.getProperty("licitahub.documents.require-clean-scan", Boolean.class))
                .isTrue();
    }
}
