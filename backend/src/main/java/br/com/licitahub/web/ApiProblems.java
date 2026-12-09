package br.com.licitahub.web;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.Map;

public final class ApiProblems {
    private ApiProblems() {
    }

    static ProblemDetail forStatus(HttpStatusCode status) {
        String detail = status.is5xxServerError()
                ? "O serviço encontrou um erro interno."
                : "A solicitação não pôde ser atendida.";
        var problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(java.net.URI.create("about:blank"));
        return problem;
    }

    public static void write(JsonMapper json, HttpServletResponse response, int status) throws IOException {
        var problem = forStatus(HttpStatusCode.valueOf(status));
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setHeader("Cache-Control", "no-store");
        response.getWriter().write(json.writeValueAsString(Map.of(
                "type", problem.getType().toString(), "title", org.springframework.http.HttpStatus.valueOf(status).getReasonPhrase(),
                "status", problem.getStatus(), "detail", problem.getDetail())));
    }
}
