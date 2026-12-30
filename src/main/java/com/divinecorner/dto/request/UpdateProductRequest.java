package com.divinecorner.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class UpdateProductRequest {
    private String name;
    private String description;
    private BigDecimal price;
    private BigDecimal discountPrice;
    private BigDecimal purchasingPrice;
    private Integer stockQuantity;
    private UUID categoryId;
    private List<String> images;
    private String sku;
    private String barcode;
    private String brand;
    private String color;
    private String variantGroupId;
    private List<String> sizes;
    /** Own price per size; send the full list (empty list clears it). */
    private List<SizePriceDto> sizePrices;
    /** Wall template key; "" clears it (shows the plain photo). */
    private String displayTemplate;
    private Integer displayFrames;
    /** Photos for frame 2, 3 ... of a multi-frame template; send the full list (empty list clears it). */
    private List<String> frameImages;
    private Boolean active;
    private Boolean featured;
    private Integer reorderPoint;
    private Integer minStockLevel;
}
