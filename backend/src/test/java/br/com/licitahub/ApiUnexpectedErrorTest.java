package br.com.licitahub;

import br.com.licitahub.status.StatusController;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureMockMvc(addFilters = false)
@WebMvcTest(StatusController.class)
@ActiveProfiles("test")
class ApiUnexpectedErrorTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private StatusController controller;

    @Test
    void redactsUnexpectedExceptionFromHttpResponse() throws Exception {
        when(controller.getStatus()).thenThrow(new IllegalStateException("internal-test-marker"));

        mvc.perform(get("/api/v1/status"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.detail").value("O serviço encontrou um erro interno."))
                .andExpect(content().string(not(containsString("internal-test-marker"))))
                .andExpect(jsonPath("$.trace").doesNotExist());
    }
}
