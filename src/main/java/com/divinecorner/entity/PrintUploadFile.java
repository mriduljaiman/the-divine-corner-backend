package com.divinecorner.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * An original customer file, kept byte for byte on the server's disk (never on Cloudinary, which recompresses).
 * It exists on its own while uploading and gets an {@code uploadId} once the customer sends the request;
 * files that are never sent are removed by PrintUploadService.removeAbandoned.
 */
@Entity
@Table(name = "print_upload_files", indexes = {
        @Index(name = "idx_print_file_upload", columnList = "upload_id"),
        @Index(name = "idx_print_file_owner", columnList = "owner_id,client_key")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PrintUploadFile {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "owner_id", nullable = false)
    private UUID ownerId;

    @Column(name = "upload_id")
    private UUID uploadId;

    @Column(nullable = false, length = 255)
    private String originalName;

    @Column(nullable = false)
    private Long sizeBytes;

    /** Fixed when the upload starts, so changing the setting never breaks a half-finished upload. */
    @Column(nullable = false)
    private Integer chunkSize;

    /** Fingerprint from the browser: picking the same file again continues where it stopped. */
    @Column(name = "client_key", nullable = false, length = 64)
    private String clientKey;

    @Column(nullable = false)
    @Builder.Default
    private Boolean complete = false;

    /** SHA-256 of the stored file. */
    @Column(length = 64)
    private String sha256;

    /** Tiny JPEG data URL made in the browser, only for lists. The original is never touched. */
    @Column(columnDefinition = "MEDIUMTEXT")
    private String thumb;

    @Column(name = "touched_at", nullable = false)
    private LocalDateTime touchedAt;

    public int totalChunks() {
        return (int) ((sizeBytes + chunkSize - 1) / chunkSize);
    }

    public int chunkLength(int index) {
        return (int) Math.min(chunkSize, sizeBytes - (long) index * chunkSize);
    }
}
