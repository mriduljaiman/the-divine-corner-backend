package com.divinecorner.repository;

import com.divinecorner.entity.PrintUploadFile;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PrintUploadFileRepository extends JpaRepository<PrintUploadFile, UUID> {

    List<PrintUploadFile> findByUploadIdInOrderByTouchedAtAsc(Collection<UUID> uploadIds);

    Optional<PrintUploadFile> findFirstByOwnerIdAndClientKeyAndSizeBytesAndUploadIdIsNull(UUID ownerId, String clientKey, Long sizeBytes);

    List<PrintUploadFile> findByUploadIdIsNullAndTouchedAtBefore(LocalDateTime before);

    /** Links finished files to a request. The returned count tells whether every one of them could be used. */
    @Modifying
    @Query("UPDATE PrintUploadFile f SET f.uploadId = :uploadId " +
            "WHERE f.id IN :ids AND f.ownerId = :ownerId AND f.uploadId IS NULL AND f.complete = true")
    int attach(@Param("uploadId") UUID uploadId, @Param("ids") Collection<UUID> ids, @Param("ownerId") UUID ownerId);

    /** Deletes only while the file is not part of a request; 0 means it was sent in the meantime. */
    @Modifying
    @Transactional
    @Query("DELETE FROM PrintUploadFile f WHERE f.id = :id AND f.uploadId IS NULL")
    int deleteIfNotSent(@Param("id") UUID id);

    /** Bytes of one customer the shop has not looked at yet: unsent files + requests still NEW. */
    @Query("SELECT COALESCE(SUM(f.sizeBytes), 0) FROM PrintUploadFile f WHERE f.ownerId = :ownerId AND (f.uploadId IS NULL " +
            "OR f.uploadId IN (SELECT u.id FROM PrintUpload u WHERE u.userId = :ownerId AND u.status = com.divinecorner.enums.PrintUploadStatus.NEW))")
    long waitingBytes(@Param("ownerId") UUID ownerId);

    @Query("SELECT COALESCE(SUM(f.sizeBytes), 0) FROM PrintUploadFile f WHERE f.complete = true")
    long storedBytes();
}
