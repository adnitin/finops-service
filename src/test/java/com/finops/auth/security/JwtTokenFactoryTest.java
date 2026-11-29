package com.finops.auth.security;

import com.finops.auth.entity.AppUser;
import com.finops.auth.entity.Role;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwsHeader;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.MalformedJwtException;
import io.jsonwebtoken.security.Keys;
import io.jsonwebtoken.security.SignatureException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtTokenFactoryTest {

    // 46-byte dev Base64 secret matching application.yml default
    private static final String VALID_BASE64_SECRET =
            "Zmlub3BzLWRldi1qd3Qtc2VjcmV0LWtleS0yNTYtYml0cy1taW5pbXVtLTIwMjY=";
    private static final String OTHER_BASE64_SECRET =
            Base64.getEncoder().encodeToString("another-super-secret-256-bit-signing-key-2026".getBytes(StandardCharsets.UTF_8));

    private static final long FIVE_MINUTES_MS = 300_000L;
    private static final long THIRTY_MINUTES_MS = 1_800_000L;

    private MutableClock mutableClock;
    private JwtTokenFactory jwtTokenFactory;
    private AppUser testUser;

    @BeforeEach
    void setUp() {
        mutableClock = new MutableClock(Instant.parse("2026-11-29T05:30:00Z"));
        jwtTokenFactory = new JwtTokenFactory(
                VALID_BASE64_SECRET,
                FIVE_MINUTES_MS,
                THIRTY_MINUTES_MS,
                mutableClock
        );
        testUser = AppUser.builder()
                .id(42L)
                .username("analyst@finops.com")
                .passwordHash("encoded-hash")
                .totpSecret("JBSWY3DPEHPK3PXP")
                .twoFactorEnabled(true)
                .role(Role.ROLE_FINANCE_ANALYST)
                .build();
    }

    @Test
    @DisplayName("Should generate HS256 STAGE_1 token with 5-minute TTL and expected claims")
    void shouldGenerateStage1TokenWith5MinuteExpiration() {
        String token = jwtTokenFactory.generateStage1Token(testUser);

        Claims claims = jwtTokenFactory.parseClaims(token);
        assertThat(jwtTokenFactory.extractUsername(claims)).isEqualTo("analyst@finops.com");
        assertThat(jwtTokenFactory.extractUserId(claims)).isEqualTo(42L);
        assertThat(jwtTokenFactory.extractRole(claims)).isEqualTo(Role.ROLE_FINANCE_ANALYST);
        assertThat(jwtTokenFactory.extractAuthStage(claims)).isEqualTo(AuthStage.STAGE_1);
        assertThat(claims.getExpiration().getTime() - claims.getIssuedAt().getTime())
                .isEqualTo(FIVE_MINUTES_MS);

        SecretKey key = Keys.hmacShaKeyFor(Base64.getDecoder().decode(VALID_BASE64_SECRET));
        JwsHeader header = Jwts.parser().verifyWith(key).clock(() -> java.util.Date.from(mutableClock.instant()))
                .build().parseSignedClaims(token).getHeader();
        assertThat(header.getAlgorithm()).isEqualTo("HS256");
    }

    @Test
    @DisplayName("Should generate HS256 STAGE_2 token with 30-minute TTL and expected claims")
    void shouldGenerateStage2TokenWith30MinuteExpiration() {
        String token = jwtTokenFactory.generateStage2Token(testUser);

        Claims claims = jwtTokenFactory.parseClaims(token);
        assertThat(jwtTokenFactory.extractUsername(claims)).isEqualTo("analyst@finops.com");
        assertThat(jwtTokenFactory.extractUserId(claims)).isEqualTo(42L);
        assertThat(jwtTokenFactory.extractRole(claims)).isEqualTo(Role.ROLE_FINANCE_ANALYST);
        assertThat(jwtTokenFactory.extractAuthStage(claims)).isEqualTo(AuthStage.STAGE_2);
        assertThat(claims.getExpiration().getTime() - claims.getIssuedAt().getTime())
                .isEqualTo(THIRTY_MINUTES_MS);
    }

    @Test
    @DisplayName("STAGE_1 token should be valid before 5 minutes and expire after 5 minutes")
    void shouldExpireStage1TokenAfter5Minutes() {
        String stage1Token = jwtTokenFactory.generateStage1Token(testUser);

        mutableClock.advance(Duration.ofMinutes(4).plusSeconds(59));
        assertThat(jwtTokenFactory.extractAuthStage(jwtTokenFactory.parseClaims(stage1Token)))
                .isEqualTo(AuthStage.STAGE_1);

        mutableClock.advance(Duration.ofSeconds(2));
        assertThatThrownBy(() -> jwtTokenFactory.parseClaims(stage1Token))
                .isInstanceOf(ExpiredJwtException.class);
    }

    @Test
    @DisplayName("STAGE_2 token should be valid at 29 minutes and expire after 30 minutes")
    void shouldExpireStage2TokenAfter30Minutes() {
        String stage2Token = jwtTokenFactory.generateStage2Token(testUser);

        mutableClock.advance(Duration.ofMinutes(29));
        assertThat(jwtTokenFactory.extractAuthStage(jwtTokenFactory.parseClaims(stage2Token)))
                .isEqualTo(AuthStage.STAGE_2);

        mutableClock.advance(Duration.ofMinutes(1).plusSeconds(1));
        assertThatThrownBy(() -> jwtTokenFactory.parseClaims(stage2Token))
                .isInstanceOf(ExpiredJwtException.class);
    }

    @Test
    @DisplayName("Should reject tampered tokens and tokens signed with a different key")
    void shouldRejectTamperedOrForeignSignedTokens() {
        String token = jwtTokenFactory.generateStage2Token(testUser);
        String tamperedToken = token.substring(0, token.length() - 2) + "ab";

        assertThatThrownBy(() -> jwtTokenFactory.parseClaims(tamperedToken))
                .isInstanceOf(SignatureException.class);

        JwtTokenFactory otherFactory = new JwtTokenFactory(
                OTHER_BASE64_SECRET, FIVE_MINUTES_MS, THIRTY_MINUTES_MS, mutableClock);
        assertThatThrownBy(() -> otherFactory.parseClaims(token))
                .isInstanceOf(SignatureException.class);
    }

    @Test
    @DisplayName("Should reject invalid/blank tokens and weak or malformed signing keys")
    void shouldRejectInvalidTokensAndWeakSecrets() {
        assertThatThrownBy(() -> jwtTokenFactory.parseClaims(null))
                .isInstanceOf(MalformedJwtException.class);
        assertThatThrownBy(() -> jwtTokenFactory.parseClaims("   "))
                .isInstanceOf(MalformedJwtException.class);
        assertThatThrownBy(() -> jwtTokenFactory.parseClaims("not.a.jwt"))
                .isInstanceOf(MalformedJwtException.class);

        String shortKey = Base64.getEncoder().encodeToString(new byte[16]);
        assertThatThrownBy(() -> new JwtTokenFactory(shortKey, FIVE_MINUTES_MS, THIRTY_MINUTES_MS, mutableClock))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("32-byte");
        assertThatThrownBy(() -> new JwtTokenFactory("   ", FIVE_MINUTES_MS, THIRTY_MINUTES_MS, mutableClock))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("Should bind Spring properties from environment")
    void shouldBindSpringProperties() {
        new ApplicationContextRunner()
                .withPropertyValues(
                        "finops.security.jwt-secret=" + VALID_BASE64_SECRET,
                        "finops.security.stage1-expiration-ms=300000",
                        "finops.security.stage2-expiration-ms=1800000"
                )
                .withUserConfiguration(JwtTokenFactory.class)
                .run(context -> {
                    assertThat(context).hasSingleBean(JwtTokenFactory.class);
                    JwtTokenFactory bean = context.getBean(JwtTokenFactory.class);
                    assertThat(bean.getStage1ExpirationMs()).isEqualTo(300_000L);
                    assertThat(bean.getStage2ExpirationMs()).isEqualTo(1_800_000L);

                    String token = bean.generateStage2Token(testUser);
                    assertThat(bean.extractUsername(bean.parseClaims(token))).isEqualTo("analyst@finops.com");
                });
    }

    private static final class MutableClock extends Clock {
        private Instant current;

        private MutableClock(Instant initial) {
            this.current = initial;
        }

        void advance(Duration duration) {
            this.current = this.current.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }
}
