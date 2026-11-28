package com.divinecorner.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Loyalty program rules, one row per shop (set from the admin panel).
 *
 * Earning:  points = floor(bill amount x earnPercent / 100 x pointsPerRupee)
 * Spending: rupee value = points / pointsPerRupee
 */
@Entity
@Table(name = "loyalty_settings")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class LoyaltySettings {
    @Id
    @Column(name = "shop_id", length = 40)
    private String shopId;

    @Builder.Default
    private Boolean enabled = false;

    @Builder.Default
    @Column(length = 60)
    private String programName = "TDC Loyalty Points";

    /** % of the bill amount given back as points, e.g. 2.00 = 2%. */
    @Builder.Default
    @Column(precision = 5, scale = 2)
    private BigDecimal earnPercent = new BigDecimal("2.00");

    /** How many points make Rs 1 (Rs 1 = N points). */
    @Builder.Default
    @Column(precision = 10, scale = 2)
    private BigDecimal pointsPerRupee = new BigDecimal("1.00");

    // ---- where points are earned (each ticked separately in the admin panel)

    /** Counter bills from New Bill (POS). */
    @Builder.Default
    private Boolean earnOnPos = true;

    /** Website orders, given when the order is marked DELIVERED. */
    @Builder.Default
    private Boolean earnOnOnline = false;

    /** Offline / hand-written entries added from Dues (old notebook udhaar etc.). */
    @Builder.Default
    private Boolean earnOnManual = false;

    /** Points come off a bill only when the bill (after bargain) is at least this much, e.g. Rs 300. */
    @Builder.Default
    @Column(precision = 10, scale = 2)
    private BigDecimal redeemMinBill = BigDecimal.ZERO;

    /** A customer needs at least this many points before they can use them. */
    @Builder.Default
    private Long minRedeemPoints = 0L;

    @UpdateTimestamp
    private LocalDateTime updatedAt;
}
