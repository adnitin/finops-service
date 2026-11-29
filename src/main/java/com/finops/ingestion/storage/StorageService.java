package com.finops.ingestion.storage;

import org.springframework.core.io.Resource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;

/**
 * Abstraction for storing and retrieving staged ingestion CSV files across environments
 * (e.g., local disk staging vs. cloud object storage).
 */
public interface StorageService {

    /**
     * Stores the given stream under a safe relative path within the configured storage root.
     *
     * @param relativePath relative file path or key (must not escape storage root)
     * @param content      input stream of file contents
     * @return normalized path or location handle of the stored file
     */
    Path store(String relativePath, InputStream content);

    /**
     * Loads a previously stored file as a Spring {@link Resource}.
     *
     * @param relativePath relative file path or key
     * @return readable {@link Resource}
     */
    Resource loadAsResource(String relativePath);

    /**
     * Opens an {@link InputStream} for reading a stored file.
     *
     * @param relativePath relative file path or key
     * @return open {@link InputStream}
     * @throws IOException if opening the stream fails
     */
    InputStream openStream(String relativePath) throws IOException;

    /**
     * Checks whether a stored file exists at the given relative path.
     */
    boolean exists(String relativePath);

    /**
     * Deletes a stored file if it exists.
     *
     * @return {@code true} if the file existed and was deleted
     */
    boolean delete(String relativePath);
}
