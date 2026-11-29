package com.finops.auth.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.Arrays;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class QrCodeGeneratorTest {

    // Standard 8-byte PNG signature: 89 50 4E 47 0D 0A 1A 0A
    private static final byte[] PNG_HEADER = {
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
    };

    private static final String SAMPLE_OTPAUTH_URI =
            "otpauth://totp/FinOps:analyst@finops.com?secret=JBSWY3DPEHPK3PXP&issuer=FinOps&algorithm=SHA1&digits=6&period=30";

    private QrCodeGenerator qrCodeGenerator;

    @BeforeEach
    void setUp() {
        qrCodeGenerator = new QrCodeGenerator();
    }

    @Test
    @DisplayName("Should encode otpauth://totp URI into Base64 string with valid PNG header bytes")
    void shouldEncodeOtpAuthUriToValidBase64Png() throws Exception {
        String base64Png = qrCodeGenerator.generateBase64Png(SAMPLE_OTPAUTH_URI);

        assertThat(base64Png).isNotBlank();
        byte[] decodedBytes = Base64.getDecoder().decode(base64Png);
        assertThat(decodedBytes).hasSizeGreaterThan(PNG_HEADER.length);
        assertThat(Arrays.copyOf(decodedBytes, PNG_HEADER.length)).isEqualTo(PNG_HEADER);

        BufferedImage image = ImageIO.read(new ByteArrayInputStream(decodedBytes));
        assertThat(image).isNotNull();
        assertThat(image.getWidth()).isEqualTo(250);
        assertThat(image.getHeight()).isEqualTo(250);
    }

    @Test
    @DisplayName("Should encode QR code with custom dimensions and valid PNG header bytes")
    void shouldEncodeWithCustomDimensions() throws Exception {
        String base64Png = qrCodeGenerator.generateBase64Png(SAMPLE_OTPAUTH_URI, 320, 320);

        byte[] decodedBytes = Base64.getDecoder().decode(base64Png);
        assertThat(Arrays.copyOf(decodedBytes, PNG_HEADER.length)).isEqualTo(PNG_HEADER);

        BufferedImage image = ImageIO.read(new ByteArrayInputStream(decodedBytes));
        assertThat(image).isNotNull();
        assertThat(image.getWidth()).isEqualTo(320);
        assertThat(image.getHeight()).isEqualTo(320);
    }

    @Test
    @DisplayName("Should produce valid data:image/png;base64 URI")
    void shouldGeneratePngDataUri() {
        String dataUri = qrCodeGenerator.generateDataUri(SAMPLE_OTPAUTH_URI);

        assertThat(dataUri).startsWith("data:image/png;base64,");
        String base64Part = dataUri.substring("data:image/png;base64,".length());
        byte[] decodedBytes = Base64.getDecoder().decode(base64Part);
        assertThat(Arrays.copyOf(decodedBytes, PNG_HEADER.length)).isEqualTo(PNG_HEADER);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "https://example.com", "otpauth://hotp/FinOps:user?secret=ABC"})
    @DisplayName("Should reject null, blank, or non-otpauth://totp URIs")
    void shouldRejectInvalidOtpAuthUris(String invalidUri) {
        assertThatThrownBy(() -> qrCodeGenerator.generateBase64Png(invalidUri))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("Should reject non-positive QR code dimensions")
    void shouldRejectInvalidDimensions() {
        assertThatThrownBy(() -> qrCodeGenerator.generateBase64Png(SAMPLE_OTPAUTH_URI, 0, 250))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> qrCodeGenerator.generateBase64Png(SAMPLE_OTPAUTH_URI, 250, -10))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
