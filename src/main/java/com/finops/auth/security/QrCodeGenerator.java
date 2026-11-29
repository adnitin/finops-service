package com.finops.auth.security;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.EnumMap;
import java.util.Map;

/**
 * Generates Base64-encoded PNG QR code images for {@code otpauth://totp/} provisioning URIs
 * using ZXing 3.5.4.
 */
@Slf4j
@Component
public class QrCodeGenerator {

    private static final int DEFAULT_WIDTH = 250;
    private static final int DEFAULT_HEIGHT = 250;
    private static final String IMAGE_FORMAT = "PNG";
    private static final String DATA_URI_PREFIX = "data:image/png;base64,";
    private static final String OTPAUTH_TOTP_PREFIX = "otpauth://totp/";

    /**
     * Encodes an {@code otpauth://totp/} URI into a Base64-encoded PNG string at default 250x250 size.
     *
     * @param otpAuthUri provisioning URI starting with {@code otpauth://totp/}
     * @return Base64-encoded PNG bytes
     */
    public String generateBase64Png(String otpAuthUri) {
        return generateBase64Png(otpAuthUri, DEFAULT_WIDTH, DEFAULT_HEIGHT);
    }

    /**
     * Encodes an {@code otpauth://totp/} URI into a Base64-encoded PNG string with custom dimensions.
     *
     * @param otpAuthUri provisioning URI starting with {@code otpauth://totp/}
     * @param width      QR image width in pixels
     * @param height     QR image height in pixels
     * @return Base64-encoded PNG bytes
     */
    public String generateBase64Png(String otpAuthUri, int width, int height) {
        if (otpAuthUri == null || otpAuthUri.isBlank() || !otpAuthUri.startsWith(OTPAUTH_TOTP_PREFIX)) {
            log.warn("Rejected QR code generation: URI must be non-blank and start with {}", OTPAUTH_TOTP_PREFIX);
            throw new IllegalArgumentException("URI must be non-blank and start with " + OTPAUTH_TOTP_PREFIX);
        }
        if (width <= 0 || height <= 0) {
            log.warn("Rejected QR code generation: invalid dimensions {}x{}", width, height);
            throw new IllegalArgumentException("QR code width and height must be positive");
        }

        Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
        hints.put(EncodeHintType.CHARACTER_SET, StandardCharsets.UTF_8.name());
        hints.put(EncodeHintType.MARGIN, 1);

        try (ByteArrayOutputStream outputStream = new ByteArrayOutputStream()) {
            QRCodeWriter writer = new QRCodeWriter();
            BitMatrix bitMatrix = writer.encode(otpAuthUri, BarcodeFormat.QR_CODE, width, height, hints);
            MatrixToImageWriter.writeToStream(bitMatrix, IMAGE_FORMAT, outputStream);

            byte[] pngBytes = outputStream.toByteArray();
            log.debug("Generated QR code PNG ({}x{}, {} bytes)", width, height, pngBytes.length);
            return Base64.getEncoder().encodeToString(pngBytes);
        } catch (WriterException | IOException e) {
            log.error("Failed to generate QR code PNG: {}", e.getMessage());
            throw new IllegalStateException("Failed to generate QR code PNG", e);
        }
    }

    /**
     * Encodes an {@code otpauth://totp/} URI into a {@code data:image/png;base64,...} data URI.
     *
     * @param otpAuthUri provisioning URI starting with {@code otpauth://totp/}
     * @return PNG data URI suitable for direct rendering
     */
    public String generateDataUri(String otpAuthUri) {
        return DATA_URI_PREFIX + generateBase64Png(otpAuthUri);
    }
}
