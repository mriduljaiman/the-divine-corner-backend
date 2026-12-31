package com.divinecorner.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Money a customer left with the shop (gave ₹100 for a ₹80 bill, ₹20 kept as advance) and what happened to it.
 * One row per movement; the balance is the sum of {@code amount} for the number.
 */
@Entity
@Table(name = "customer_advances", indexes = {
        @Index(name = "idx_cust_advance_shop_phone", columnList = "shop_id, customer_phone"),
        @Index(name = "idx_cust_advance_bill", columnList = "bill_id")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CustomerAdvance {

    /** Customer gave money (cash in). */
    public static final String RECEIVED = "RECEIVED";
    /** Money handed back to the customer (cash out). */
    public static final String RETURNED = "RETURNED";
    /** Spent on a bill (no cash moves; the bill has a matching ADVANCE payment). */
    public static final String USED = "USED";
    /** The bill it was spent on was voided, so it is available again. */
    public static final String RESTORED = "RESTORED";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "shop_id", nullable = false, length = 40)
    private String shopId;

    @Column(name = "customer_phone", nullable = false, length = 15)
    private String customerPhone;

    @Column(length = 100)
    private String customerName;

    @Column(nullable = false, length = 20)
    private String type;

    /** Signed: + added to the advance, - taken from it. */
    @Column(nullable = false)
    private BigDecimal amount;

    /** CASH / UPI / CARD for money in or out; null when no money moved. */
    @Column(length = 20)
    private String paymentMethod;

    /** Bill the money came with, or was spent on. */
    @Column(name = "bill_id")
    private UUID billId;

    @Column(length = 30)
    private String billNumber;

    @Column(length = 500)
    private String note;

    /** When it happened (follows the bill date for back-dated bills). */
    @Column(nullable = false)
    private LocalDateTime entryAt;

    private UUID createdBy;

    @CreationTimestamp
    private LocalDateTime createdAt;
}
