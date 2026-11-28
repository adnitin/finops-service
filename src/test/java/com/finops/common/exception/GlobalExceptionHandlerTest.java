package com.finops.common.exception;

import com.finops.common.filter.CorrelationIdFilter;
import io.jsonwebtoken.ExpiredJwtException;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class GlobalExceptionHandlerTest {

    private static final String TEST_CORRELATION_ID = "corr-1234-5678";

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .standaloneSetup(new TestController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        MDC.put(CorrelationIdFilter.CORRELATION_ID_MDC_KEY, TEST_CORRELATION_ID);
    }

    @AfterEach
    void tearDown() {
        MDC.clear();
    }

    @Test
    @DisplayName("Validation errors should return 400 ProblemDetail with field errors, correlationId, and timestamp")
    void shouldReturn400ForValidationFailure() throws Exception {
        mockMvc.perform(post("/test/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Validation Failed"))
                .andExpect(jsonPath("$.instance").value("/test/validate"))
                .andExpect(jsonPath("$.correlationId").value(TEST_CORRELATION_ID))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.errors.username").exists());
    }

    @Test
    @DisplayName("ConstraintViolationException should return 400 ProblemDetail")
    void shouldReturn400ForConstraintViolation() throws Exception {
        mockMvc.perform(get("/test/constraint").param("count", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Validation Failed"))
                .andExpect(jsonPath("$.correlationId").value(TEST_CORRELATION_ID))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.errors").isMap());
    }

    @Test
    @DisplayName("JWT expiration should return 401 ProblemDetail")
    void shouldReturn401ForJwtException() throws Exception {
        mockMvc.perform(get("/test/jwt-expired"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.title").value("Unauthorized"))
                .andExpect(jsonPath("$.correlationId").value(TEST_CORRELATION_ID))
                .andExpect(jsonPath("$.timestamp").isNotEmpty());
    }

    @Test
    @DisplayName("Spring Security AuthenticationException should return 401 ProblemDetail")
    void shouldReturn401ForAuthenticationException() throws Exception {
        mockMvc.perform(get("/test/bad-credentials"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.title").value("Unauthorized"))
                .andExpect(jsonPath("$.correlationId").value(TEST_CORRELATION_ID));
    }

    @Test
    @DisplayName("Spring Security AccessDeniedException should return 403 ProblemDetail")
    void shouldReturn403ForAccessDeniedException() throws Exception {
        mockMvc.perform(get("/test/forbidden"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.title").value("Forbidden"))
                .andExpect(jsonPath("$.correlationId").value(TEST_CORRELATION_ID))
                .andExpect(jsonPath("$.timestamp").isNotEmpty());
    }

    @Test
    @DisplayName("DuplicateBatchException should return 409 ProblemDetail")
    void shouldReturn409ForDuplicateBatch() throws Exception {
        mockMvc.perform(get("/test/duplicate-batch"))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.title").value("Duplicate Batch"))
                .andExpect(jsonPath("$.detail").value("Batch already uploaded"))
                .andExpect(jsonPath("$.correlationId").value(TEST_CORRELATION_ID))
                .andExpect(jsonPath("$.timestamp").isNotEmpty());
    }

    @Test
    @DisplayName("MaxUploadSizeExceededException should return 413 ProblemDetail")
    void shouldReturn413ForMaxUploadSizeExceeded() throws Exception {
        mockMvc.perform(get("/test/upload-too-large"))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(413))
                .andExpect(jsonPath("$.title").value("Payload Too Large"))
                .andExpect(jsonPath("$.correlationId").value(TEST_CORRELATION_ID))
                .andExpect(jsonPath("$.timestamp").isNotEmpty());
    }

    @Test
    @DisplayName("RateLimitExceededException should return 429 ProblemDetail with Retry-After header")
    void shouldReturn429ForRateLimitExceeded() throws Exception {
        mockMvc.perform(get("/test/rate-limit"))
                .andExpect(status().isTooManyRequests())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "42"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.title").value("Too Many Requests"))
                .andExpect(jsonPath("$.retryAfterSeconds").value(42))
                .andExpect(jsonPath("$.correlationId").value(TEST_CORRELATION_ID))
                .andExpect(jsonPath("$.timestamp").isNotEmpty());
    }

    @Test
    @DisplayName("ResourceNotFoundException should return 404 ProblemDetail")
    void shouldReturn404ForResourceNotFound() throws Exception {
        mockMvc.perform(get("/test/not-found"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.title").value("Resource Not Found"))
                .andExpect(jsonPath("$.detail").value("Invoice INV-999 not found"))
                .andExpect(jsonPath("$.correlationId").value(TEST_CORRELATION_ID))
                .andExpect(jsonPath("$.timestamp").isNotEmpty());
    }

    @Test
    @DisplayName("Unhandled exceptions should return masked 500 ProblemDetail without internal details")
    void shouldMaskUnhandled500Errors() throws Exception {
        String responseBody = mockMvc.perform(get("/test/internal-error"))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.title").value("Internal Server Error"))
                .andExpect(jsonPath("$.detail", not(containsString("secret-db-password"))))
                .andExpect(jsonPath("$.correlationId").value(TEST_CORRELATION_ID))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(responseBody).doesNotContain("secret-db-password");
    }

    @Test
    @DisplayName("Should fallback to X-Correlation-ID header when MDC is empty and produce valid ISO timestamp")
    void shouldFallbackToHeaderCorrelationIdWhenMdcIsMissing() throws Exception {
        MDC.clear();

        String body = mockMvc.perform(get("/test/not-found")
                        .header(CorrelationIdFilter.CORRELATION_ID_HEADER, "hdr-999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.correlationId").value("hdr-999"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(body).contains("hdr-999");
        // Ensure timestamp parses as Instant cleanly
        String ts = com.jayway.jsonpath.JsonPath.read(body, "$.timestamp");
        assertThat(Instant.parse(ts)).isNotNull();
    }

    @RestController
    @RequestMapping("/test")
    @Validated
    static class TestController {

        @PostMapping("/validate")
        String validate(@Valid @RequestBody SampleRequest request) {
            return request.username();
        }

        @GetMapping("/constraint")
        String constraint(@RequestParam @Min(1) int count) {
            throw new ConstraintViolationException("count must be >= 1", java.util.Set.of());
        }

        @GetMapping("/jwt-expired")
        String jwtExpired() {
            throw new ExpiredJwtException(null, null, "JWT expired");
        }

        @GetMapping("/bad-credentials")
        String badCredentials() {
            throw new BadCredentialsException("Bad credentials");
        }

        @GetMapping("/forbidden")
        String forbidden() {
            throw new AccessDeniedException("Denied");
        }

        @GetMapping("/duplicate-batch")
        String duplicateBatch() {
            throw new DuplicateBatchException("Batch already uploaded");
        }

        @GetMapping("/upload-too-large")
        String uploadTooLarge() {
            throw new MaxUploadSizeExceededException(50_000_000L);
        }

        @GetMapping("/rate-limit")
        String rateLimit() {
            throw new RateLimitExceededException("Rate limit exceeded", 42L);
        }

        @GetMapping("/not-found")
        String notFound() {
            throw new ResourceNotFoundException("Invoice INV-999 not found");
        }

        @GetMapping("/internal-error")
        String internalError() {
            throw new IllegalStateException("Connection failed with secret-db-password");
        }
    }

    record SampleRequest(@NotBlank(message = "username is required") String username) {
    }
}
