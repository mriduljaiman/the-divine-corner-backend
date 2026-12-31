package com.divinecorner.entity;

import com.divinecorner.enums.PrintUploadStatus;
import com.divinecorner.enums.PrintUploadType;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * One "print this for me" request sent from the website's Upload page; its files are {@link PrintUploadFile}.
 * The user id is the account, or the visitor id from UploadOwner. It is a plain column (no foreign key) so deleting a customer never fails because of old uploads.
 * Enums are stored as VARCHAR: a native MySQL ENUM column would reject product types added later.
 */
@Entity
@Table(name = "print_uploads", indexes = {
        @Index(name = "idx_print_upload_status", columnList = "shop_id,status,created_at"),
        @Index(name = "idx_print_upload_user", columnList = "user_id,created_at")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PrintUpload {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "shop_id", nullable = false, length = 40)
    private String shopId;

    /** Short number the customer can say on the phone, e.g. UP-7K3M9Q */
    @Column(name = "upload_no", nullable = false, unique = true, length = 20)
    private String uploadNo;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(nullable = false, length = 120)
    private String customerName;

    @Column(nullable = false, length = 15)
    private String customerPhone;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "print_type", nullable = false, length = 40)
    private PrintUploadType type;

    @Column(name = "size_label", length = 80)
    private String size;

    @Column(nullable = false)
    private Integer quantity;

    @Column(length = 1000)
    private String note;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 20)
    @Builder.Default
    private PrintUploadStatus status = PrintUploadStatus.NEW;

    @CreationTimestamp
    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @UpdateTimestamp
    private LocalDateTime updatedAt;
}
