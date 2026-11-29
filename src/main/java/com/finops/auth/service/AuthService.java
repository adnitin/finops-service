package com.finops.auth.service;

import com.finops.auth.dto.AuthTokenResponse;
import com.finops.auth.dto.LoginRequest;
import com.finops.auth.dto.RegisterRequest;
import com.finops.auth.dto.RegisterResponse;
import com.finops.auth.dto.VerifyOtpRequest;
import com.finops.auth.entity.AppUser;
import com.finops.auth.repository.AppUserRepository;
import com.finops.auth.security.AuthStage;
import com.finops.auth.security.JwtTokenFactory;
import com.finops.auth.security.QrCodeGenerator;
import com.finops.auth.security.TotpService;
import com.finops.common.exception.BusinessRuleViolationException;
import com.finops.common.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Application service orchestrating user registration with 2FA QR provisioning
 * and two-stage JWT authentication (password login -> TOTP verification).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private static final String ERROR_USERNAME_EXISTS = "USERNAME_ALREADY_EXISTS";

    private final AppUserRepository appUserRepository;
    private final PasswordEncoder passwordEncoder;
    private final TotpService totpService;
    private final QrCodeGenerator qrCodeGenerator;
    private final JwtTokenFactory jwtTokenFactory;

    /**
     * Registers a new user with BCrypt password hashing and an AES-GCM encrypted TOTP secret,
     * returning a Base64 PNG QR code for authenticator app enrollment.
     */
    @Transactional
    public RegisterResponse register(RegisterRequest request) {
        String normalizedUsername = request.username().trim();
        log.debug("Processing user registration for username={}", normalizedUsername);

        if (appUserRepository.existsByUsername(normalizedUsername)) {
            log.warn("Registration rejected: username={} already exists", normalizedUsername);
            throw new BusinessRuleViolationException(
                    ERROR_USERNAME_EXISTS,
                    "Username '" + normalizedUsername + "' is already registered."
            );
        }

        String totpSecret = totpService.generateSecret();
        AppUser user = AppUser.builder()
                .username(normalizedUsername)
                .passwordHash(passwordEncoder.encode(request.password()))
                .totpSecret(totpSecret)
                .twoFactorEnabled(false)
                .role(request.role())
                .build();

        AppUser savedUser = appUserRepository.save(user);
        String otpAuthUri = totpService.generateOtpAuthUri(savedUser.getUsername(), totpSecret);
        String qrCodeBase64 = qrCodeGenerator.generateBase64Png(otpAuthUri);

        log.info("Registered user id={}, username={}, role={} (2FA enrollment pending)",
                savedUser.getId(), savedUser.getUsername(), savedUser.getRole());

        return new RegisterResponse(
                savedUser.getId(),
                savedUser.getUsername(),
                savedUser.getRole(),
                savedUser.isTwoFactorEnabled(),
                qrCodeBase64,
                otpAuthUri
        );
    }

    /**
     * Validates username and password credentials and issues a short-lived {@link AuthStage#STAGE_1} JWT.
     */
    @Transactional(readOnly = true)
    public AuthTokenResponse login(LoginRequest request) {
        String normalizedUsername = request.username().trim();
        log.debug("Processing Stage 1 login for username={}", normalizedUsername);

        AppUser user = appUserRepository.findByUsername(normalizedUsername)
                .orElseThrow(() -> {
                    log.warn("Login failed: unknown username={}", normalizedUsername);
                    return new BadCredentialsException("Invalid username or password.");
                });

        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            log.warn("Login failed: invalid password for username={}", normalizedUsername);
            throw new BadCredentialsException("Invalid username or password.");
        }

        String stage1Token = jwtTokenFactory.generateStage1Token(user);
        log.info("Stage 1 password authentication succeeded for username={}", user.getUsername());

        return AuthTokenResponse.of(
                stage1Token,
                AuthStage.STAGE_1,
                jwtTokenFactory.getStage1ExpirationMs(),
                user
        );
    }

    /**
     * Verifies the 6-digit TOTP code for a Stage 1 authenticated user, activates 2FA on first
     * successful verification, and issues a full-access {@link AuthStage#STAGE_2} JWT.
     */
    @Transactional
    public AuthTokenResponse verifyTwoFactor(String username, VerifyOtpRequest request) {
        log.debug("Processing Stage 2 OTP verification for username={}", username);

        AppUser user = appUserRepository.findByUsername(username)
                .orElseThrow(() -> {
                    log.warn("2FA verification failed: user={} not found", username);
                    return new ResourceNotFoundException("User not found: " + username);
                });

        totpService.verifyCodeOrThrow(user.getTotpSecret(), request.otpCode());

        if (!user.isTwoFactorEnabled()) {
            user.setTwoFactorEnabled(true);
            user = appUserRepository.save(user);
            log.info("Activated 2FA for user id={}, username={}", user.getId(), user.getUsername());
        }

        String stage2Token = jwtTokenFactory.generateStage2Token(user);
        log.info("Stage 2 2FA verification succeeded for username={} (role={})",
                user.getUsername(), user.getRole());

        return AuthTokenResponse.of(
                stage2Token,
                AuthStage.STAGE_2,
                jwtTokenFactory.getStage2ExpirationMs(),
                user
        );
    }
}
