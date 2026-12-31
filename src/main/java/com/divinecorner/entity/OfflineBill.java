package com.divinecorner.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Offline sales made via React Native Admin App
 * or direct counter sales
 */
@Entity
@Table(name = "offline_bills", indexes = {
    @Index(name = "idx_bill_number", columnList = "bill_number", unique = true),
    @Index(name = "idx_bill_date", columnList = "bill_date"),
    @Index(name = "idx_bill_customer_phone", columnList = "customer_phone")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class OfflineBill {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, unique = true)
    private String billNumber;  // Format: OFF-202601241234

    @Column(nullable = false)
    private LocalDateTime billDate;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", nullable = false)
    private User createdBy;  // Admin who generated the bill

    @OneToMany(mappedBy = "bill", cascade = CascadeType.ALL, orphanRemoval = true)
    @Builder.Default
    private List<OfflineBillItem> items = new ArrayList<>();

    @Column(nullable = false)
    private BigDecimal subtotal;

    private BigDecimal discount;

    private BigDecimal tax;

    @Column(nullable = false)
    private BigDecimal total;

    /** Received at the counter (plus later due payments). */
    private BigDecimal amountPaid;

    /** Still to be collected from the customer. */
    private BigDecimal amountDue;

    /** Paid at the counter when the bill was made (amountPaid also grows with later due payments). */
    private BigDecimal paidAtBilling;

    /** Customer's advance spent on this bill at billing (inside amountPaid, not in paidAtBilling). */
    private BigDecimal advanceUsed;

    /** Extra money given with this bill: kept as advance / put against older dues. Not part of amountPaid. */
    private BigDecimal advanceAdded;

    private BigDecimal oldDuePaid;

    /** Voided bills are kept for audit but excluded from every report. */
    @Builder.Default
    private Boolean voided = false;

    private LocalDateTime voidedAt;

    @Column(length = 500)
    private String voidReason;

    /** POS = scanned at the counter (moves stock); MANUAL = due entered by hand (no stock change). */
    @Column(length = 10)
    private String source;

    /** Date the customer promised to clear the due (drives reminders). */
    private java.time.LocalDate dueDate;

    @Column(nullable = false)
    private String paymentMethod;  // CASH, UPI, CARD

    private String upiTransactionId;

    private String customerName;

    private String customerPhone;

    @Column(length = 1000)
    private String notes;

    // ---- loyalty points (null on bills made before the program existed)

    /** Points added to the customer for this bill. */
    private Long loyaltyPointsEarned;

    /** Points the customer spent on this bill. */
    private Long loyaltyPointsRedeemed;

    /** Rupees taken off the bill for the redeemed points (already inside discount/total). */
    private BigDecimal loyaltyRedeemedValue;

    /** Points spent on free gifts handed over with this bill, and which gifts. */
    private Long loyaltyGiftPoints;

    @Column(length = 500)
    private String loyaltyGifts;

    @Column(length = 1000)
    private String loyaltyGiftIds;

    /** Customer's balance right after this bill, printed on the receipt. */
    private Long loyaltyBalanceAfter;

    /** When the "your TDC points" WhatsApp message was sent for this bill (allowed once per bill). */
    private LocalDateTime loyaltyMsgSentAt;

    /** Last time the bill was changed after saving, and how many times. */
    private LocalDateTime editedAt;

    private Integer editCount;

    /**
     * For offline mode support
     * TRUE if created offline and synced later
     */
    @Builder.Default
    private Boolean syncedFromDevice = false;

    private String deviceId;  // Which device created this bill

    @CreationTimestamp
    private LocalDateTime createdAt;
}
