package com.finops.auth.security;

import com.finops.common.exception.InvalidOtpException;
import dev.samstevens.totp.code.CodeVerifier;
import dev.samstevens.totp.code.DefaultCodeGenerator;
import dev.samstevens.totp.code.DefaultCodeVerifier;
import dev.samstevens.totp.code.HashingAlgorithm;
import dev.samstevens.totp.exceptions.QrGenerationException;
import dev.samstevens.totp.qr.QrData;
import dev.samstevens.totp.qr.QrGenerator;
import dev.samstevens.totp.qr.ZxingPngQrGenerator;
import dev.samstevens.totp.secret.DefaultSecretGenerator;
import dev.samstevens.totp.secret.SecretGenerator;
import dev.samstevens.totp.time.SystemTimeProvider;
import dev.samstevens.totp.time.TimeProvider;
import dev.samstevens.totp.util.Utils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Service for TOTP (RFC 6238) 2FA secret generation, QR provisioning, and 6-digit OTP verification
 * with a ±1 time-step (30-second period) discrepancy tolerance.
 */
@Slf4j
@Service
public class TotpService {

    private static final String ISSUER = "FinOps";
    private static final int TIME_PERIOD_SECONDS = 30;
    private static final int CODE_DIGITS = 6;
    private static final int ALLOWED_TIME_PERIOD_DISCREPANCY = 1;

    private final SecretGenerator secretGenerator;
    private final CodeVerifier codeVerifier;
    private final QrGenerator qrGenerator;

    @Autowired
    public TotpService() {
        this(new SystemTimeProvider());
    }

    TotpService(TimeProvider timeProvider) {
        this.secretGenerator = new DefaultSecretGenerator();
        DefaultCodeGenerator codeGenerator = new DefaultCodeGenerator(HashingAlgorithm.SHA1, CODE_DIGITS);
        DefaultCodeVerifier verifier = new DefaultCodeVerifier(codeGenerator, timeProvider);
        verifier.setTimePeriod(TIME_PERIOD_SECONDS);
        verifier.setAllowedTimePeriodDiscrepancy(ALLOWED_TIME_PERIOD_DISCREPANCY);
        this.codeVerifier = verifier;
        this.qrGenerator = new ZxingPngQrGenerator();
        log.info("Initialized TotpService (issuer={}, period={}s, digits={}, allowedDiscrepancy=±{})",
                ISSUER, TIME_PERIOD_SECONDS, CODE_DIGITS, ALLOWED_TIME_PERIOD_DISCREPANCY);
    }

    /**
     * Generates a new random Base32-encoded TOTP secret.
     */
    public String generateSecret() {
        String secret = secretGenerator.generate();
        log.debug("Generated new TOTP Base32 secret");
        return secret;
    }

    /**
     * Builds the standard {@code otpauth://} provisioning URI for authenticator apps.
     */
    public String generateOtpAuthUri(String username, String secret) {
        QrData qrData = buildQrData(username, secret);
        log.debug("Generated otpauth provisioning URI for user={}", username);
        return qrData.getUri();
    }

    /**
     * Generates a Base64 PNG {@code data:image/png;base64,...} URI for QR enrollment.
     */
    public String generateQrCodeDataUri(String username, String secret) {
        QrData qrData = buildQrData(username, secret);
        try {
            byte[] pngBytes = qrGenerator.generate(qrData);
            log.debug("Generated TOTP PNG QR code for user={}", username);
            return Utils.getDataUriForImage(pngBytes, qrGenerator.getImageMimeType());
        } catch (QrGenerationException e) {
            log.error("Failed to generate TOTP QR code for user={}: {}", username, e.getMessage());
            throw new IllegalStateException("Failed to generate TOTP QR code", e);
        }
    }

    /**
     * Verifies a 6-digit TOTP code against the given Base32 secret allowing ±1 time-step discrepancy.
     */
    public boolean verifyCode(String secret, String code) {
        if (secret == null || secret.isBlank() || code == null || code.isBlank()) {
            log.debug("TOTP verification skipped: missing secret or code");
            return false;
        }
        boolean valid = codeVerifier.isValidCode(secret.trim(), code.trim());
        log.debug("TOTP code verification completed (valid={})", valid);
        return valid;
    }

    /**
     * Verifies the TOTP code and throws {@link InvalidOtpException} if invalid or expired.
     */
    public void verifyCodeOrThrow(String secret, String code) {
        if (!verifyCode(secret, code)) {
            log.warn("TOTP verification failed: invalid or expired OTP");
            throw new InvalidOtpException("Invalid or expired TOTP verification code.");
        }
    }

    private QrData buildQrData(String username, String secret) {
        return new QrData.Builder()
                .label(username)
                .secret(secret)
                .issuer(ISSUER)
                .algorithm(HashingAlgorithm.SHA1)
                .digits(CODE_DIGITS)
                .period(TIME_PERIOD_SECONDS)
                .build();
    }
}
