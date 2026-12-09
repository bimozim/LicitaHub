package br.com.licitahub.identity;

import br.com.licitahub.web.ApiProblems;
import tools.jackson.databind.json.JsonMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
class IdentityRequestContext extends OncePerRequestFilter {
    private final String origin;
    private final JsonMapper json;

    IdentityRequestContext(@Value("${licitahub.auth.frontend-origin}") String origin, JsonMapper json) {
        this.origin = origin;
        this.json = json;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith(request.getContextPath() + "/api/v1/auth/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        String correlation = UUID.randomUUID().toString();
        response.setHeader("X-Request-ID", correlation);
        String caller = request.getHeader("Origin");
        if (caller != null && !origin.equals(caller)
                && ("POST".equals(request.getMethod()) || "DELETE".equals(request.getMethod()))) {
            ApiProblems.write(json, response, 403);
            return;
        }
        try (var context = MDC.putCloseable("identityCorrelation", correlation)) {
            chain.doFilter(request, response);
        }
    }
}
