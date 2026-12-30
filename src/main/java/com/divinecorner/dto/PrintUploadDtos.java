package com.divinecorner.dto;

import com.divinecorner.enums.PrintUploadStatus;
import com.divinecorner.enums.PrintUploadType;
import jakarta.validation.constraints.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class PrintUploadDtos {

    private PrintUploadDtos() {
    }

    public record StartFileRequest(
            @NotBlank @Size(max = 255) String name,
            @NotNull @Positive Long size,
            @NotBlank @Size(max = 64) String clientKey) {
    }

    /** received = chunk numbers already on the server, so the browser only sends the rest. */
    public record FileProgressResponse(UUID id, int chunkSize, int totalChunks, List<Integer> received, boolean complete) {
    }

    public record CompleteFileRequest(@Size(max = 80_000) String thumb) {
    }

    public record SubmitUploadRequest(
            @NotNull PrintUploadType type,
            @NotBlank @Size(max = 120) String customerName,
            @NotBlank String customerPhone,
            @Size(max = 80) String size,
            @NotNull @Min(1) @Max(10000) Integer quantity,
            @Size(max = 1000) String note,
            @NotEmpty List<@NotNull UUID> fileIds) {
    }

    public record StatusRequest(@NotNull PrintUploadStatus status) {
    }

    public record UploadFileResponse(UUID id, String name, long size, String thumb, boolean viewable) {
    }

    public record UploadResponse(UUID id, String uploadNo, PrintUploadType type, PrintUploadStatus status,
                                 String customerName, String customerPhone, String size, int quantity, String note,
                                 String createdAt, List<UploadFileResponse> files, long totalBytes) {
    }

    public record SummaryResponse(Map<PrintUploadStatus, Long> counts, long usedBytes, long freeBytes) {
    }

    /** path is relative to the API base url, e.g. /public/files/&lt;token&gt; */
    public record LinkResponse(String path) {
    }
}
