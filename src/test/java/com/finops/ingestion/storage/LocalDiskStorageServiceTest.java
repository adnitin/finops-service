package com.finops.ingestion.storage;

import com.finops.common.exception.ResourceNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.Resource;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalDiskStorageServiceTest {

    @TempDir
    Path tempDir;

    private LocalDiskStorageService storageService;

    @BeforeEach
    void setUp() {
        StorageProperties properties = new StorageProperties();
        properties.setLocalStagingDir(tempDir.toString());
        storageService = new LocalDiskStorageService(properties);
    }

    @Test
    @DisplayName("Should store, inspect, load as Resource, and stream file inside @TempDir staging root")
    void shouldStoreAndLoadFileSafely() throws Exception {
        String csvContent = "invoice_number,amount\nINV-001,100.00\n";
        ByteArrayInputStream input = new ByteArrayInputStream(csvContent.getBytes(StandardCharsets.UTF_8));

        Path storedPath = storageService.store("batches/2026/batch-1.csv", input);

        assertThat(storedPath).isEqualTo(tempDir.toAbsolutePath().normalize().resolve("batches/2026/batch-1.csv"));
        assertThat(Files.exists(storedPath)).isTrue();
        assertThat(storageService.exists("batches/2026/batch-1.csv")).isTrue();

        Resource resource = storageService.loadAsResource("batches/2026/batch-1.csv");
        assertThat(resource.exists()).isTrue();
        try (InputStream resourceStream = resource.getInputStream()) {
            assertThat(new String(resourceStream.readAllBytes(), StandardCharsets.UTF_8)).isEqualTo(csvContent);
        }

        try (InputStream opened = storageService.openStream("batches/2026/batch-1.csv")) {
            assertThat(new String(opened.readAllBytes(), StandardCharsets.UTF_8)).isEqualTo(csvContent);
        }
    }

    @Test
    @DisplayName("Should normalize safe internal relative segments inside staging root")
    void shouldAllowSafeNormalizedRelativeSegments() {
        ByteArrayInputStream input = new ByteArrayInputStream("data".getBytes(StandardCharsets.UTF_8));

        Path storedPath = storageService.store("batches/../safe-file.csv", input);

        assertThat(storedPath).isEqualTo(tempDir.toAbsolutePath().normalize().resolve("safe-file.csv"));
        assertThat(storageService.exists("safe-file.csv")).isTrue();
    }

    @Test
    @DisplayName("Should delete stored file and return false when already absent")
    void shouldDeleteStoredFile() {
        storageService.store("to-delete.csv", new ByteArrayInputStream("x".getBytes(StandardCharsets.UTF_8)));

        assertThat(storageService.delete("to-delete.csv")).isTrue();
        assertThat(storageService.exists("to-delete.csv")).isFalse();
        assertThat(storageService.delete("to-delete.csv")).isFalse();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            "   ",
            ".",
            "..",
            "../outside.csv",
            "../../etc/passwd",
            "batches/../../outside.csv",
            "..\\..\\outside.csv",
            "/etc/passwd",
            "\\Windows\\System32\\drivers\\etc\\hosts",
            "bad\0name.csv"
    })
    @DisplayName("Should block path-traversal, absolute, and invalid paths across all operations")
    void shouldRejectPathTraversalAttempts(String unsafePath) {
        ByteArrayInputStream payload = new ByteArrayInputStream("evil".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> storageService.store(unsafePath, payload))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storageService.loadAsResource(unsafePath))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storageService.openStream(unsafePath))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storageService.exists(unsafePath))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storageService.delete(unsafePath))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(Files.exists(tempDir.getParent().resolve("outside.csv"))).isFalse();
    }

    @Test
    @DisplayName("Should throw ResourceNotFoundException when loading or streaming a missing file")
    void shouldThrowResourceNotFoundForMissingFile() {
        assertThatThrownBy(() -> storageService.loadAsResource("missing.csv"))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> storageService.openStream("missing.csv"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("Should bind LocalDiskStorageService only when aws profile is inactive")
    void shouldRespectNotAwsProfile() {
        ApplicationContextRunner baseRunner = new ApplicationContextRunner()
                .withPropertyValues("finops.storage.local-staging-dir=" + tempDir.toString())
                .withUserConfiguration(StorageProperties.class, LocalDiskStorageService.class);

        baseRunner.run(context -> {
            assertThat(context).hasSingleBean(StorageService.class);
            assertThat(context.getBean(StorageService.class)).isInstanceOf(LocalDiskStorageService.class);
        });

        baseRunner.withPropertyValues("spring.profiles.active=aws")
                .run(context -> assertThat(context).doesNotHaveBean(StorageService.class));
    }
}
