package com.opspilot.deployments;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class GitHubSecrets {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final HexFormat HEX = HexFormat.of();
    private final SecretKeySpec key;

    GitHubSecrets(@Value("${opspilot.github.webhook-key:}") String configured) {
        key = configured.matches("[0-9a-fA-F]{64}") ? new SecretKeySpec(HEX.parseHex(configured), "AES") : null;
    }

    boolean enabled() { return key != null; }

    void requireEnabled() {
        if (!enabled()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "GitHub integration is not configured");
    }

    String newSecret() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return HEX.formatHex(bytes);
    }

    byte[] encrypt(UUID integration, String secret) {
        requireEnabled();
        byte[] nonce = new byte[12];
        RANDOM.nextBytes(nonce);
        try {
            Cipher cipher = cipher(Cipher.ENCRYPT_MODE, nonce, integration);
            byte[] encrypted = cipher.doFinal(secret.getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.allocate(nonce.length + encrypted.length).put(nonce).put(encrypted).array();
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Unable to encrypt webhook credential", exception);
        }
    }

    boolean verify(UUID integration, byte[] encrypted, String signature, byte[] body) {
        requireEnabled();
        if (signature == null || !signature.matches("sha256=[0-9a-fA-F]{64}")) return false;
        try {
            ByteBuffer input = ByteBuffer.wrap(encrypted);
            byte[] nonce = new byte[12];
            input.get(nonce);
            byte[] ciphertext = new byte[input.remaining()];
            input.get(ciphertext);
            byte[] secret = cipher(Cipher.DECRYPT_MODE, nonce, integration).doFinal(ciphertext);
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return MessageDigest.isEqual(mac.doFinal(body), HEX.parseHex(signature.substring(7)));
        } catch (GeneralSecurityException | IllegalArgumentException | java.nio.BufferUnderflowException exception) {
            // Incorrect keys, damaged ciphertext and invalid signatures fail closed.
            return false;
        }
    }

    private Cipher cipher(int mode, byte[] nonce, UUID integration) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(128, nonce));
        cipher.updateAAD(integration.toString().getBytes(StandardCharsets.UTF_8));
        return cipher;
    }
}
