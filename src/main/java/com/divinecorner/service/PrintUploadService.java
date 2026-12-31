package com.divinecorner.service;

import com.divinecorner.dto.PrintUploadDtos.*;
import com.divinecorner.dto.response.PageResponse;
import com.divinecorner.entity.PrintUpload;
import com.divinecorner.entity.PrintUploadFile;
import com.divinecorner.enums.PrintUploadStatus;
import com.divinecorner.enums.PrintUploadType;
import com.divinecorner.exception.BadRequestException;
import com.divinecorner.exception.NotFoundException;
import com.divinecorner.repository.PrintUploadFileRepository;
import com.divinecorner.repository.PrintUploadRepository;
import com.divinecorner.security.UploadOwner;
import com.divinecorner.tenant.TenantContext;
import com.divinecorner.utils.TimeUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.io.InputStream;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Customer uploads for printing: chunked file transfer, sending a request, and the admin's work list. */
@Slf4j
@Service
@RequiredArgsConstructor
public class PrintUploadService {

    private static final long MB = 1024L * 1024;
    private static final int MAX_FILES = 30;
    private static final int ABANDONED_AFTER_HOURS = 48;
    private static final String NO_ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";
    private static final Pattern THUMB = Pattern.compile("data:image/jpeg;base64,[A-Za-z0-9+/=]+");
    /** Programs and scripts are never something to print, and staff open these files on the shop computer. */
    private static final Set<String> BLOCKED = Set.of("exe", "msi", "bat", "cmd", "com", "scr", "pif", "ps1", "vbs", "vbe",
            "js", "jse", "wsf", "wsh", "hta", "jar", "apk", "lnk", "reg", "dll", "cpl", "sh", "iso", "img");
    /**
     * Only these open in the browser, with a type taken from this list and never from the uploader.
     * SVG and HTML stay download-only because they can run scripts.
     */
    private static final Map<String, String> VIEWABLE = Map.ofEntries(
            Map.entry("jpg", "image/jpeg"), Map.entry("jpeg", "image/jpeg"), Map.entry("png", "image/png"),
            Map.entry("webp", "image/webp"), Map.entry("gif", "image/gif"), Map.entry("bmp", "image/bmp"),
            Map.entry("avif", "image/avif"), Map.entry("pdf", "application/pdf"), Map.entry("mp4", "video/mp4"));

    private final PrintUploadRepository uploads;
    private final PrintUploadFileRepository files;
    private final CustomerFileStore store;
    private final SecureRandom random = new SecureRandom();

    /** Just under 1 MB: nginx refuses bigger bodies unless client_max_body_size is raised. */
    @Value("${customer-files.chunk-bytes:1000000}")
    private int chunkBytes;
    @Value("${customer-files.max-file-mb:1024}")
    private long maxFileMb;
    @Value("${customer-files.max-waiting-mb:4096}")
    private long maxWaitingMb;
    /** Uploads stop before the disk is full: the database and other apps share it. */
    @Value("${customer-files.keep-free-mb:5120}")
    private long keepFreeMb;
    /** Visitors without an account stop earlier, so junk uploads can't use the space of real customers. */
    @Value("${customer-files.keep-free-guest-mb:15360}")
    private long keepFreeGuestMb;

    // ---- file transfer (customer)

    public FileProgressResponse startFile(UUID userId, StartFileRequest r) {
        String name = cleanName(r.name());
        if (BLOCKED.contains(extension(name))) {
            throw new BadRequestException("Programs and scripts can't be uploaded. Send a photo, PDF or design file.");
        }
        if (r.size() > maxFileMb * MB) {
            throw new BadRequestException("One file can be up to " + maxFileMb + " MB");
        }
        Optional<PrintUploadFile> known =
                files.findFirstByOwnerIdAndClientKeyAndSizeBytesAndUploadIdIsNull(userId, r.clientKey(), r.size());
        if (known.isPresent()) {
            PrintUploadFile f = known.get();
            f.setTouchedAt(LocalDateTime.now());
            return progress(files.save(f));
        }
        if (files.waitingBytes(userId) + r.size() > maxWaitingMb * MB) {
            throw new BadRequestException("You have a lot of files waiting already. Please contact the shop before sending more.");
        }
        // the joined file and its chunks exist side by side for a moment
        if (store.freeBytes() - 2 * r.size() < (UploadOwner.isGuest(userId) ? keepFreeGuestMb : keepFreeMb) * MB) {
            log.error("Customer upload refused: only {} MB free on disk", store.freeBytes() / MB);
            throw new BadRequestException("Uploads are full right now. Please send your file on WhatsApp.");
        }
        return progress(files.save(PrintUploadFile.builder()
                .ownerId(userId).originalName(name).sizeBytes(r.size()).chunkSize(chunkBytes)
                .clientKey(r.clientKey()).touchedAt(LocalDateTime.now()).build()));
    }

