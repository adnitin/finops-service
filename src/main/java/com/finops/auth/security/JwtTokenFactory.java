package com.finops.auth.security;

import com.finops.auth.entity.AppUser;
import com.finops.auth.entity.Role;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.MalformedJwtException;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.io.DecodingException;
import io.jsonwebtoken.security.Keys;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.time.Clock;
import java.time.Instant;
import java.util.Date;

/**
 * Factory and parser for HMAC-SHA256 (HS256) two-stage JWT tokens using JJWT 0.13.0:
 * <ul>
 *   <li>{@link AuthStage#STAGE_1}: 5-minute token for completing 2FA verification</li>
 *   <li>{@link AuthStage#STAGE_2}: 30-minute full-access API token</li>
 * </ul>
 */
@Slf4j
@Component
public class JwtTokenFactory {

    public static final String CLAIM_USER_ID = "userId";
    public static final String CLAIM_ROLE = "role";
    public static final String CLAIM_STAGE = "stage";

    private static final String ISSUER = "finops-service";
    private static final int MIN_HMAC_KEY_BYTES = 32;

    private final SecretKey signingKey;
    private final JwtParser jwtParser;
    private final Clock clock;

    @Getter
    private final long stage1ExpirationMs;

    @Getter
    private final long stage2ExpirationMs;

    @Autowired
    public JwtTokenFactory(
            @Value("${finops.security.jwt-secret}") String base64Secret,
            @Value("${finops.security.stage1-expiration-ms:300000}") long stage1ExpirationMs,
            @Value("${finops.security.stage2-expiration-ms:1800000}") long stage2ExpirationMs) {
        this(base64Secret, stage1ExpirationMs, stage2ExpirationMs, Clock.systemUTC());
    }

    JwtTokenFactory(
            String base64Secret,
            long stage1ExpirationMs,
            long stage2ExpirationMs,
            Clock clock) {
        if (stage1ExpirationMs <= 0 || stage2ExpirationMs <= 0) {
            throw new IllegalArgumentException("JWT expiration durations must be positive");
        }
        this.signingKey = initSigningKey(base64Secret);
        this.stage1ExpirationMs = stage1ExpirationMs;
        this.stage2ExpirationMs = stage2ExpirationMs;
        this.clock = clock;
        this.jwtParser = Jwts.parser()
                .verifyWith(this.signingKey)
                .clock(() -> Date.from(this.clock.instant()))
                .build();
        log.info("Initialized JwtTokenFactory (alg=HS256, stage1ExpirationMs={}, stage2ExpirationMs={})",
                stage1ExpirationMs, stage2ExpirationMs);
    }

    private static SecretKey initSigningKey(String base64Secret) {
        if (base64Secret == null || base64Secret.isBlank()) {
            throw new IllegalArgumentException("JWT secret property 'finops.security.jwt-secret' must not be blank");
        }
        byte[] keyBytes;
        try {
            keyBytes = Decoders.BASE64.decode(base64Secret.trim());
        } catch (DecodingException | IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid Base64 format for JWT secret", e);
        }
        if (keyBytes.length < MIN_HMAC_KEY_BYTES) {
            throw new IllegalArgumentException(
                    "HMAC-SHA256 requires at least a 32-byte (256-bit) key, but got " + keyBytes.length + " bytes"
            );
        }
        return Keys.hmacShaKeyFor(keyBytes);
    }

    /**
     * Generates a short-lived {@link AuthStage#STAGE_1} JWT (default 5 minutes) for 2FA completion.
     */
    public String generateStage1Token(AppUser user) {
        return generateToken(user, AuthStage.STAGE_1);
    }

    /**
     * Generates a full-access {@link AuthStage#STAGE_2} JWT (default 30 minutes) after 2FA verification.
     */
    public String generateStage2Token(AppUser user) {
        return generateToken(user, AuthStage.STAGE_2);
    }

    /**
     * Generates a signed HS256 JWT for the given user and {@link AuthStage}.
     */
    public String generateToken(AppUser user, AuthStage stage) {
        if (user == null || user.getUsername() == null || user.getUsername().isBlank() || user.getRole() == null) {
            throw new IllegalArgumentException("User, username, and role are required to issue a JWT");
        }
        if (stage == null) {
            throw new IllegalArgumentException("AuthStage must not be null");
        }

        long ttlMs = (stage == AuthStage.STAGE_1) ? stage1ExpirationMs : stage2ExpirationMs;
        Instant now = clock.instant();
        Instant expiresAt = now.plusMillis(ttlMs);

        String token = Jwts.builder()
                .issuer(ISSUER)
                .subject(user.getUsername())
                .claim(CLAIM_USER_ID, user.getId())
                .claim(CLAIM_ROLE, user.getRole().name())
                .claim(CLAIM_STAGE, stage.name())
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiresAt))
                .signWith(signingKey, Jwts.SIG.HS256)
                .compact();

        log.debug("Issued {} JWT for user={} (role={}, expiresAt={})",
                stage, user.getUsername(), user.getRole(), expiresAt);
        return token;
    }

    /**
     * Validates the JWT signature and expiration and returns its {@link Claims}.
     */
    public Claims parseClaims(String token) {
        if (token == null || token.isBlank()) {
            log.warn("Rejected blank JWT token");
            throw new MalformedJwtException("JWT token must not be blank");
        }
        try {
            Claims claims = jwtParser.parseSignedClaims(token.trim()).getPayload();
            log.debug("Verified JWT for subject={} (stage={})",
                    claims.getSubject(), claims.get(CLAIM_STAGE, String.class));
            return claims;
        } catch (JwtException e) {
            log.warn("JWT validation failed ({}): {}", e.getClass().getSimpleName(), e.getMessage());
            throw e;
        }
    }

    public String extractUsername(Claims claims) {
        return claims.getSubject();
    }

    public Long extractUserId(Claims claims) {
        Number userId = claims.get(CLAIM_USER_ID, Number.class);
        return userId != null ? userId.longValue() : null;
    }

    public Role extractRole(Claims claims) {
        String roleClaim = claims.get(CLAIM_ROLE, String.class);
        if (roleClaim == null || roleClaim.isBlank()) {
            throw new MalformedJwtException("JWT missing required 'role' claim");
        }
        try {
            return Role.valueOf(roleClaim);
        } catch (IllegalArgumentException e) {
            throw new MalformedJwtException("JWT contains invalid 'role' claim: " + roleClaim, e);
        }
    }

    public AuthStage extractAuthStage(Claims claims) {
        String stageClaim = claims.get(CLAIM_STAGE, String.class);
        if (stageClaim == null || stageClaim.isBlank()) {
            throw new MalformedJwtException("JWT missing required 'stage' claim");
        }
        try {
            return AuthStage.valueOf(stageClaim);
        } catch (IllegalArgumentException e) {
            throw new MalformedJwtException("JWT contains invalid 'stage' claim: " + stageClaim, e);
        }
    }
}
