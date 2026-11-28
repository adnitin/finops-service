package com.finops.common.filter;

import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;

/**
 * IP-based rate-limiting filter using Bucket4j (10 tokens per minute) scoped to {@code /api/v1/auth/**}.
 * Delegates {@link RateLimitExceededException} to Spring's {@link HandlerExceptionResolver}
 * rather than writing a raw servlet error response.
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RateLimitingFilter extends OncePerRequestFilter {

    private static final String AUTH_PATH_PATTERN = "/api/v1/auth/**";
    private static final long TOKENS_PER_MINUTE = 10L;
    private static final Duration REFILL_PERIOD = Duration.ofMinutes(1);
    private static final AntPathMatcher PATH_MATCHER = new AntPathMatcher();

    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();
    private final HandlerExceptionResolver handlerExceptionResolver;

    public RateLimitingFilter(
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver handlerExceptionResolver) {
        this.handlerExceptionResolver = handlerExceptionResolver;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && path.startsWith(contextPath)) {
            path = path.substring(contextPath.length());
        }
        return !PATH_MATCHER.match(AUTH_PATH_PATTERN, path);
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        String clientIp = resolveClientIp(request);
        Bucket bucket = buckets.computeIfAbsent(clientIp, this::createBucketForIp);
        ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);

        if (probe.isConsumed()) {
            response.setHeader("X-Rate-Limit-Remaining", String.valueOf(probe.getRemainingTokens()));
            log.debug("Rate limit allowed for IP={} on {} {} (remainingTokens={})",
                    clientIp, request.getMethod(), request.getRequestURI(), probe.getRemainingTokens());
            filterChain.doFilter(request, response);
            return;
        }

        long retryAfterSeconds = Math.max(1L, (probe.getNanosToWaitForRefill() + 999_999_999L) / 1_000_000_000L);
        response.setHeader("Retry-After", String.valueOf(retryAfterSeconds));
        log.warn("Rate limit exceeded for IP={} on {} {} (retryAfterSeconds={})",
                clientIp, request.getMethod(), request.getRequestURI(), retryAfterSeconds);

        RateLimitExceededException exception = new RateLimitExceededException(
                "Rate limit exceeded for authentication endpoint. Retry after " + retryAfterSeconds + " seconds.",
                retryAfterSeconds
        );
        handlerExceptionResolver.resolveException(request, response, null, exception);
    }

    private Bucket createBucketForIp(String clientIp) {
        log.debug("Creating new rate-limit bucket for IP={} ({} tokens / {})",
                clientIp, TOKENS_PER_MINUTE, REFILL_PERIOD);
        return Bucket.builder()
                .addLimit(limit -> limit.capacity(TOKENS_PER_MINUTE).refillGreedy(TOKENS_PER_MINUTE, REFILL_PERIOD))
                .build();
    }

    private String resolveClientIp(HttpServletRequest request) {
        String forwardedFor = request.getHeader("X-Forwarded-For");
        if (forwardedFor != null && !forwardedFor.isBlank()) {
            return forwardedFor.split(",")[0].trim();
        }
        String remoteAddr = request.getRemoteAddr();
        return (remoteAddr != null && !remoteAddr.isBlank()) ? remoteAddr : "unknown";
    }

    /**
     * Exception raised when an IP exceeds the authentication endpoint rate limit.
     */
    @Getter
    @ResponseStatus(HttpStatus.TOO_MANY_REQUESTS)
    public static class RateLimitExceededException extends RuntimeException {

        private final long retryAfterSeconds;

        public RateLimitExceededException(String message) {
            this(message, 60L);
        }

        public RateLimitExceededException(String message, long retryAfterSeconds) {
            super(message);
            this.retryAfterSeconds = retryAfterSeconds;
        }
    }
}
