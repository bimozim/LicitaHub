package br.com.licitahub.procurement;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class PncpApiClientTest {
    @Test
    void queriesTheOfficialOpenProposalsEndpointAndParameters() {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var client = new PncpApiClient(builder, RestClient.builder());
        server.expect(requestTo("https://pncp.gov.br/api/consulta/v1/contratacoes/proposta?dataFinal=20261205&codigoModalidadeContratacao=6&pagina=1&tamanhoPagina=500&uf=MS"))
                .andRespond(withSuccess("{\"data\":[{\"numeroControlePNCP\":\"82951245000169-1-000026/2026\"}],\"totalRegistros\":1}", MediaType.APPLICATION_JSON));

        var result = client.proposals("20261205", 6, "MS", 1, 500);

        assertEquals("82951245000169-1-000026/2026", result.path("data").path(0).path("numeroControlePNCP").asText());
        server.verify();
    }

    @Test
    void retriesTransientServerFailuresWithABoundedAttemptCount() {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var client = new PncpApiClient(builder, RestClient.builder());
        String url = "https://pncp.gov.br/api/consulta/v1/contratacoes/proposta?dataFinal=20261205&codigoModalidadeContratacao=6&pagina=1&tamanhoPagina=500";
        server.expect(requestTo(url)).andRespond(withServerError());
        server.expect(requestTo(url)).andRespond(withSuccess("{\"data\":[]}", MediaType.APPLICATION_JSON));

        assertTrue(client.proposals("20261205", 6, null, 1, 500).path("data").isArray());
        server.verify();
    }

    @Test
    void doesNotTreatAnUndocumentedNotFoundAsAnEmptySuccessfulProposalPage() {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var client = new PncpApiClient(builder, RestClient.builder());
        server.expect(requestTo("https://pncp.gov.br/api/consulta/v1/contratacoes/proposta?dataFinal=20261205&codigoModalidadeContratacao=6&pagina=1&tamanhoPagina=500"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> client.proposals("20261205", 6, null, 1, 500))
                .isInstanceOf(PncpUnavailableException.class)
                .extracting(failure -> ((PncpUnavailableException) failure).retryable()).isEqualTo(false);
        server.verify();
    }
}
