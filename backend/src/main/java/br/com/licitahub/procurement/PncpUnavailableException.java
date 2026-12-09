package br.com.licitahub.procurement;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class PncpUnavailableException extends ResponseStatusException {
    private final boolean retryable;
    private PncpUnavailableException(String reason, boolean retryable) {
        super(HttpStatus.SERVICE_UNAVAILABLE, reason);
        this.retryable = retryable;
    }
    boolean retryable() { return retryable; }
    static PncpUnavailableException unavailable() { return new PncpUnavailableException("Public procurement source is temporarily unavailable", true); }
    static PncpUnavailableException invalidResponse() { return new PncpUnavailableException("Public procurement source returned an invalid response", false); }
}
