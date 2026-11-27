package com.divinecorner.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/** Every change to a points balance, so any balance can be explained line by line. */
@Entity
@Table(name = "loyalty_transactions", indexes = {
        @Index(name = "idx_loyalty_tx_shop_phone", columnList = "shop_id, customer_phone"),
        @Index(name = "idx_loyalty_tx_bill", columnList = "bill_id")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class LoyaltyTransaction {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "shop_id", nullable = false, length = 40)
    private String shopId;

    @Column(name = "customer_phone", nullable = false, length = 15)
    private String customerPhone;

    /** EARN, REDEEM, EARN_REVERSED (bill voided), REDEEM_REFUNDED (bill voided), ADJUST (by admin). */
    @Column(nullable = false, length = 20)
    private String type;

    /** Signed: + added to the balance, - taken from it. */
    @Column(nullable = false)
    private Long points;

    @Column(nullable = false)
    private Long balanceAfter;

    /** EARN: amount the points were earned on. REDEEM: rupee value taken off the bill. */
    private BigDecimal amount;

    @Column(name = "bill_id")
    private UUID billId;

    /** Bill or website order number this movement belongs to. */
    @Column(length = 30)
    private String billNumber;

    /** Set for points earned on a website order. */
    @Column(name = "order_id")
    private UUID orderId;

    @Column(length = 300)
    private String note;

    private UUID createdBy;

    @CreationTimestamp
    private LocalDateTime createdAt;
}
