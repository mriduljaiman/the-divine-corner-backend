package com.divinecorner.controller;

import com.divinecorner.dto.PrintUploadDtos.*;
import com.divinecorner.dto.response.PageResponse;
import com.divinecorner.security.UploadOwner;
import com.divinecorner.service.FileLinkSigner;
import com.divinecorner.service.PrintUploadService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.UUID;

/**
 * Upload page of the website. Big files come in small parts, so a dropped connection only repeats one part:
 * start -> PUT each chunk -> complete -> submit the request with the finished file ids.
 * No login needed: see {@link UploadOwner}.
 */
@RestController
@RequestMapping("/print-uploads")
@RequiredArgsConstructor
public class PrintUploadController {

    private final PrintUploadService service;
    private final FileLinkSigner signer;

    @PostMapping("/files")
    public FileProgressResponse start(@AuthenticationPrincipal UUID userId, @RequestHeader(name = UploadOwner.GUEST_HEADER, required = false) String guestKey, @Valid @RequestBody StartFileRequest request) {
        return service.startFile(UploadOwner.of(userId, guestKey), request);
    }

    /** Raw bytes in the body (application/octet-stream), no multipart. */
    @PutMapping("/files/{id}/chunks/{index}")
    public ResponseEntity<Void> chunk(@AuthenticationPrincipal UUID userId, @RequestHeader(name = UploadOwner.GUEST_HEADER, required = false) String guestKey, @PathVariable UUID id, @PathVariable int index,
                                      @RequestParam(required = false) String sha256, HttpServletRequest request) throws IOException {
        service.saveChunk(UploadOwner.of(userId, guestKey), id, index, sha256, request.getInputStream());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/files/{id}/complete")
    public FileProgressResponse complete(@AuthenticationPrincipal UUID userId, @RequestHeader(name = UploadOwner.GUEST_HEADER, required = false) String guestKey, @PathVariable UUID id,
                                         @Valid @RequestBody CompleteFileRequest request) throws IOException {
        return service.completeFile(UploadOwner.of(userId, guestKey), id, request.thumb());
    }

    @DeleteMapping("/files/{id}")
    public ResponseEntity<Void> remove(@AuthenticationPrincipal UUID userId, @RequestHeader(name = UploadOwner.GUEST_HEADER, required = false) String guestKey, @PathVariable UUID id) {
        service.removeFile(UploadOwner.of(userId, guestKey), id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/files/{id}/link")
    public LinkResponse link(@AuthenticationPrincipal UUID userId, @RequestHeader(name = UploadOwner.GUEST_HEADER, required = false) String guestKey, @PathVariable UUID id,
                             @RequestParam(defaultValue = "DOWNLOAD") FileLinkSigner.Kind kind) {
        service.ownFile(UploadOwner.of(userId, guestKey), id);
        return new LinkResponse("/public/files/" + signer.sign(
                kind == FileLinkSigner.Kind.VIEW ? kind : FileLinkSigner.Kind.DOWNLOAD, id));
    }

    @PostMapping
    public UploadResponse submit(@AuthenticationPrincipal UUID userId, @RequestHeader(name = UploadOwner.GUEST_HEADER, required = false) String guestKey, @Valid @RequestBody SubmitUploadRequest request) {
        return service.submit(UploadOwner.of(userId, guestKey), request);
    }

    @GetMapping
    public PageResponse<UploadResponse> mine(@AuthenticationPrincipal UUID userId, @RequestHeader(name = UploadOwner.GUEST_HEADER, required = false) String guestKey,
                                             @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "10") int size) {
        return service.mine(UploadOwner.of(userId, guestKey), page, size);
    }
}
