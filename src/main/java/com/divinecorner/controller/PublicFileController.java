package com.divinecorner.controller;

import com.divinecorner.entity.PrintUpload;
import com.divinecorner.entity.PrintUploadFile;
import com.divinecorner.service.CustomerFileStore;
import com.divinecorner.service.FileLinkSigner;
import com.divinecorner.service.PrintUploadService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Serves private files to whoever holds a valid temporary link (see FileLinkSigner). */
@RestController
@RequestMapping("/public/files")
@RequiredArgsConstructor
public class PublicFileController {

    private final PrintUploadService service;
    private final CustomerFileStore store;
    private final FileLinkSigner signer;

    /** Spring answers Range requests for a Resource by itself, so paused downloads continue. */
    @GetMapping("/{token}")
    public ResponseEntity<Resource> file(@PathVariable String token, HttpServletResponse response) throws IOException {
        FileLinkSigner.Link link = signer.verify(token);
        if (link.kind() == FileLinkSigner.Kind.ZIP) {
            writeZip(service.get(link.id()), response);
            return null;
        }
        PrintUploadFile f = service.finishedFile(link.id());
        String viewType = link.kind() == FileLinkSigner.Kind.VIEW ? PrintUploadService.viewableType(f.getOriginalName()) : null;
        return ResponseEntity.ok()
                .contentType(viewType != null ? MediaType.parseMediaType(viewType) : MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition(viewType != null ? "inline" : "attachment", f.getOriginalName()))
                .body(new FileSystemResource(store.path(f.getId())));
    }

    /** Written straight to the response: the originals can be bigger than the server's memory. */
    private void writeZip(PrintUpload upload, HttpServletResponse response) throws IOException {
        response.setContentType("application/zip");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, disposition("attachment",
                upload.getUploadNo() + " " + upload.getCustomerName().replaceAll("[^\\p{L}\\p{M}\\p{N} ]", "") + ".zip"));
        try (ZipOutputStream zip = new ZipOutputStream(response.getOutputStream())) {
            zip.setLevel(Deflater.NO_COMPRESSION); // photos and PDFs don't shrink; this only wastes CPU
            Set<String> used = new HashSet<>();
            for (PrintUploadFile f : service.filesOf(upload.getId())) {
                String name = f.getOriginalName();
                for (int n = 2; !used.add(name.toLowerCase()); n++) name = n + " - " + f.getOriginalName();
                zip.putNextEntry(new ZipEntry(name));
                Files.copy(store.path(f.getId()), zip);
                zip.closeEntry();
            }
        }
    }

    private static String disposition(String type, String name) {
        return ContentDisposition.builder(type).filename(name, StandardCharsets.UTF_8).build().toString();
    }
}
