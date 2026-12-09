package br.com.licitahub.identity;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import java.util.UUID;

@Component
final class RecoveryCrypto {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String HMAC = "HmacSHA256";
    private final byte[] key;

    RecoveryCrypto(@Value("${licitahub.auth.recovery-hmac-key}") String encodedKey) {
        try {
            this.key = Base64.getUrlDecoder().decode(encodedKey);
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("Recovery HMAC key must be URL-safe Base64 with at least 32 bytes");
        }
        if (key.length < 32) {
            throw new IllegalStateException("Recovery HMAC key must be URL-safe Base64 with at least 32 bytes");
        }
    }

    String newCode() {
        return formatCode(RANDOM.nextInt(10_000));
    }

    static String formatCode(int value) {
        if (value < 0 || value >= 10_000) {
            throw new IllegalArgumentException("OTP value is outside the four-digit range");
        }
        return String.format(Locale.ROOT, "%04d", value);
    }

    byte[] codeMac(UUID challengeId, UUID userId, String purpose, String code) {
        return mac("recovery-code:v1:" + challengeId + ":" + userId + ":" + purpose + ":" + code);
    }

    byte[] bucketKey(String scope, String value) {
        return mac("rate-limit:v1:" + scope + ":" + value);
    }

    boolean matches(byte[] expected, byte[] actual) {
        return MessageDigest.isEqual(expected, actual);
    }

    private byte[] mac(String value) {
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(key, HMAC));
            return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
        } catch (java.security.GeneralSecurityException exception) {
            throw new IllegalStateException("HMAC-SHA-256 unavailable");
        }
    }
}
