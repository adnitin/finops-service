package com.finops.ingestion.storage;

import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

/**
 * Configuration properties for FinOps CSV ingestion file staging under {@code finops.storage}.
 */
@Getter
@Setter
@Component
@Validated
@ConfigurationProperties(prefix = "finops.storage")
public class StorageProperties {

    @NotBlank(message = "finops.storage.local-staging-dir must not be blank")
    private String localStagingDir = "./staging";
}
