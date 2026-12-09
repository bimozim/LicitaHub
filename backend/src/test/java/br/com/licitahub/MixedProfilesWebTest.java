package br.com.licitahub;

import br.com.licitahub.status.StatusController;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class MixedProfilesWebTest {

    @Nested
    @AutoConfigureMockMvc(addFilters = false)
    @WebMvcTest(StatusController.class)
    @ActiveProfiles({"prod", "dev"})
    class ProductionAndDevelopment {

        @Autowired
        private MockMvc mvc;

        @Test
        void excludesStatusRoute() throws Exception {
            mvc.perform(get("/api/v1/status")).andExpect(status().isNotFound());
        }
    }

    @Nested
    @AutoConfigureMockMvc(addFilters = false)
    @WebMvcTest(StatusController.class)
    @ActiveProfiles({"test", "prod"})
    class ProductionAndTest {

        @Autowired
        private MockMvc mvc;

        @Test
        void excludesStatusRoute() throws Exception {
            mvc.perform(get("/api/v1/status")).andExpect(status().isNotFound());
        }
    }
}
