package com.divinecorner.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class UpdateCategoryRequest {
    private String name;
    private String description;
    private String imageUrl;
    private String icon;
    private String skuPrefix;
    private Boolean active;
    /** null = keep, "" = make it a top level category, uuid = move under that category */
    private String parentId;
    private Integer sortOrder;
}
