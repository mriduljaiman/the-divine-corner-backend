package com.divinecorner.controller;

import com.divinecorner.dto.PrintUploadDtos.*;
import com.divinecorner.dto.response.PageResponse;
import com.divinecorner.enums.PrintUploadStatus;
import com.divinecorner.enums.PrintUploadType;
import com.divinecorner.service.FileLinkSigner;
import com.divinecorner.service.PrintUploadService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** Customer uploads work list. Admin only. */
@RestController
@RequestMapping("/admin/print-uploads")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminPrintUploadController {

    private final PrintUploadService service;
    private final FileLinkSigner signer;

    @GetMapping
    public PageResponse<UploadResponse> list(@RequestParam(required = false) PrintUploadStatus status,
                                             @RequestParam(required = false) PrintUploadType type,
                                             @RequestParam(required = false) String q,
                                             @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return service.search(status, type, q, page, size);
    }

    @GetMapping("/summary")
    public SummaryResponse summary() {
        return service.summary();
    }

    @PutMapping("/{id}/status")
    public UploadResponse status(@PathVariable UUID id, @Valid @RequestBody StatusRequest request) {
        return service.setStatus(id, request.status());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }

    /** kind VIEW / DOWNLOAD take a file id, ZIP takes the request id. */
    @GetMapping("/link/{id}")
    public LinkResponse link(@PathVariable UUID id, @RequestParam FileLinkSigner.Kind kind) {
        if (kind == FileLinkSigner.Kind.ZIP) service.get(id); else service.finishedFile(id);
        return new LinkResponse("/public/files/" + signer.sign(kind, id));
    }
}
