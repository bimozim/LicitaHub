package br.com.licitahub.procurement;

import java.time.Duration;
import java.util.function.Supplier;

import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;

@Component
final class PncpApiClient {
    private static final String CONSULTA_BASE = "https://pncp.gov.br/api/consulta";
    private static final String INTEGRACAO_BASE = "https://pncp.gov.br/api/pncp";
    private static final int MAX_ATTEMPTS = 2;
    private final RestClient consulta;
    private final RestClient integracao;

    PncpApiClient() {
        var http = java.net.http.HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        var requests = new JdkClientHttpRequestFactory(http);
        requests.setReadTimeout(Duration.ofSeconds(45));
        this.consulta = RestClient.builder().baseUrl(CONSULTA_BASE).requestFactory(requests).build();
        this.integracao = RestClient.builder().baseUrl(INTEGRACAO_BASE).requestFactory(requests).build();
    }

    PncpApiClient(RestClient.Builder consultaBuilder, RestClient.Builder integracaoBuilder) {
        this.consulta = consultaBuilder.baseUrl(CONSULTA_BASE).build();
        this.integracao = integracaoBuilder.baseUrl(INTEGRACAO_BASE).build();
    }

    JsonNode proposals(String dateFinal, int modality, String uf, int page, int pageSize) {
        return retry(() -> consulta.get().uri(uri -> {
            var builder = uri.path("/v1/contratacoes/proposta")
                    .queryParam("dataFinal", dateFinal)
                    .queryParam("codigoModalidadeContratacao", modality)
                    .queryParam("pagina", page)
                    .queryParam("tamanhoPagina", pageSize);
            if (uf != null && !uf.isBlank()) builder.queryParam("uf", uf);
            return builder.build();
        }).retrieve().body(JsonNode.class), false);
    }

    JsonNode items(String cnpj, int year, int sequence) {
        return retry(() -> integracao.get().uri("/v1/orgaos/{cnpj}/compras/{year}/{sequence}/itens?pagina=1&tamanhoPagina=500",
                cnpj, year, sequence).retrieve().body(JsonNode.class));
    }

    JsonNode documents(String cnpj, int year, int sequence) {
        return retry(() -> integracao.get().uri("/v1/orgaos/{cnpj}/compras/{year}/{sequence}/arquivos",
                cnpj, year, sequence).retrieve().body(JsonNode.class));
    }

    private static <T> T retry(Supplier<T> request) {
        return retry(request, true);
    }

    private static <T> T retry(Supplier<T> request, boolean notFoundIsEmpty) {
        RestClientException last = null;
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            try {
                return request.get();
            } catch (RestClientResponseException failure) {
                if (failure.getStatusCode().value() == 404) {
                    if (notFoundIsEmpty) return null;
                    throw PncpUnavailableException.invalidResponse();
                }
                if (failure.getStatusCode().value() != 429 && failure.getStatusCode().value() < 500) {
                    throw PncpUnavailableException.invalidResponse();
                }
                last = failure;
            } catch (ResourceAccessException failure) {
                last = failure;
            } catch (RestClientException failure) {
                throw PncpUnavailableException.unavailable();
            }
            if (attempt + 1 < MAX_ATTEMPTS) {
                try { Thread.sleep(500L); }
                catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw PncpUnavailableException.unavailable();
                }
            }
        }
        if (last != null) throw PncpUnavailableException.unavailable();
        return null;
    }
}