    // Not transactional on purpose: a slow phone must not hold a database connection while sending.
    public void saveChunk(UUID userId, UUID fileId, int index, String sha256, InputStream body) throws IOException {
        PrintUploadFile f = ownFile(userId, fileId);
        if (Boolean.TRUE.equals(f.getComplete())) return;
        if (index < 0 || index >= f.totalChunks()) throw new BadRequestException("Wrong part number");
        store.writeChunk(fileId, index, f.chunkLength(index), sha256, body);
    }

    public FileProgressResponse completeFile(UUID userId, UUID fileId, String thumb) throws IOException {
        PrintUploadFile f = ownFile(userId, fileId);
        if (Boolean.TRUE.equals(f.getComplete())) return progress(f);
        FileProgressResponse p = progress(f);
        if (p.received().size() < p.totalChunks()) return p; // the browser sends what is missing and asks again
        f.setSha256(store.assemble(fileId, f.totalChunks(), f.getSizeBytes()));
        if (thumb != null && THUMB.matcher(thumb).matches()) f.setThumb(thumb);
        f.setComplete(true);
        f.setTouchedAt(LocalDateTime.now());
        files.save(f);
        store.deleteChunks(fileId);
        return progress(f);
    }

    public void removeFile(UUID userId, UUID fileId) {
        ownFile(userId, fileId);
        if (files.deleteIfNotSent(fileId) == 0) throw new BadRequestException("This file was already sent to the shop");
        store.delete(fileId);
    }

    // ---- requests (customer)

    @Transactional
    public UploadResponse submit(UUID userId, SubmitUploadRequest r) {
        Set<UUID> ids = new LinkedHashSet<>(r.fileIds());
        if (ids.size() > MAX_FILES) throw new BadRequestException("Up to " + MAX_FILES + " files in one request");
        PrintUpload u = uploads.saveAndFlush(PrintUpload.builder()
                .shopId(TenantContext.currentShopId()).uploadNo(newUploadNo()).userId(userId)
                .customerName(r.customerName().trim()).customerPhone(BillingService.normalizePhone(r.customerPhone()))
                .type(r.type()).size(blankToNull(r.size())).quantity(r.quantity()).note(blankToNull(r.note()))
                .build());
        if (files.attach(u.getId(), ids, userId) != ids.size()) {
            throw new BadRequestException("Some files are not fully uploaded. Please add them again.");
        }
        return toResponses(List.of(u)).get(0);
    }

    public PageResponse<UploadResponse> mine(UUID userId, int page, int size) {
        return page(uploads.findByUserIdOrderByCreatedAtDesc(userId, pageable(page, size)));
    }

    /** A sent file the customer may open again. */
    public PrintUploadFile ownFile(UUID userId, UUID fileId) {
        return files.findById(fileId).filter(f -> f.getOwnerId().equals(userId))
                .orElseThrow(() -> new NotFoundException("File not found"));
    }

    // ---- admin

    public PageResponse<UploadResponse> search(PrintUploadStatus status, PrintUploadType type, String q, int page, int size) {
        String text = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        return page(uploads.search(TenantContext.currentShopId(), status, type, text, pageable(page, size)));
    }

    public SummaryResponse summary() {
        Map<PrintUploadStatus, Long> counts = new EnumMap<>(PrintUploadStatus.class);
        for (PrintUploadStatus s : PrintUploadStatus.values()) counts.put(s, 0L);
        uploads.countByStatus(TenantContext.currentShopId()).forEach(row -> counts.put((PrintUploadStatus) row[0], (Long) row[1]));
        return new SummaryResponse(counts, files.storedBytes(), Math.max(0, store.freeBytes() - keepFreeMb * MB));
    }

