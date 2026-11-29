package com.finops.auth.controller;

import com.finops.auth.dto.AuthTokenResponse;
import com.finops.auth.dto.LoginRequest;
import com.finops.auth.dto.RegisterRequest;
import com.finops.auth.dto.RegisterResponse;
import com.finops.auth.dto.VerifyOtpRequest;
import com.finops.auth.service.AuthService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller exposing user registration and two-stage JWT + TOTP authentication endpoints.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @PostMapping("/register")
    public ResponseEntity<RegisterResponse> register(@Valid @RequestBody RegisterRequest request) {
        log.info("POST /api/v1/auth/register requested for username={}, role={}",
                request.username(), request.role());
        RegisterResponse response = authService.register(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PostMapping("/login")
    public ResponseEntity<AuthTokenResponse> login(@Valid @RequestBody LoginRequest request) {
        log.info("POST /api/v1/auth/login requested for username={}", request.username());
        AuthTokenResponse response = authService.login(request);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/2fa/verify")
    public ResponseEntity<AuthTokenResponse> verifyTwoFactor(
            Authentication authentication,
            @Valid @RequestBody VerifyOtpRequest request) {
        String username = authentication.getName();
        log.info("POST /api/v1/auth/2fa/verify requested for username={}", username);
        AuthTokenResponse response = authService.verifyTwoFactor(username, request);
        return ResponseEntity.ok(response);
    }
}
