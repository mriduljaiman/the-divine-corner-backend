package com.divinecorner.dto.response;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.Builder;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Data
@Builder @NoArgsConstructor
@AllArgsConstructor
public class ProductResponse {
    private UUID id;
    private String name;
    private String description;
    private BigDecimal price;
    private BigDecimal discountPrice;
    private BigDecimal purchasingPrice; // only populated for admins
    private Integer stockQuantity;
    private CategoryResponse category;
    private List<String> images;
    private String sku;
    private String barcode;
    private String brand;
    private String color;
    private String variantGroupId;
    private List<String> sizes;
    private List<com.divinecorner.dto.SizePriceDto> sizePrices;
    private String displayTemplate;
    private Integer displayFrames;
    /** Photos for frame 2, 3 ... (frame 1 = images[0]). */
    private List<String> frameImages;
    /** Printed on demand: stock is not counted, up to maxOrderQty pieces per order. */
    private Boolean madeToOrder;
    private Integer maxOrderQty;
    /** Resolved wall template (layout, colours, frames) from the category's Customise Display; null = plain photo */
    private java.util.Map<String, Object> display;
    private List<ProductVariantResponse> variants;
    private Double rating;
    private Integer reviewCount;
    private Boolean active;
    private Boolean featured;
    private Integer reorderPoint;
    private Integer minStockLevel;
    private Boolean lowStock;
}