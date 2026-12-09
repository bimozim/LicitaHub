package br.com.licitahub.business;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

final class InvitationTokens {
    private static final SecureRandom RANDOM = new SecureRandom();
    private InvitationTokens() { }

    static String generate() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static boolean valid(String token) { return token != null && token.matches("[A-Za-z0-9_-]{43}"); }

    static byte[] digest(String token) {
        try { return MessageDigest.getInstance("SHA-256").digest(token.getBytes(java.nio.charset.StandardCharsets.US_ASCII)); }
        catch (Exception exception) { throw new IllegalStateException("Secure invitation digest is unavailable"); }
    }
}
