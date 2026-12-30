package com.divinecorner.service;

import com.divinecorner.exception.BadRequestException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Customer originals on disk. A file arrives as numbered chunks (parts/&lt;id&gt;/&lt;n&gt;) and is joined into
 * files/&lt;id&gt; at the end. Bytes are only ever copied: nothing here resizes or recompresses.
 */
@Slf4j
@Component
public class CustomerFileStore {

    private final Path parts;
    private final Path files;

    public CustomerFileStore(@Value("${customer-files.dir:${file.upload-dir}/customer-files}") String dir) {
        Path root = Paths.get(dir).toAbsolutePath().normalize();
        this.parts = root.resolve("parts");
        this.files = root.resolve("files");
        try {
            Files.createDirectories(parts);
            Files.createDirectories(files);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not create " + root, e);
        }
    }

    public Path path(UUID id) {
        return files.resolve(id.toString());
    }

    public long freeBytes() {
        try {
            return Files.getFileStore(files).getUsableSpace();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Stores one chunk after checking its length (and hash, when the browser could make one). */
    public void writeChunk(UUID id, int index, int length, String sha256, InputStream in) throws IOException {
        byte[] data = in.readNBytes(length + 1);
        if (data.length != length) {
            throw new BadRequestException("Part " + index + " did not arrive completely");
        }
        if (sha256 != null && !sha256.equalsIgnoreCase(HexFormat.of().formatHex(sha256().digest(data)))) {
            throw new BadRequestException("Part " + index + " was damaged on the way");
        }
        Path dir = Files.createDirectories(parts.resolve(id.toString()));
        Path tmp = Files.createTempFile(dir, "in-", ".tmp");
        try {
            Files.write(tmp, data);
            Files.move(tmp, dir.resolve(String.valueOf(index)), StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    public List<Integer> receivedChunks(UUID id) {
        Path dir = parts.resolve(id.toString());
        if (!Files.isDirectory(dir)) return List.of();
        try (Stream<Path> s = Files.list(dir)) {
            return s.map(p -> p.getFileName().toString()).filter(n -> n.matches("\\d+")).map(Integer::valueOf).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Joins the chunks and returns the SHA-256 of the whole file. */
    public String assemble(UUID id, int totalChunks, long expectedSize) throws IOException {
        Path dir = parts.resolve(id.toString());
        Path tmp = Files.createTempFile(files, "join-", ".tmp");
        try {
            MessageDigest digest = sha256();
            try (OutputStream out = new DigestOutputStream(Files.newOutputStream(tmp), digest)) {
                for (int i = 0; i < totalChunks; i++) Files.copy(dir.resolve(String.valueOf(i)), out);
            }
            if (Files.size(tmp) != expectedSize) {
                throw new BadRequestException("The file did not arrive completely. Please upload it again.");
            }
            Files.move(tmp, path(id), StandardCopyOption.REPLACE_EXISTING);
            return HexFormat.of().formatHex(digest.digest());
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    public void deleteChunks(UUID id) {
        try {
            FileSystemUtils.deleteRecursively(parts.resolve(id.toString()));
        } catch (IOException e) {
            log.warn("Could not delete chunks of {}: {}", id, e.getMessage());
        }
    }

    public void delete(UUID id) {
        deleteChunks(id);
        try {
            Files.deleteIfExists(path(id));
        } catch (IOException e) {
            log.error("Could not delete customer file {}: {}", id, e.getMessage());
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
