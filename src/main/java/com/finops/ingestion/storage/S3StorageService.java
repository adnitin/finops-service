package com.finops.ingestion.storage;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;

/**
 * Cloud-ready Amazon S3 adapter skeleton implementing {@link StorageService} for the {@code aws} profile.
 *
 * <p>To activate in production on AWS, add the AWS SDK v2 S3 dependency (or Spring Cloud AWS S3)
 * and wire {@code S3Client} calls into each method below.
 */
@Slf4j
@Service
@Profile("aws")
public class S3StorageService implements StorageService {

    private final String bucketName;
    private final String keyPrefix;

    public S3StorageService(
            @Value("${finops.storage.s3.bucket:finops-staging}") String bucketName,
            @Value("${finops.storage.s3.prefix:staging}") String keyPrefix) {
        this.bucketName = bucketName;
        this.keyPrefix = normalizePrefix(keyPrefix);
        log.info("Initialized S3StorageService adapter skeleton (bucket={}, keyPrefix={})",
                this.bucketName, this.keyPrefix);
    }

    @Override
    public Path store(String relativePath, InputStream content) {
        if (content == null) {
            throw new IllegalArgumentException("File content stream must not be null");
        }
        String objectKey = buildObjectKey(relativePath);
        log.warn("S3StorageService.store invoked for s3://{}/{} (adapter skeleton not yet wired to S3Client)",
                bucketName, objectKey);
        throw new UnsupportedOperationException(
                "S3StorageService requires AWS SDK S3Client configuration for storing s3://"
                        + bucketName + "/" + objectKey);
    }

    @Override
    public Resource loadAsResource(String relativePath) {
        String objectKey = buildObjectKey(relativePath);
        log.warn("S3StorageService.loadAsResource invoked for s3://{}/{} (adapter skeleton not yet wired to S3Client)",
                bucketName, objectKey);
        throw new UnsupportedOperationException(
                "S3StorageService requires AWS SDK S3Client configuration for reading s3://"
                        + bucketName + "/" + objectKey);
    }

    @Override
    public InputStream openStream(String relativePath) throws IOException {
        String objectKey = buildObjectKey(relativePath);
        log.warn("S3StorageService.openStream invoked for s3://{}/{} (adapter skeleton not yet wired to S3Client)",
                bucketName, objectKey);
        throw new UnsupportedOperationException(
                "S3StorageService requires AWS SDK S3Client configuration for streaming s3://"
                        + bucketName + "/" + objectKey);
    }

    @Override
    public boolean exists(String relativePath) {
        String objectKey = buildObjectKey(relativePath);
        log.warn("S3StorageService.exists invoked for s3://{}/{} (adapter skeleton not yet wired to S3Client)",
                bucketName, objectKey);
        throw new UnsupportedOperationException(
                "S3StorageService requires AWS SDK S3Client configuration for checking s3://"
                        + bucketName + "/" + objectKey);
    }

    @Override
    public boolean delete(String relativePath) {
        String objectKey = buildObjectKey(relativePath);
        log.warn("S3StorageService.delete invoked for s3://{}/{} (adapter skeleton not yet wired to S3Client)",
                bucketName, objectKey);
        throw new UnsupportedOperationException(
                "S3StorageService requires AWS SDK S3Client configuration for deleting s3://"
                        + bucketName + "/" + objectKey);
    }

    String buildObjectKey(String relativePath) {
        if (relativePath == null || relativePath.isBlank() || relativePath.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("Storage path must be non-blank and valid");
        }
        String sanitized = relativePath.replace('\\', '/').trim();
        if (sanitized.startsWith("/") || sanitized.contains("..")) {
            throw new IllegalArgumentException("Invalid S3 object key path: " + relativePath);
        }
        return keyPrefix.isEmpty() ? sanitized : keyPrefix + "/" + sanitized;
    }

    private static String normalizePrefix(String prefix) {
        if (prefix == null || prefix.isBlank()) {
            return "";
        }
        return prefix.replace('\\', '/').replaceAll("^/+|/+$", "");
    }
}
