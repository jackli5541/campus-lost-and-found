package edu.campus.lostfound.common;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;

@Component
public class PrivateProofCipher {
    private static final int KEY_BYTES = 32;
    private static final int NONCE_BYTES = 12;

    private final SecureRandom random = new SecureRandom();
    private final byte[] key;

    PrivateProofCipher(@Value("${app.proof-key:}") String configured,
                       @Value("${app.media-directory}") String mediaDirectory) throws IOException {
        if (configured.isBlank()) {
            Path directory = Files.createDirectories(Path.of(mediaDirectory));
            key = readOrCreateKey(directory.resolve(".proof-key"));
        } else {
            key = Base64.getDecoder().decode(configured.strip());
            if (key.length != KEY_BYTES) {
                throw new IllegalArgumentException("APP_PROOF_KEY must encode 32 bytes");
            }
        }
    }

    public byte[] encrypt(UUID record, String proof) {
        if (proof == null) {
            return null;
        }
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        try {
            byte[] encrypted = cipher(Cipher.ENCRYPT_MODE, record, nonce).doFinal(proof.getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.allocate(NONCE_BYTES + encrypted.length).put(nonce).put(encrypted).array();
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Could not encrypt private proof");
        }
    }

    public String decrypt(UUID record, byte[] encrypted) {
        if (encrypted == null) {
            return null;
        }
        if (encrypted.length < NONCE_BYTES + 16) {
            throw new IllegalStateException("Invalid private proof ciphertext");
        }
        byte[] nonce = new byte[NONCE_BYTES];
        ByteBuffer.wrap(encrypted).get(nonce);
        try {
            byte[] plain = cipher(Cipher.DECRYPT_MODE, record, nonce)
                    .doFinal(encrypted, NONCE_BYTES, encrypted.length - NONCE_BYTES);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Could not decrypt private proof");
        }
    }

    public String fingerprint(String proof) {
        if (proof == null) {
            return null;
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            mac.update("lost-report-idempotency:".getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(proof.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Could not prepare private proof");
        }
    }

    private Cipher cipher(int mode, UUID record, byte[] nonce) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
        cipher.updateAAD(record.toString().getBytes(StandardCharsets.US_ASCII));
        return cipher;
    }

    private byte[] readOrCreateKey(Path path) throws IOException {
        try (var file = FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE);
             var lock = file.lock()) {
            byte[] bytes = new byte[KEY_BYTES];
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            if (file.size() == 0) {
                random.nextBytes(bytes);
                while (buffer.hasRemaining()) {
                    file.write(buffer);
                }
                file.force(true);
            } else {
                if (file.size() != KEY_BYTES) {
                    throw new IOException("Invalid local private proof key length");
                }
                while (buffer.hasRemaining()) {
                    if (file.read(buffer) < 0) {
                        throw new IOException("Incomplete local private proof key");
                    }
                }
            }
            return bytes;
        }
    }
}
