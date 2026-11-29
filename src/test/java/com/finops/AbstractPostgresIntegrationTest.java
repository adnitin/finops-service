package com.finops;

import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.nio.file.Path;

/**
 * Base class for full-stack Spring Boot integration tests backed by a real PostgreSQL 16
 * Testcontainers 2.0.5 instance wired via Spring Boot {@link ServiceConnection}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public abstract class AbstractPostgresIntegrationTest {

    @TempDir
    static Path tempStagingDir;

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine")
            .withDatabaseName("finops_test")
            .withUsername("finops_test")
            .withPassword("finops_test_password");

    @DynamicPropertySource
    static void configureIntegrationProperties(DynamicPropertyRegistry registry) {
        registry.add("finops.storage.local-staging-dir", () -> tempStagingDir.toAbsolutePath().toString());
    }
}
