package com.divinecorner.dto.response;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.Builder;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CartResponse {
    private UUID id;
    private List<CartItemResponse> items;
    private BigDecimal totalAmount;      // items subtotal (before offers)
    private BigDecimal discount;         // Buy X Get Y offers
    private String discountLabel;        // e.g. "BUY 1 GET 1 FREE"
    private String offerHint;            // e.g. "Add 1 more poster to get 1 FREE"
    private BigDecimal shippingCharges;
    private BigDecimal grandTotal;       // totalAmount - discount + shippingCharges
}
