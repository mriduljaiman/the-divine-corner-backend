package com.divinecorner.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;
import java.util.UUID;

/** A customer's points wallet, keyed by mobile number (same identity as bills and dues). */
@Entity
@Table(name = "loyalty_accounts",
        uniqueConstraints = @UniqueConstraint(name = "uk_loyalty_shop_phone", columnNames = {"shop_id", "customer_phone"}))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class LoyaltyAccount {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "shop_id", nullable = false, length = 40)
    private String shopId;

    @Column(name = "customer_phone", nullable = false, length = 15)
    private String customerPhone;

    @Column(length = 100)
    private String customerName;

    /** Goes below zero only when a bill whose earned points were already spent is voided. */
    @Builder.Default
    @Column(nullable = false)
    private Long balance = 0L;

    @Builder.Default
    private Long totalEarned = 0L;

    @Builder.Default
    private Long totalRedeemed = 0L;

    @CreationTimestamp
    private LocalDateTime createdAt;

    @UpdateTimestamp
    private LocalDateTime updatedAt;
}
