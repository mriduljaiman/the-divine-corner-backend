package com.divinecorner.entity;

import com.divinecorner.enums.OrderStatus;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "orders")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Order {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, unique = true)
    private String orderNumber;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    @Builder.Default
    private List<OrderItem> items = new ArrayList<>();

    @Column(nullable = false)
    private BigDecimal subtotal;

    @Column(nullable = false)
    private BigDecimal shippingCharges;

    @Builder.Default
    private BigDecimal discount = BigDecimal.ZERO;

    /** Which offer gave the discount, e.g. "BUY 1 GET 1 FREE" */
    @Column(length = 200)
    private String discountNote;

    @Column(nullable = false)
    private BigDecimal totalAmount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    @Builder.Default
    private OrderStatus status = OrderStatus.PENDING;

    @Column(nullable = false)
    private String shippingAddress;

    private String shippingCity;
    private String shippingState;
    private String shippingZipCode;
    private String shippingCountry;
    private String customerPhone;
    private String customerEmail;

    private String paymentMethod; // COD, UPI, CARD
    private String paymentStatus; // PENDING, COMPLETED, FAILED
    private String trackingNumber;

    // UPI Payment Details
    private String upiTransactionId;
    private String upiPaymentMode; // gpay, phonepe, paytm, etc.
    private LocalDateTime paymentCompletedAt;

    @CreationTimestamp
    private LocalDateTime createdAt;

    @UpdateTimestamp
    private LocalDateTime updatedAt;

    private LocalDateTime deliveredAt;

    /** Loyalty points given for this order on delivery (null = none). */
    private Long loyaltyPointsEarned;
}