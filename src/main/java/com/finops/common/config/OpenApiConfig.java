package com.finops.common.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Springdoc OpenAPI 3 configuration defining FinOps API metadata and the HTTP Bearer JWT
 * {@link SecurityScheme} for Swagger UI authorization.
 */
@Slf4j
@Configuration
public class OpenApiConfig {

    public static final String BEARER_AUTH_SCHEME = "bearerAuth";

    @Bean
    public OpenAPI finOpsOpenAPI() {
        log.info("Initializing Springdoc OpenAPI specification with '{}' HTTP Bearer JWT scheme", BEARER_AUTH_SCHEME);

        return new OpenAPI()
                .info(new Info()
                        .title("FinOps — Automated B2B Invoice & AR Reconciliation API")
                        .version("0.1.0")
                        .description("REST API for two-stage 2FA authentication, idempotent CSV batch ingestion, "
                                + "fault-tolerant Spring Batch AR reconciliation, discrepancy quarantine resolution, "
                                + "and read-only client ledger queries.")
                        .contact(new Contact()
                                .name("FinOps Engineering")
                                .email("finops-support@example.com"))
                        .license(new License()
                                .name("Proprietary")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER_AUTH_SCHEME))
                .components(new Components()
                        .addSecuritySchemes(BEARER_AUTH_SCHEME, new SecurityScheme()
                                .name(BEARER_AUTH_SCHEME)
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")
                                .description("Supply a Stage 1 JWT for /api/v1/auth/2fa/verify or a Stage 2 "
                                        + "full-access JWT for protected FinOps endpoints.")));
    }
}
