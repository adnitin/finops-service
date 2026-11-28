package com.finops.common.crypto;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * JPA AttributeConverter that encrypts and decrypts Strings using AES-256-GCM.
 *
 * <p>Encryption specifications:
 * <ul>
 *   <li>Algorithm: AES-256 in Galois/Counter Mode (AES/GCM/NoPadding)</li>
 *   <li>Key: 256-bit (32 bytes) Base64-encoded key read from {@code finops.security.totp-encryption-key}</li>
 *   <li>IV: 12-byte (96-bit) cryptographically secure random nonce prepended to the ciphertext</li>
 *   <li>Auth Tag: 128-bit authentication tag appended by the GCM cipher</li>
 *   <li>Storage format: Base64-encoded representation of {@code [12-byte IV || ciphertext || 16-byte auth tag]}</li>
 * </ul>
 */
@Slf4j
@Converter
@Component
public class AesGcmStringConverter implements AttributeConverter<String, String> {

    private static final String ALGORITHM = "AES";
    private static final String CIPHER_TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_LENGTH_BYTES = 12; // 12-byte random IV (96 bits)
    private static final int TAG_LENGTH_BITS = 128; // 128-bit auth tag (16 bytes)
    private static final int MIN_ENCRYPTED_LENGTH_BYTES = IV_LENGTH_BYTES + (TAG_LENGTH_BITS / Byte.SIZE);

    private static volatile SecretKey staticSecretKey;

    private final SecretKey secretKey;
    private final SecureRandom secureRandom;

    /**
     * Spring constructor that reads the Base64 key from property {@code finops.security.totp-encryption-key}.
     *
     * @param base64Key Base64-encoded 256-bit (32 bytes) AES key
     */
    @Autowired
    public AesGcmStringConverter(
            @Value("${finops.security.totp-encryption-key}") String base64Key) {
        this.secretKey = initSecretKey(base64Key);
        staticSecretKey = this.secretKey;
        this.secureRandom = new SecureRandom();
        log.info("Initialized AesGcmStringConverter with 256-bit AES-GCM key");
    }

    /**
     * Default no-argument constructor required by the JPA specification.
     * Reuses the statically configured key initialized by Spring container.
     */
    public AesGcmStringConverter() {
        this.secretKey = staticSecretKey;
        this.secureRandom = new SecureRandom();
    }

    /**
     * Validates and constructs an AES SecretKey from a Base64-encoded string.
     */
    private static SecretKey initSecretKey(String base64Key) {
        if (base64Key == null || base64Key.isBlank()) {
            throw new IllegalArgumentException(
                    "Encryption key property 'finops.security.totp-encryption-key' must not be blank"
            );
        }
        byte[] keyBytes;
        try {
            keyBytes = Base64.getDecoder().decode(base64Key.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid Base64 format for encryption key", e);
        }
        if (keyBytes.length != 32) {
            throw new IllegalArgumentException(
                    "AES-256 requires a 32-byte (256-bit) key, but got " + keyBytes.length + " bytes"
            );
        }
        return new SecretKeySpec(keyBytes, ALGORITHM);
    }

    private SecretKey getSecretKey() {
        if (this.secretKey != null) {
            return this.secretKey;
        }
        if (staticSecretKey != null) {
            return staticSecretKey;
        }
        throw new IllegalStateException(
                "Encryption key has not been initialized. Ensure 'finops.security.totp-encryption-key' is set."
        );
    }

    /**
     * Encrypts plain text attribute into Base64-encoded AES-256-GCM payload.
     *
     * @param attribute entity attribute string to encrypt
     * @return Base64-encoded IV + ciphertext + auth tag, or {@code null} if input is null
     */
    @Override
    public String convertToDatabaseColumn(String attribute) {
        if (attribute == null) {
            return null;
        }

        try {
            byte[] iv = new byte[IV_LENGTH_BYTES];
            secureRandom.nextBytes(iv);

            Cipher cipher = Cipher.getInstance(CIPHER_TRANSFORMATION);
            GCMParameterSpec parameterSpec = new GCMParameterSpec(TAG_LENGTH_BITS, iv);
            cipher.init(Cipher.ENCRYPT_MODE, getSecretKey(), parameterSpec);

            byte[] cipherTextWithTag = cipher.doFinal(attribute.getBytes(StandardCharsets.UTF_8));

            ByteBuffer byteBuffer = ByteBuffer.allocate(iv.length + cipherTextWithTag.length);
            byteBuffer.put(iv);
            byteBuffer.put(cipherTextWithTag);

            log.debug("Encrypted attribute payload using AES-256-GCM");
            return Base64.getEncoder().encodeToString(byteBuffer.array());
        } catch (GeneralSecurityException e) {
            log.error("Failed to encrypt attribute using AES-256-GCM: {}", e.getMessage());
            throw new IllegalStateException("Failed to encrypt attribute using AES-256-GCM", e);
        }
    }

    /**
     * Decrypts Base64-encoded AES-256-GCM payload back into entity attribute string.
     *
     * @param dbData Base64-encoded IV + ciphertext + auth tag
     * @return decrypted plain text string, or {@code null} if input is null
     */
    @Override
    public String convertToEntityAttribute(String dbData) {
        if (dbData == null) {
            return null;
        }

        try {
            byte[] cipherBytes;
            try {
                cipherBytes = Base64.getDecoder().decode(dbData);
            } catch (IllegalArgumentException e) {
                log.warn("Rejected encrypted database column containing invalid Base64");
                throw new IllegalStateException("Encrypted database column contains invalid Base64 string", e);
            }

            if (cipherBytes.length < MIN_ENCRYPTED_LENGTH_BYTES) {
                log.warn("Rejected encrypted database payload shorter than {} bytes (found {} bytes)",
                        MIN_ENCRYPTED_LENGTH_BYTES, cipherBytes.length);
                throw new IllegalStateException(
                        "Encrypted data is too short: expected at least " + MIN_ENCRYPTED_LENGTH_BYTES
                                + " bytes, but found " + cipherBytes.length
                );
            }

            byte[] iv = new byte[IV_LENGTH_BYTES];
            System.arraycopy(cipherBytes, 0, iv, 0, IV_LENGTH_BYTES);

            int cipherTextLength = cipherBytes.length - IV_LENGTH_BYTES;
            byte[] cipherTextWithTag = new byte[cipherTextLength];
            System.arraycopy(cipherBytes, IV_LENGTH_BYTES, cipherTextWithTag, 0, cipherTextLength);

            Cipher cipher = Cipher.getInstance(CIPHER_TRANSFORMATION);
            GCMParameterSpec parameterSpec = new GCMParameterSpec(TAG_LENGTH_BITS, iv);
            cipher.init(Cipher.DECRYPT_MODE, getSecretKey(), parameterSpec);

            byte[] plainTextBytes = cipher.doFinal(cipherTextWithTag);
            log.debug("Decrypted attribute payload using AES-256-GCM");
            return new String(plainTextBytes, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            log.warn("AES-256-GCM decryption failed: {}", e.getMessage());
            throw new IllegalStateException("Failed to decrypt attribute using AES-256-GCM", e);
        }
    }
}
