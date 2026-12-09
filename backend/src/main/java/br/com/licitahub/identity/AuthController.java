package br.com.licitahub.identity;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.core.env.Environment;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@RestController
@RequestMapping(value = "/api/v1/auth", produces = MediaType.APPLICATION_JSON_VALUE)
class AuthController {
    private static final int MIN_NEW_PASSWORD_LENGTH = 8;
    private static final int MAX_PASSWORD_LENGTH = 128;
    private static final String COOKIE = "licitahub_refresh";
    private static final String REGISTRATION_COOKIE = "licitahub_registration";
    private static final String PATH = "/api/v1/auth";

    record EmailInput(@NotBlank @Email @Size(max = 254) String email) {
    }

    record RegistrationInput(@NotBlank @Email @Size(max = 254) String email,
                             @NotBlank @Size(min = MIN_NEW_PASSWORD_LENGTH, max = MAX_PASSWORD_LENGTH) String password,
                             @NotBlank @Size(min = MIN_NEW_PASSWORD_LENGTH, max = MAX_PASSWORD_LENGTH) String passwordConfirmation) {
    }

    record LoginInput(@NotBlank @Email @Size(max = 254) String email,
                      @NotBlank @Size(max = MAX_PASSWORD_LENGTH) String password) {
    }

    record VerificationInput(@NotBlank @Size(max = 43) String token) {
    }

    record ResetInput(@NotBlank @Size(max = 43) String token,
                      @NotBlank @Size(min = MIN_NEW_PASSWORD_LENGTH, max = MAX_PASSWORD_LENGTH) String newPassword,
                      @NotBlank @Size(min = MIN_NEW_PASSWORD_LENGTH, max = MAX_PASSWORD_LENGTH) String passwordConfirmation) {
    }

    record RecoveryCodeInput(@NotBlank @Email @Size(max = 254) String email,
                             @NotBlank @Pattern(regexp = "[0-9]{4}") String code) {
    }

    record PasswordResetInput(@NotBlank @Size(max = 43) String authorization,
                              @NotBlank @Size(min = MIN_NEW_PASSWORD_LENGTH, max = MAX_PASSWORD_LENGTH) String newPassword,
                              @NotBlank @Size(min = MIN_NEW_PASSWORD_LENGTH, max = MAX_PASSWORD_LENGTH) String passwordConfirmation) {
    }

    record ResetAuthorization(String authorization) {
    }

    record ChangeInput(@NotBlank @Size(max = MAX_PASSWORD_LENGTH) String currentPassword,
                       @NotBlank @Size(min = MIN_NEW_PASSWORD_LENGTH, max = MAX_PASSWORD_LENGTH) String newPassword) {
    }

    record Access(String accessToken, String tokenType, long expiresIn, UUID sessionId) {
    }

    private final AccountService accounts;
    private final PasswordRecoveryService recovery;
    private final SessionService sessions;
    private final AuthRateLimiter limiter;
    private final Clock clock;
    private final boolean secureCookie;

    AuthController(AccountService accounts, PasswordRecoveryService recovery,
            SessionService sessions, AuthRateLimiter limiter, Clock clock, Environment environment) {
        this.accounts = accounts;
        this.recovery = recovery;
        this.sessions = sessions;
        this.limiter = limiter;
        this.clock = clock;
        this.secureCookie = !environment.matchesProfiles("(dev | test) & !prod");
    }

    @GetMapping("/csrf")
    ResponseEntity<Void> csrf(CsrfToken token) {
        token.getToken();
        return empty(HttpStatus.NO_CONTENT);
    }

    @PostMapping("/registration")
    ResponseEntity<Void> registration(@Valid @RequestBody RegistrationInput input, HttpServletRequest request) {
        String email = canonical(input.email());
        limit("registration", request, email, 15, 3);
        if (!input.password().equals(input.passwordConfirmation())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        var registration = accounts.register(email, input.password());
        if (!registration.created()) {
            return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
                    .header(HttpHeaders.RETRY_AFTER, "60")
                    .header(HttpHeaders.SET_COOKIE, registrationCookie(OpaqueTokens.generate(), Duration.ofHours(24)))
                    .build();
        }
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.RETRY_AFTER, "60")
                .header(HttpHeaders.SET_COOKIE, registrationCookie(registration.browserProof(), Duration.ofHours(24)))
                .build();
    }

    @PostMapping("/email-verification-resends")
    ResponseEntity<Void> resendVerification(@Valid @RequestBody EmailInput input, HttpServletRequest request) {
        String email = canonical(input.email());
        limit("verification-resend", request, email, 15, 3);
        accounts.request(email, AccountService.Purpose.EMAIL_VERIFICATION);
        return acceptedWithCooldown();
    }

    @PostMapping("/email-verifications")
    ResponseEntity<Void> verify(@Valid @RequestBody VerificationInput input,
            @CookieValue(name = REGISTRATION_COOKIE, required = false) String browserProof,
            HttpServletRequest request) {
        limit("verify", request, null, 15, 0);
        if (!accounts.complete(input.token(), browserProof)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return emptyWithCookie(HttpStatus.NO_CONTENT, registrationCookie("", Duration.ZERO));
    }

    @PostMapping("/email-verifications/claim")
    ResponseEntity<Void> claimPending(@Valid @RequestBody ResetInput input, HttpServletRequest request) {
        limit("verification-claim", request, null, 15, 0);
        if (!input.newPassword().equals(input.passwordConfirmation())
                || !accounts.claimPending(input.token(), input.newPassword())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return emptyWithCookie(HttpStatus.NO_CONTENT, registrationCookie("", Duration.ZERO));
    }

    @PostMapping("/login")
    ResponseEntity<Access> login(@Valid @RequestBody LoginInput input, HttpServletRequest request) {
        String email = canonical(input.email());
        limit("login", request, email, 20, 5);
        return tokens(sessions.login(email, input.password())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED)));
    }

