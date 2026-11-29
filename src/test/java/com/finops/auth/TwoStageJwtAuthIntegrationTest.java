package com.finops.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.finops.AbstractPostgresIntegrationTest;
import com.finops.auth.dto.AuthTokenResponse;
import com.finops.auth.dto.LoginRequest;
import com.finops.auth.dto.RegisterRequest;
import com.finops.auth.dto.RegisterResponse;
import com.finops.auth.dto.VerifyOtpRequest;
import com.finops.auth.entity.Role;
import com.finops.auth.security.AuthStage;
import com.finops.ledger.entity.Client;
import com.finops.ledger.repository.ClientRepository;
import dev.samstevens.totp.code.DefaultCodeGenerator;
import dev.samstevens.totp.code.HashingAlgorithm;
import dev.samstevens.totp.time.SystemTimeProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.util.UriComponentsBuilder;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TwoStageJwtAuthIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final long TOTP_PERIOD_SECONDS = 30L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ClientRepository clientRepository;

    @Test
    @DisplayName("Should enforce register -> login -> STAGE_1 rejected (403) -> 2FA verify -> STAGE_2 accepted")
    void shouldEnforceTwoStageJwtAuthFlowEndToEnd() throws Exception {
        String uniqueSuffix = UUID.randomUUID().toString().substring(0, 8);
        String username = "analyst_" + uniqueSuffix;
        String password = "FinOpsStrong!2026";
        String clientCode = "CLIENT-" + uniqueSuffix.toUpperCase();

        clientRepository.save(Client.builder()
                .clientCode(clientCode)
                .companyName("Acme Integration Corp")
                .billingEmail("billing-" + uniqueSuffix + "@acme.test")
                .creditLimit(new BigDecimal("100000.00"))
                .build());

        // 1. Register user and receive TOTP provisioning URI
        RegisterRequest registerRequest = new RegisterRequest(username, password, Role.ROLE_FINANCE_ANALYST);
        MvcResult registerResult = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(registerRequest)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.username").value(username))
                .andExpect(jsonPath("$.role").value(Role.ROLE_FINANCE_ANALYST.name()))
                .andExpect(jsonPath("$.twoFactorEnabled").value(false))
                .andReturn();

        RegisterResponse registerResponse = objectMapper.readValue(
                registerResult.getResponse().getContentAsString(),
                RegisterResponse.class
        );
        assertThat(registerResponse.qrCodeBase64()).isNotBlank();
        assertThat(registerResponse.otpAuthUri()).startsWith("otpauth://totp/");

        String totpSecret = UriComponentsBuilder.fromUriString(registerResponse.otpAuthUri())
                .build()
                .getQueryParams()
                .getFirst("secret");
        assertThat(totpSecret).isNotBlank();

        // 2. Stage 1 login with username & password
        LoginRequest loginRequest = new LoginRequest(username, password);
        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(loginRequest)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stage").value(AuthStage.STAGE_1.name()))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andReturn();

        AuthTokenResponse stage1Auth = objectMapper.readValue(
                loginResult.getResponse().getContentAsString(),
                AuthTokenResponse.class
        );
        assertThat(stage1Auth.token()).isNotBlank();

        // 3. STAGE_1 token must be rejected (403 Forbidden) on protected endpoints
        mockMvc.perform(get("/api/v1/clients/{clientCode}/ledger", clientCode)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + stage1Auth.token()))
                .andExpect(status().isForbidden());

        // 4. Verify 6-digit TOTP with STAGE_1 token to exchange for STAGE_2 token
        long currentBucket = Math.floorDiv(new SystemTimeProvider().getTime(), TOTP_PERIOD_SECONDS);
        String validOtp = new DefaultCodeGenerator(HashingAlgorithm.SHA1, 6)
                .generate(totpSecret, currentBucket);

        VerifyOtpRequest verifyOtpRequest = new VerifyOtpRequest(validOtp);
        MvcResult verifyResult = mockMvc.perform(post("/api/v1/auth/2fa/verify")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + stage1Auth.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(verifyOtpRequest)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stage").value(AuthStage.STAGE_2.name()))
                .andExpect(jsonPath("$.twoFactorEnabled").value(true))
                .andExpect(jsonPath("$.role").value(Role.ROLE_FINANCE_ANALYST.name()))
                .andReturn();

        AuthTokenResponse stage2Auth = objectMapper.readValue(
                verifyResult.getResponse().getContentAsString(),
                AuthTokenResponse.class
        );
        assertThat(stage2Auth.token()).isNotBlank();

        // 5. STAGE_2 token must be accepted on protected endpoints
        mockMvc.perform(get("/api/v1/clients/{clientCode}/ledger", clientCode)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + stage2Auth.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clientCode").value(clientCode))
                .andExpect(jsonPath("$.companyName").value("Acme Integration Corp"));
    }
}
