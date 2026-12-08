package com.divinecorner.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * "Customise Display" settings of one category (and all its sub categories): nav bar, running offer bar,
 * banners, home sections, offer cards, popup, wall templates and Buy X Get Y offers.
 * The settings are one JSON document; the storefront reads it as is, the backend reads the offers and templates.
 */
@Entity
@Table(name = "category_displays")
@Getter
@Setter
@NoArgsConstructor
public class CategoryDisplay {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "category_id", nullable = false, unique = true)
    private UUID categoryId;

    @Column(nullable = false)
    private Boolean enabled = true;

    @Lob
    @Column(name = "config_json", nullable = false, columnDefinition = "LONGTEXT")
    private String configJson;

    @UpdateTimestamp
    private LocalDateTime updatedAt;
}