    @Transactional
    public UploadResponse setStatus(UUID id, PrintUploadStatus status) {
        PrintUpload u = get(id);
        u.setStatus(status);
        return toResponses(List.of(u)).get(0);
    }

    /** Removes the request and its originals from disk (only after the database really committed). */
    @Transactional
    public void delete(UUID id) {
        PrintUpload u = get(id);
        List<PrintUploadFile> own = filesOf(id);
        files.deleteAll(own);
        uploads.delete(u);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                own.forEach(f -> store.delete(f.getId()));
            }
        });
    }

    public PrintUpload get(UUID id) {
        return uploads.findById(id).orElseThrow(() -> new NotFoundException("Upload not found"));
    }

    public PrintUploadFile finishedFile(UUID id) {
        return files.findById(id).filter(f -> Boolean.TRUE.equals(f.getComplete()))
                .orElseThrow(() -> new NotFoundException("File not found"));
    }

    public List<PrintUploadFile> filesOf(UUID uploadId) {
        return files.findByUploadIdInOrderByTouchedAtAsc(List.of(uploadId));
    }

    /** Files picked but never sent (page closed, changed their mind). */
    @Scheduled(initialDelayString = "PT10M", fixedDelayString = "PT1H")
    public void removeAbandoned() {
        for (PrintUploadFile f : files.findByUploadIdIsNullAndTouchedAtBefore(LocalDateTime.now().minusHours(ABANDONED_AFTER_HOURS))) {
            if (files.deleteIfNotSent(f.getId()) == 1) {
                store.delete(f.getId());
                log.info("Removed abandoned customer file {}", f.getId());
            }
        }
    }

    // ---- helpers

    /** Content type when the file may open in a browser tab, otherwise null. */
    public static String viewableType(String name) {
        return VIEWABLE.get(extension(name));
    }

    static String cleanName(String raw) {
        String name = raw.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}\\p{Cf}<>:\"|?*]", "_").trim();
        // Windows ignores trailing dots, so "x.exe." would still run as a program
        name = name.replaceAll("[. ]+$", "");
        return name.isEmpty() ? "file" : name;
    }

    private static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private FileProgressResponse progress(PrintUploadFile f) {
        boolean done = Boolean.TRUE.equals(f.getComplete());
        return new FileProgressResponse(f.getId(), f.getChunkSize(), f.totalChunks(),
                done ? List.of() : store.receivedChunks(f.getId()), done);
    }

    private PageResponse<UploadResponse> page(Page<PrintUpload> p) {
        return PageResponse.<UploadResponse>builder().content(toResponses(p.getContent())).page(p.getNumber()).size(p.getSize())
                .totalElements(p.getTotalElements()).totalPages(p.getTotalPages()).last(p.isLast()).build();
    }

    private List<UploadResponse> toResponses(List<PrintUpload> list) {
        if (list.isEmpty()) return List.of();
        Map<UUID, List<PrintUploadFile>> byUpload = files
                .findByUploadIdInOrderByTouchedAtAsc(list.stream().map(PrintUpload::getId).toList())
                .stream().collect(Collectors.groupingBy(PrintUploadFile::getUploadId));
        return list.stream().map(u -> {
            List<PrintUploadFile> own = byUpload.getOrDefault(u.getId(), List.of());
            return new UploadResponse(u.getId(), u.getUploadNo(), u.getType(), u.getStatus(), u.getCustomerName(),
                    u.getCustomerPhone(), u.getSize(), u.getQuantity(), u.getNote(), TimeUtil.format(u.getCreatedAt()),
                    own.stream().map(f -> new UploadFileResponse(f.getId(), f.getOriginalName(), f.getSizeBytes(), f.getThumb(),
                            viewableType(f.getOriginalName()) != null)).toList(),
                    own.stream().mapToLong(PrintUploadFile::getSizeBytes).sum());
        }).toList();
    }

    private String newUploadNo() {
        while (true) {
            StringBuilder sb = new StringBuilder("UP-");
            for (int i = 0; i < 6; i++) sb.append(NO_ALPHABET.charAt(random.nextInt(NO_ALPHABET.length())));
            if (!uploads.existsByUploadNo(sb.toString())) return sb.toString();
        }
    }

    private static PageRequest pageable(int page, int size) {
        return PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), 50));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
