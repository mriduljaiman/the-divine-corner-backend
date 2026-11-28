package com.divinecorner.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;
import java.util.UUID;

/** A free gift a customer can take for loyalty points instead of money off (wall hook, whistle...). */
@Entity
@Table(name = "loyalty_gifts", indexes = @Index(name = "idx_loyalty_gift_shop", columnList = "shop_id"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class LoyaltyGift {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "shop_id", nullable = false, length = 40)
    private String shopId;

    @Column(nullable = false, length = 100)
    private String name;

    /** Points taken from the customer for this gift. */
    @Column(nullable = false)
    private Long pointsCost;

    /** Hidden from the counter when false (kept so old history still makes sense). */
    @Builder.Default
    private Boolean active = true;

    @CreationTimestamp
    private LocalDateTime createdAt;
}