    @PostMapping("/refresh")
    ResponseEntity<Access> refresh(@CookieValue(name = COOKIE, required = false) String token,
            @RequestHeader(name = "X-Session-ID", required = false) UUID expectedSession,
            HttpServletRequest request) {
        limit("refresh", request, null, 120, 0);
        return tokens(sessions.refresh(token, expectedSession)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED)));
    }

    @PostMapping("/logout")
    ResponseEntity<Void> logout(@CookieValue(name = COOKIE, required = false) String token,
            @RequestHeader(name = "X-Session-ID", required = false) UUID expectedSession) {
        return sessions.logout(token, expectedSession) ? clearCookie() : empty(HttpStatus.NO_CONTENT);
    }

    @GetMapping("/me")
    ResponseEntity<AccountService.Profile> me(@AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
                accounts.profile(SessionService.Identity.from(jwt).userId()));
    }

    @GetMapping("/sessions")
    ResponseEntity<List<SessionService.SessionView>> list(@AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(sessions.sessions(SessionService.Identity.from(jwt)));
    }

    @DeleteMapping("/sessions/{id}")
    ResponseEntity<Void> revoke(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        var identity = SessionService.Identity.from(jwt);
        sessions.revoke(identity, id);
        return empty(HttpStatus.NO_CONTENT);
    }

    @PostMapping("/password-resets")
    ResponseEntity<Void> requestReset(@Valid @RequestBody EmailInput input, HttpServletRequest request) {
        String email = canonical(input.email());
        recovery.request(email, request.getRemoteAddr());
        return acceptedWithCooldown();
    }

    @PostMapping("/password-resets/resend")
    ResponseEntity<Void> resendResetCode(@Valid @RequestBody EmailInput input, HttpServletRequest request) {
        String email = canonical(input.email());
        recovery.request(email, request.getRemoteAddr());
        return acceptedWithCooldown();
    }

    @PostMapping("/password-resets/otp/verify")
    ResponseEntity<ResetAuthorization> verifyResetCode(@Valid @RequestBody RecoveryCodeInput input,
            HttpServletRequest request) {
        String email = canonical(input.email());
        String authorization = recovery.verify(email, input.code(), request.getRemoteAddr())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new ResetAuthorization(authorization));
    }

    @PostMapping("/password-resets/confirm")
    ResponseEntity<Void> reset(@Valid @RequestBody PasswordResetInput input, HttpServletRequest request) {
        limit("confirm-reset", request, null, 15, 0);
        if (!input.newPassword().equals(input.passwordConfirmation())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        if (!recovery.reset(input.authorization(), input.newPassword())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return empty(HttpStatus.NO_CONTENT);
    }

    @PostMapping("/password-change")
    ResponseEntity<Void> change(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ChangeInput input,
            HttpServletRequest request) {
        var identity = SessionService.Identity.from(jwt);
        limit("change", request, identity.userId().toString(), 15, 5);
        if (!sessions.changePassword(identity, input.currentPassword(), input.newPassword())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return empty(HttpStatus.NO_CONTENT);
    }

    private void limit(String action, HttpServletRequest request, String identity, int originLimit, int identityLimit) {
        if (!limiter.allow(action, request.getRemoteAddr(), identity, originLimit, identityLimit)) {
            var headers = new HttpHeaders();
            headers.set(HttpHeaders.RETRY_AFTER, "60");
            throw new org.springframework.web.ErrorResponseException(HttpStatus.TOO_MANY_REQUESTS) {
                @Override
                public HttpHeaders getHeaders() {
                    return headers;
                }
            };
        }
    }

    private static String canonical(String email) {
        int domain = email.lastIndexOf('@') + 1;
        return email.substring(0, domain) + email.substring(domain).toLowerCase(Locale.ROOT);
    }

    private ResponseEntity<Access> tokens(SessionService.Issued issued) {
        Duration remaining = Duration.between(clock.instant(), issued.expiresAt());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, cookie(issued.refreshToken(), remaining))
                .body(new Access(issued.accessToken(), "Bearer", SessionService.ACCESS_LIFETIME.toSeconds(), issued.sessionId()));
    }

    private ResponseEntity<Void> clearCookie() {
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO)).build();
    }

    private String cookie(String value, Duration age) {
        return ResponseCookie.from(COOKIE, value).httpOnly(true).secure(secureCookie)
                .sameSite("Lax").path(PATH).maxAge(age.isNegative() ? Duration.ZERO : age).build().toString();
    }

    private String registrationCookie(String value, Duration age) {
        return ResponseCookie.from(REGISTRATION_COOKIE, value).httpOnly(true).secure(secureCookie)
                .sameSite("Lax").path(PATH).maxAge(age).build().toString();
    }

    private static ResponseEntity<Void> empty(HttpStatus status) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).build();
    }

    private static ResponseEntity<Void> acceptedWithCooldown() {
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.RETRY_AFTER, "60").build();
    }

    private static ResponseEntity<Void> emptyWithCookie(HttpStatus status, String cookie) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, cookie).build();
    }
}
