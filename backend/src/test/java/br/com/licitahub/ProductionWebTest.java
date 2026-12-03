package br.com.licitahub;

import br.com.licitahub.status.StatusController;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(StatusController.class)
@ActiveProfiles("prod")
class ProductionWebTest {

    @Autowired
    private MockMvc mvc;

    @Test
    void hidesDevelopmentStatusRoute() throws Exception {
        mvc.perform(get("/api/v1/status")).andExpect(status().isNotFound());
    }
}
