package com.finops.common.crypto;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import javax.crypto.AEADBadTagException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AesGcmStringConverterTest {

    // Valid 256-bit (32 bytes) Base64 test key (ASCII "0123456789abcdef0123456789abcdef")
    private static final String VALID_BASE64_KEY_1 = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";
    // Another distinct valid 256-bit (32 bytes) Base64 key (ASCII "fedcba9876543210fedcba9876543210")
    private static final String VALID_BASE64_KEY_2 = "ZmVkY2JhOTg3NjU0MzIxMGZlZGNiYTk4NzY1NDMyMTA=";

    private AesGcmStringConverter converter;

    @BeforeEach
    void setUp() {
        converter = new AesGcmStringConverter(VALID_BASE64_KEY_1);
    }

    @Nested
    @DisplayName("Encryption & Decryption Round-trip Tests")
    class RoundTripTests {

        @Test
        @DisplayName("Should successfully encrypt and decrypt a standard TOTP Base32 secret")
        void shouldEncryptAndDecryptTotpSecret() {
            String totpSecret = "JBSWY3DPEHPK3PXP";

            String encrypted = converter.convertToDatabaseColumn(totpSecret);
            assertThat(encrypted).isNotNull().isNotBlank().isNotEqualTo(totpSecret);

            String decrypted = converter.convertToEntityAttribute(encrypted);
            assertThat(decrypted).isEqualTo(totpSecret);
        }

        @Test
        @DisplayName("Should successfully encrypt and decrypt an empty string")
        void shouldEncryptAndDecryptEmptyString() {
            String empty = "";

            String encrypted = converter.convertToDatabaseColumn(empty);
            assertThat(encrypted).isNotNull().isNotBlank();

            String decrypted = converter.convertToEntityAttribute(encrypted);
            assertThat(decrypted).isEqualTo(empty);
        }

        @Test
        @DisplayName("Should successfully encrypt and decrypt UTF-8 multilingual and emoji characters")
        void shouldEncryptAndDecryptUnicodeString() {
            String unicodeString = "FinOps-₹-€-¥-🔒-AccountsReceivable-2026-🚀";

            String encrypted = converter.convertToDatabaseColumn(unicodeString);
            assertThat(encrypted).isNotNull();

            String decrypted = converter.convertToEntityAttribute(encrypted);
            assertThat(decrypted).isEqualTo(unicodeString);
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "short",
                "A much longer string representing a 64-character TOTP secret or encrypted payload string",
                "Special characters: !@#$%^&*()_+=-`~[]\\{}|;':\",./<>?"
        })
        @DisplayName("Should encrypt and decrypt various string lengths and special characters")
        void shouldHandleVariousStrings(String input) {
            String encrypted = converter.convertToDatabaseColumn(input);
            String decrypted = converter.convertToEntityAttribute(encrypted);
            assertThat(decrypted).isEqualTo(input);
        }
    }

    @Nested
    @DisplayName("Null Handling Tests")
    class NullHandlingTests {

        @Test
        @DisplayName("convertToDatabaseColumn should return null when given null attribute")
        void shouldReturnNullForNullAttribute() {
            assertThat(converter.convertToDatabaseColumn(null)).isNull();
        }

        @Test
        @DisplayName("convertToEntityAttribute should return null when given null dbData")
        void shouldReturnNullForNullDbData() {
            assertThat(converter.convertToEntityAttribute(null)).isNull();
        }
    }

    @Nested
    @DisplayName("Security & Cryptographic Properties")
    class SecurityPropertiesTests {

        @Test
        @DisplayName("Encrypting the same plaintext multiple times must yield different ciphertexts due to random IV")
        void shouldGenerateUniqueCiphertextEachTime() {
            String plaintext = "REPEATED_SECRET_TOTP_KEY";
            Set<String> ciphertexts = new HashSet<>();

            for (int i = 0; i < 20; i++) {
                String encrypted = converter.convertToDatabaseColumn(plaintext);
                ciphertexts.add(encrypted);
                assertThat(converter.convertToEntityAttribute(encrypted)).isEqualTo(plaintext);
            }

            // All 20 encryptions must have generated distinct ciphertexts
            assertThat(ciphertexts).hasSize(20);
        }

        @Test
        @DisplayName("Encrypted payload must contain a 12-byte IV and 16-byte (128-bit) authentication tag")
        void shouldAdhereToIvAndTagLengths() {
            String plaintext = "SampleText";
            byte[] plaintextBytes = plaintext.getBytes(StandardCharsets.UTF_8);

            String encryptedBase64 = converter.convertToDatabaseColumn(plaintext);
            byte[] decoded = Base64.getDecoder().decode(encryptedBase64);

            int expectedIvLength = 12; // 12 bytes random IV
            int expectedTagLength = 16; // 128-bit auth tag = 16 bytes
            int expectedTotalLength = expectedIvLength + plaintextBytes.length + expectedTagLength;

            assertThat(decoded).hasSize(expectedTotalLength);
        }

        @Test
        @DisplayName("Decryption with a different key must fail authentication tag check")
        void shouldFailDecryptionWithDifferentKey() {
            String plaintext = "SECRET_DATA";
            String encrypted = converter.convertToDatabaseColumn(plaintext);

            AesGcmStringConverter otherKeyConverter = new AesGcmStringConverter(VALID_BASE64_KEY_2);

            assertThatThrownBy(() -> otherKeyConverter.convertToEntityAttribute(encrypted))
                    .isInstanceOf(IllegalStateException.class)
                    .hasCauseInstanceOf(AEADBadTagException.class);
        }

        @Test
        @DisplayName("Tampering with ciphertext body must fail authentication tag verification")
        void shouldFailWhenCiphertextIsTampered() {
            String encrypted = converter.convertToDatabaseColumn("SENSITIVE_SECRET");
            byte[] decoded = Base64.getDecoder().decode(encrypted);

            // Flip bits in the ciphertext portion (after 12-byte IV)
            decoded[15] ^= 0x55;

            String tamperedBase64 = Base64.getEncoder().encodeToString(decoded);

            assertThatThrownBy(() -> converter.convertToEntityAttribute(tamperedBase64))
                    .isInstanceOf(IllegalStateException.class)
                    .hasCauseInstanceOf(AEADBadTagException.class);
        }

        @Test
        @DisplayName("Tampering with IV must fail authentication tag verification")
        void shouldFailWhenIvIsTampered() {
            String encrypted = converter.convertToDatabaseColumn("SENSITIVE_SECRET");
            byte[] decoded = Base64.getDecoder().decode(encrypted);

            // Flip bits in the 12-byte IV portion
            decoded[0] ^= 0xAA;

            String tamperedBase64 = Base64.getEncoder().encodeToString(decoded);

            assertThatThrownBy(() -> converter.convertToEntityAttribute(tamperedBase64))
                    .isInstanceOf(IllegalStateException.class)
                    .hasCauseInstanceOf(AEADBadTagException.class);
        }

        @Test
        @DisplayName("Tampering with authentication tag must fail verification")
        void shouldFailWhenAuthTagIsTampered() {
            String encrypted = converter.convertToDatabaseColumn("SENSITIVE_SECRET");
            byte[] decoded = Base64.getDecoder().decode(encrypted);

            // Flip bit in the last byte (auth tag)
            decoded[decoded.length - 1] ^= 0x01;

            String tamperedBase64 = Base64.getEncoder().encodeToString(decoded);

            assertThatThrownBy(() -> converter.convertToEntityAttribute(tamperedBase64))
                    .isInstanceOf(IllegalStateException.class)
                    .hasCauseInstanceOf(AEADBadTagException.class);
        }
    }

    @Nested
    @DisplayName("Invalid Input & Exception Handling")
    class ExceptionHandlingTests {

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   ", "\t\n"})
        @DisplayName("Constructor should reject null or blank Base64 key")
        void shouldRejectNullOrBlankKey(String invalidKey) {
            assertThatThrownBy(() -> new AesGcmStringConverter(invalidKey))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("must not be blank");
        }

        @Test
        @DisplayName("Constructor should reject invalid Base64 string")
        void shouldRejectInvalidBase64Key() {
            assertThatThrownBy(() -> new AesGcmStringConverter("!not-valid-base64!"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Invalid Base64 format");
        }

        @Test
        @DisplayName("Constructor should reject 128-bit (16-byte) key when 256-bit is required")
        void shouldReject128BitKey() {
            // 16 bytes encoded as Base64
            String key16Bytes = Base64.getEncoder().encodeToString(new byte[16]);
            assertThatThrownBy(() -> new AesGcmStringConverter(key16Bytes))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("AES-256 requires a 32-byte (256-bit) key, but got 16 bytes");
        }

        @Test
        @DisplayName("Constructor should reject 192-bit (24-byte) key when 256-bit is required")
        void shouldReject192BitKey() {
            // 24 bytes encoded as Base64
            String key24Bytes = Base64.getEncoder().encodeToString(new byte[24]);
            assertThatThrownBy(() -> new AesGcmStringConverter(key24Bytes))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("AES-256 requires a 32-byte (256-bit) key, but got 24 bytes");
        }

        @Test
        @DisplayName("convertToEntityAttribute should reject invalid Base64 input")
        void shouldRejectInvalidBase64InDecryption() {
            assertThatThrownBy(() -> converter.convertToEntityAttribute("not-base64###"))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("invalid Base64");
        }

        @Test
        @DisplayName("convertToEntityAttribute should reject payload shorter than IV + auth tag (28 bytes)")
        void shouldRejectTooShortPayload() {
            // Less than 28 bytes (12-byte IV + 16-byte Tag)
            String tooShort = Base64.getEncoder().encodeToString(new byte[20]);
            assertThatThrownBy(() -> converter.convertToEntityAttribute(tooShort))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Encrypted data is too short");
        }

        @Test
        @DisplayName("No-arg constructor should work when key was previously configured")
        void shouldSupportNoArgConstructorWithConfiguredKey() {
            // converter initialized static key in setUp
            AesGcmStringConverter noArgConverter = new AesGcmStringConverter();
            String encrypted = noArgConverter.convertToDatabaseColumn("HelloJPA");
            String decrypted = noArgConverter.convertToEntityAttribute(encrypted);
            assertThat(decrypted).isEqualTo("HelloJPA");
        }
    }

    @Nested
    @DisplayName("Spring Property Injection Integration")
    class SpringIntegrationTests {

        @Test
        @DisplayName("Should successfully load bean and read finops.security.totp-encryption-key from environment")
        void shouldInjectPropertyInSpringContext() {
            ApplicationContextRunner runner = new ApplicationContextRunner()
                    .withPropertyValues("finops.security.totp-encryption-key=" + VALID_BASE64_KEY_1)
                    .withUserConfiguration(AesGcmStringConverter.class);

            runner.run(context -> {
                assertThat(context).hasSingleBean(AesGcmStringConverter.class);
                AesGcmStringConverter bean = context.getBean(AesGcmStringConverter.class);

                String original = "SpringInjectedSecret";
                String encrypted = bean.convertToDatabaseColumn(original);
                assertThat(bean.convertToEntityAttribute(encrypted)).isEqualTo(original);
            });
        }
    }
}
