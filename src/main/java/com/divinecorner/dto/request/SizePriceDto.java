package com.divinecorner.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class SizePriceDto {
    private String size;
    private BigDecimal price;
    /** Optional MRP shown struck through */
    private BigDecimal mrp;
}
