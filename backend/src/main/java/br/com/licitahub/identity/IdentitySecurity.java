package br.com.licitahub.identity;

import br.com.licitahub.web.ApiProblems;
import tools.jackson.databind.json.JsonMapper;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.header.writers.StaticHeadersWriter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

@Configuration(proxyBeanMethods = false)
@org.springframework.scheduling.annotation.EnableScheduling
class IdentitySecurity {

    @Bean
    SecurityFilterChain applicationSecurity(HttpSecurity http, Environment environment, JsonMapper json) {
        var csrfCookies = org.springframework.security.web.csrf.CookieCsrfTokenRepository.withHttpOnlyFalse();
        if (environment.matchesProfiles("prod")) {
            csrfCookies.setCookieCustomizer(cookie -> cookie.secure(true).sameSite("Lax"));
        }
        return http
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(csrf -> csrf.spa().csrfTokenRepository(csrfCookies))
                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp.policyDirectives(
                                "default-src 'none'; base-uri 'none'; object-src 'none'; frame-ancestors 'none'; form-action 'self'"))
                        .httpStrictTransportSecurity(hsts -> hsts.maxAgeInSeconds(31_536_000).includeSubDomains(false))
                        .referrerPolicy(referrer -> referrer.policy(
                                ReferrerPolicyHeaderWriter.ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
                        .addHeaderWriter(new StaticHeadersWriter("Permissions-Policy",
                                "camera=(), microphone=(), geolocation=(), payment=()"))
                        .addHeaderWriter(new StaticHeadersWriter("Cache-Control", "no-store")))
                .logout(logout -> logout.disable())
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/api/v1/status",
                                "/api/v1/auth/csrf").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/registration",
                                "/api/v1/auth/email-verification-resends",
                                "/api/v1/auth/email-verifications/claim",
                                "/api/v1/auth/email-verifications", "/api/v1/auth/login",
                                "/api/v1/auth/refresh", "/api/v1/auth/logout",
                                "/api/v1/auth/password-resets", "/api/v1/auth/password-resets/resend",
                                "/api/v1/auth/password-resets/otp/verify",
                                "/api/v1/auth/password-resets/confirm").permitAll()
                        .requestMatchers("/api/v1/auth/me", "/api/v1/auth/sessions", "/api/v1/auth/sessions/*", "/api/v1/auth/password-change").authenticated()
                        .requestMatchers("/api/v1/admin/**", "/api/v1/businesses/**", "/api/v1/business-invitations/**",
                                "/api/v1/workspaces/**", "/api/v1/procurements/**").authenticated()
                        .anyRequest().denyAll())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, error) -> {
                            if (request.getServletPath().startsWith("/actuator")
                                    || request.getRequestURI().startsWith("/actuator")) {
                                ApiProblems.write(json, response, 404);
                            } else {
                                response.setHeader("WWW-Authenticate", "Bearer");
                                ApiProblems.write(json, response, 401);
                            }
                        })
                        .accessDeniedHandler((request, response, error) ->
                                ApiProblems.write(json, response, request.getRequestURI().startsWith("/actuator") ? 404 : 403)))
                .oauth2ResourceServer(server -> server.jwt(jwt -> {}).authenticationEntryPoint(
                        (request, response, error) -> {
                            response.setHeader("WWW-Authenticate", "Bearer");
                            ApiProblems.write(json, response, 401);
                        }))
                .build();
    }

    @Bean
    Clock identityClock() {
        return Clock.systemUTC();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new Argon2PasswordEncoder(16, 32, 1, 19 * 1024, 2);
    }

    @Bean
    RSAKey signingKey(Environment environment,
            @Value("${licitahub.auth.private-key}") String privateFile,
            @Value("${licitahub.auth.public-key}") String publicFile) throws Exception {
        RSAPublicKey publicKey;
        RSAPrivateKey privateKey;
        if (privateFile.isBlank() && publicFile.isBlank()
                && environment.acceptsProfiles(Profiles.of("(dev | test) & !prod"))) {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            var pair = generator.generateKeyPair();
            publicKey = (RSAPublicKey) pair.getPublic();
            privateKey = (RSAPrivateKey) pair.getPrivate();
        } else {
            if (privateFile.isBlank() || publicFile.isBlank()) {
                throw new IllegalStateException("Configure both RSA key files for this environment");
            }
            publicKey = readPublicKey(publicFile);
            privateKey = (RSAPrivateKey) KeyFactory.getInstance("RSA").generatePrivate(
                    new PKCS8EncodedKeySpec(readPem(privateFile, "PRIVATE KEY")));
        }
        if (!publicKey.getModulus().equals(privateKey.getModulus()) || publicKey.getModulus().bitLength() < 2048) {
            throw new IllegalStateException("Invalid RSA signing key pair");
        }
        return publicJwk(publicKey).privateKey(privateKey).build();
    }

    @Bean
    JwtEncoder jwtEncoder(RSAKey signing) {
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(signing)));
    }

    @Bean
    JwtDecoder jwtDecoder(RSAKey signing, Clock clock, @Value("${licitahub.auth.issuer}") String issuer,
            @Value("${licitahub.auth.previous-public-key}") String previousFile) throws Exception {
        List<com.nimbusds.jose.jwk.JWK> keys = new ArrayList<>();
        keys.add(signing.toPublicJWK());
        if (!previousFile.isBlank()) {
            keys.add(publicJwk(readPublicKey(previousFile)).build());
        }
        var processor = new DefaultJWTProcessor<com.nimbusds.jose.proc.SecurityContext>();
        processor.setJWSTypeVerifier((type, context) -> {
            if (type == null || !"licitahub-access+jwt".equals(type.toString())) {
                throw new com.nimbusds.jose.proc.BadJOSEException("Unexpected token type");
            }
        });
        processor.setJWSKeySelector(new JWSVerificationKeySelector<>(JWSAlgorithm.RS256,
                new ImmutableJWKSet<>(new JWKSet(keys))));
        processor.setJWTClaimsSetVerifier((claims, context) -> {});
        var decoder = new NimbusJwtDecoder(processor);
        var time = new JwtTimestampValidator(Duration.ofSeconds(30));
        time.setClock(clock);
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(time, new JwtIssuerValidator(issuer),
                new JwtClaimValidator<List<String>>("aud", audience -> audience != null && audience.contains("licitahub-api")),
                new JwtClaimValidator<String>("sub", IdentitySecurity::isUuid),
                new JwtClaimValidator<String>("sid", IdentitySecurity::isUuid),
                new JwtClaimValidator<String>("jti", IdentitySecurity::isUuid),
                new JwtClaimValidator<java.time.Instant>("iat", value -> value != null && !value.isAfter(clock.instant().plusSeconds(30))),
                new JwtClaimValidator<java.time.Instant>("exp", value -> value != null)));
        return decoder;
    }

    private static boolean isUuid(String value) {
        return value != null && value.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    }

    private static RSAKey.Builder publicJwk(RSAPublicKey key) throws Exception {
        var jwk = new RSAKey.Builder(key).build();
        return new RSAKey.Builder(key).keyID(jwk.computeThumbprint().toString()).algorithm(JWSAlgorithm.RS256);
    }

    private static RSAPublicKey readPublicKey(String file) throws Exception {
        return (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(
                new X509EncodedKeySpec(readPem(file, "PUBLIC KEY")));
    }

    private static byte[] readPem(String file, String type) throws java.io.IOException {
        String pem = Files.readString(Path.of(file));
        return Base64.getDecoder().decode(pem.replace("-----BEGIN " + type + "-----", "")
                .replace("-----END " + type + "-----", "").replaceAll("\\s", ""));
    }
}
