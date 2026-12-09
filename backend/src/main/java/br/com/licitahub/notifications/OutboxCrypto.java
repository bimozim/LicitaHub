package br.com.licitahub.notifications;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;

@Component
final class OutboxCrypto {
    private static final int VERSION = 2;
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    record Payload(String email, String secret, String context) {
        Payload(String email, String secret) { this(email, secret, null); }
    }

    OutboxCrypto(@Value("${licitahub.auth.outbox-encryption-key:}") String encodedKey) {
        try {
            byte[] bytes = Base64.getDecoder().decode(encodedKey);
            if (bytes.length != 32) throw new IllegalArgumentException();
            this.key = new SecretKeySpec(bytes, "AES");
            java.util.Arrays.fill(bytes, (byte) 0);
        } catch (RuntimeException exception) {
            throw new IllegalStateException("A 32-byte AUTH_OUTBOX_ENCRYPTION_KEY is required", exception);
        }
    }

    byte[] encrypt(UUID id, String type, UUID reference, Payload payload) {
        try {
            byte[] nonce = new byte[NONCE_BYTES];
            random.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(aad(id, type, reference));
            byte[] ciphertext = cipher.doFinal(serialize(payload));
            return ByteBuffer.allocate(1 + nonce.length + ciphertext.length)
                    .put((byte) VERSION).put(nonce).put(ciphertext).array();
        } catch (Exception exception) {
            throw new IllegalStateException("Outbox payload encryption failed");
        }
    }

    Payload decrypt(UUID id, String type, UUID reference, byte[] envelope) {
        try {
            if (envelope == null || envelope.length <= 1 + NONCE_BYTES || (envelope[0] != 1 && envelope[0] != VERSION)) {
                throw new IllegalArgumentException();
            }
            byte[] nonce = java.util.Arrays.copyOfRange(envelope, 1, 1 + NONCE_BYTES);
            byte[] ciphertext = java.util.Arrays.copyOfRange(envelope, 1 + NONCE_BYTES, envelope.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(aad(id, type, reference));
            return deserialize(cipher.doFinal(ciphertext), envelope[0]);
        } catch (Exception exception) {
            throw new IllegalStateException("Outbox payload authentication failed");
        }
    }

    private static byte[] serialize(Payload payload) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var data = new DataOutputStream(bytes)) {
            data.writeUTF(payload.email());
            data.writeBoolean(payload.secret() != null);
            if (payload.secret() != null) data.writeUTF(payload.secret());
            data.writeBoolean(payload.context() != null);
            if (payload.context() != null) data.writeUTF(payload.context());
        }
        return bytes.toByteArray();
    }

    private static Payload deserialize(byte[] value, int version) throws Exception {
        try (var data = new DataInputStream(new ByteArrayInputStream(value))) {
            String email = data.readUTF();
            String secret = data.readBoolean() ? data.readUTF() : null;
            String context = version >= 2 && data.readBoolean() ? data.readUTF() : null;
            if (data.available() != 0) throw new IllegalArgumentException();
            return new Payload(email, secret, context);
        }
    }

    private static byte[] aad(UUID id, String type, UUID reference) {
        return (id + "\n" + type + "\n" + (reference == null ? "" : reference))
                .getBytes(StandardCharsets.UTF_8);
    }
}
