package com.divinecorner.repository;

import com.divinecorner.entity.PrintUpload;
import com.divinecorner.enums.PrintUploadStatus;
import com.divinecorner.enums.PrintUploadType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface PrintUploadRepository extends JpaRepository<PrintUpload, UUID> {

    boolean existsByUploadNo(String uploadNo);

    Page<PrintUpload> findByUserIdOrderByCreatedAtDesc(UUID userId, Pageable pageable);

    @Query("SELECT u FROM PrintUpload u WHERE u.shopId = :shopId " +
            "AND (:status IS NULL OR u.status = :status) AND (:type IS NULL OR u.type = :type) " +
            "AND (:q = '' OR LOWER(u.customerName) LIKE CONCAT('%', :q, '%') OR u.customerPhone LIKE CONCAT('%', :q, '%') " +
            "OR LOWER(u.uploadNo) LIKE CONCAT('%', :q, '%')) ORDER BY u.createdAt DESC")
    Page<PrintUpload> search(@Param("shopId") String shopId, @Param("status") PrintUploadStatus status,
                             @Param("type") PrintUploadType type, @Param("q") String q, Pageable pageable);

    @Query("SELECT u.status, COUNT(u) FROM PrintUpload u WHERE u.shopId = :shopId GROUP BY u.status")
    List<Object[]> countByStatus(@Param("shopId") String shopId);
}
