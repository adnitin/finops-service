package com.finops.ingestion.storage;

import com.finops.common.exception.ResourceNotFoundException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.PathResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Local filesystem implementation of {@link StorageService} active when the {@code aws} profile
 * is not enabled. Enforces strict {@link Path#normalize()} path-traversal protection against the
 * configured staging root directory.
 */
@Slf4j
@Service
@Profile("!aws")
public class LocalDiskStorageService implements StorageService {

    private final Path stagingRoot;

    public LocalDiskStorageService(StorageProperties storageProperties) {
        if (storageProperties == null || storageProperties.getLocalStagingDir() == null
                || storageProperties.getLocalStagingDir().isBlank()) {
            throw new IllegalArgumentException("StorageProperties localStagingDir must not be blank");
        }
        this.stagingRoot = Path.of(storageProperties.getLocalStagingDir()).toAbsolutePath().normalize();
        try {
            Files.createDirectories(this.stagingRoot);
            log.info("Initialized LocalDiskStorageService with stagingRoot={}", this.stagingRoot);
        } catch (IOException e) {
            log.error("Failed to initialize staging directory {}: {}", this.stagingRoot, e.getMessage());
            throw new IllegalStateException("Failed to initialize local staging directory: " + this.stagingRoot, e);
        }
    }

    @Override
    public Path store(String relativePath, InputStream content) {
        if (content == null) {
            throw new IllegalArgumentException("File content stream must not be null");
        }
        Path targetPath = resolveSafePath(relativePath);
        try {
            Path parent = targetPath.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            long bytesCopied = Files.copy(content, targetPath, StandardCopyOption.REPLACE_EXISTING);
            log.info("Stored staged file at {} ({} bytes)", targetPath, bytesCopied);
            return targetPath;
        } catch (IOException e) {
            log.error("Failed to store file at {}: {}", targetPath, e.getMessage());
            throw new IllegalStateException("Failed to store staged file: " + relativePath, e);
        }
    }

    @Override
    public Resource loadAsResource(String relativePath) {
        Path targetPath = resolveSafePath(relativePath);
        if (!Files.exists(targetPath) || !Files.isRegularFile(targetPath)) {
            log.warn("Requested staged resource not found: {}", relativePath);
            throw new ResourceNotFoundException("Staged file not found: " + relativePath);
        }
        log.debug("Loaded staged resource from {}", targetPath);
        return new PathResource(targetPath);
    }

    @Override
    public InputStream openStream(String relativePath) throws IOException {
        Path targetPath = resolveSafePath(relativePath);
        if (!Files.exists(targetPath) || !Files.isRegularFile(targetPath)) {
            log.warn("Requested staged stream not found: {}", relativePath);
            throw new ResourceNotFoundException("Staged file not found: " + relativePath);
        }
        log.debug("Opened input stream for staged file {}", targetPath);
        return Files.newInputStream(targetPath);
    }

    @Override
    public boolean exists(String relativePath) {
        Path targetPath = resolveSafePath(relativePath);
        boolean exists = Files.exists(targetPath) && Files.isRegularFile(targetPath);
        log.debug("Checked existence of staged file {} -> {}", targetPath, exists);
        return exists;
    }

    @Override
    public boolean delete(String relativePath) {
        Path targetPath = resolveSafePath(relativePath);
        try {
            boolean deleted = Files.deleteIfExists(targetPath);
            log.info("Deleted staged file {} (existed={})", targetPath, deleted);
            return deleted;
        } catch (IOException e) {
            log.error("Failed to delete staged file {}: {}", targetPath, e.getMessage());
            throw new IllegalStateException("Failed to delete staged file: " + relativePath, e);
        }
    }

    /**
     * Resolves {@code relativePath} against {@code stagingRoot} and normalizes the result,
     * rejecting null/blank inputs, null bytes, absolute paths, and any {@code ..} traversal outside root.
     */
    Path resolveSafePath(String relativePath) {
        if (relativePath == null || relativePath.isBlank() || relativePath.indexOf('\0') >= 0) {
            log.warn("Rejected invalid storage path: '{}'", relativePath);
            throw new IllegalArgumentException("Storage path must be non-blank and valid");
        }
        if (relativePath.startsWith("/") || relativePath.startsWith("\\")) {
            log.warn("Rejected root-relative/absolute storage path attempt: {}", relativePath);
            throw new IllegalArgumentException("Absolute or root-relative paths are not allowed: " + relativePath);
        }

        Path candidate = Path.of(relativePath);
        if (candidate.isAbsolute()) {
            log.warn("Rejected absolute storage path attempt: {}", relativePath);
            throw new IllegalArgumentException("Absolute paths are not allowed: " + relativePath);
        }

        Path normalizedTarget = stagingRoot.resolve(candidate).normalize();
        if (!normalizedTarget.startsWith(stagingRoot) || normalizedTarget.equals(stagingRoot)) {
            log.warn("Rejected path traversal attempt: '{}' resolved to '{}'", relativePath, normalizedTarget);
            throw new IllegalArgumentException("Path traversal outside staging directory is not allowed: " + relativePath);
        }
        return normalizedTarget;
    }

    public Path getStagingRoot() {
        return stagingRoot;
    }
}
