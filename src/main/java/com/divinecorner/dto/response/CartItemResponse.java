package com.divinecorner.dto.response;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.Builder;
import java.util.UUID;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@Builder @NoArgsConstructor
@AllArgsConstructor
public class CartItemResponse {
    private UUID id;
    private ProductResponse product;
    private Integer quantity;
    private String size;
    private BigDecimal unitPrice;      // price of one piece in the chosen size
    private BigDecimal unitMrp;        // MRP of one piece in the chosen size
    private Integer freeQuantity;      // pieces of this line made free by an offer
    private BigDecimal subtotal;
}
