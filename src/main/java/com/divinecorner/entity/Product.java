package com.divinecorner.entity;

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
@Table(name = "products")
@Getter
@Setter
@NoArgsConstructor
public class Product {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false)
    private String name;

    @Column(length = 2000)
    private String description;

    @Column(nullable = false)
    private BigDecimal price;

    private BigDecimal discountPrice;

    // Cost price, admin-only (margin = price - purchasingPrice)
    private BigDecimal purchasingPrice;

    @Column(nullable = false)
    private Integer stockQuantity;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "category_id")
    private Category category;

    // ✅ Initialize in field declaration
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(
            name = "product_images",
            joinColumns = @JoinColumn(name = "product_id")
    )
    @Column(name = "image_url", length = 1000)
    @OrderColumn(name = "image_order")
    private List<String> images = new ArrayList<>();

    @Column(unique = true)
    private String sku;

    @Column(unique = true)
    private String barcode;

    private String brand;
    private String color;
    private String variantGroupId;

    @Column(name = "sizes", length = 200)
    private String sizes;

    /**
     * Own price per size, e.g. "A4:69:149,A6:45:99" (size:sellingPrice[:mrp]).
     * A size without an entry costs the normal price / discount price.
     */
    @Column(name = "size_prices", length = 1000)
    private String sizePrices;

    /** Key of a wall template from the category's Customise Display settings (null = plain photo). */
    @Column(name = "display_template", length = 40)
    private String displayTemplate;

    /** How many frames the template shows (for multi-frame templates); null = template default. */
    private Integer displayFrames;

    /** Own photo for frame 2, 3 ... of a multi-frame wall template (frame 1 uses the first product photo). */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "product_frame_images", joinColumns = @JoinColumn(name = "product_id"))
    @Column(name = "image_url", length = 1000)
    @OrderColumn(name = "frame_order")
    @org.hibernate.annotations.Fetch(org.hibernate.annotations.FetchMode.SELECT)
    @org.hibernate.annotations.BatchSize(size = 50)
    private List<String> frameImages = new ArrayList<>();
    private Double rating = 0.0;
    private Integer reviewCount = 0;

    private Integer reorderPoint = 10;
    private Integer minStockLevel = 5;

    @Column(nullable = false)
    private Boolean active = true;

    @Column(nullable = false)
    private Boolean featured = false;

    @CreationTimestamp
    private LocalDateTime createdAt;

    @UpdateTimestamp
    private LocalDateTime updatedAt;

    /** Selling price of one piece in the given size (size price if set, else discount price / price). */
    public BigDecimal unitPriceFor(String size) {
        SizePrice sp = sizePriceFor(size);
        if (sp != null) return sp.price();
        return discountPrice != null ? discountPrice : price;
    }

    /** MRP to strike through for the given size. */
    public BigDecimal mrpFor(String size) {
        SizePrice sp = sizePriceFor(size);
        if (sp != null) return sp.mrp() != null ? sp.mrp() : sp.price();
        return price;
    }

    public SizePrice sizePriceFor(String size) {
        if (size == null) return null;
        for (SizePrice sp : parseSizePrices(sizePrices)) {
            if (sp.size().equalsIgnoreCase(size.trim())) return sp;
        }
        return null;
    }

    public record SizePrice(String size, BigDecimal price, BigDecimal mrp) {}

    /** Lenient parser: bad entries are skipped so one typo never breaks the cart. */
    public static List<SizePrice> parseSizePrices(String raw) {
        List<SizePrice> out = new ArrayList<>();
        if (raw == null || raw.isBlank()) return out;
        for (String part : raw.split(",")) {
            String[] f = part.split(":");
            if (f.length < 2 || f[0].isBlank()) continue;
            try {
                BigDecimal p = new BigDecimal(f[1].trim());
                BigDecimal m = f.length > 2 && !f[2].isBlank() ? new BigDecimal(f[2].trim()) : null;
                if (p.signum() > 0) out.add(new SizePrice(f[0].trim(), p, m != null && m.compareTo(p) > 0 ? m : null));
            } catch (NumberFormatException ignored) {
                // skip
            }
        }
        return out;
    }

    // ✅ Manual Builder Pattern (without Lombok @Builder)
    public static ProductBuilder builder() {
        return new ProductBuilder();
    }

    public static class ProductBuilder {
        private final Product product = new Product();

        public ProductBuilder name(String name) {
            product.name = name;
            return this;
        }

        public ProductBuilder description(String description) {
            product.description = description;
            return this;
        }

        public ProductBuilder price(BigDecimal price) {
            product.price = price;
            return this;
        }

        public ProductBuilder discountPrice(BigDecimal discountPrice) {
            product.discountPrice = discountPrice;
            return this;
        }

        public ProductBuilder purchasingPrice(BigDecimal purchasingPrice) {
            product.purchasingPrice = purchasingPrice;
            return this;
        }

        public ProductBuilder stockQuantity(Integer stockQuantity) {
            product.stockQuantity = stockQuantity;
            return this;
        }

        public ProductBuilder category(Category category) {
            product.category = category;
            return this;
        }

        public ProductBuilder images(List<String> images) {
            if (images != null) {
                product.images = new ArrayList<>(images);
            }
            return this;
        }

        public ProductBuilder sku(String sku) {
            product.sku = sku;
            return this;
        }

        public ProductBuilder barcode(String barcode) {
            product.barcode = barcode;
            return this;
        }

        public ProductBuilder brand(String brand) {
            product.brand = brand;
            return this;
        }

        public ProductBuilder color(String color) {
            product.color = color;
            return this;
        }

        public ProductBuilder variantGroupId(String variantGroupId) {
            product.variantGroupId = variantGroupId;
            return this;
        }

        public ProductBuilder sizes(String sizes) {
            product.sizes = sizes;
            return this;
        }

        public ProductBuilder sizePrices(String sizePrices) {
            product.sizePrices = sizePrices;
            return this;
        }

        public ProductBuilder displayTemplate(String displayTemplate) {
            product.displayTemplate = displayTemplate;
            return this;
        }

        public ProductBuilder displayFrames(Integer displayFrames) {
            product.displayFrames = displayFrames;
            return this;
        }

        public ProductBuilder frameImages(List<String> frameImages) {
            if (frameImages != null) product.frameImages = new ArrayList<>(frameImages);
            return this;
        }

        public ProductBuilder reorderPoint(Integer reorderPoint) {
            product.reorderPoint = reorderPoint;
            return this;
        }

        public ProductBuilder minStockLevel(Integer minStockLevel) {
            product.minStockLevel = minStockLevel;
            return this;
        }

        public ProductBuilder rating(Double rating) {
            product.rating = rating;
            return this;
        }

        public ProductBuilder reviewCount(Integer reviewCount) {
            product.reviewCount = reviewCount;
            return this;
        }

        public ProductBuilder active(Boolean active) {
            product.active = active;
            return this;
        }

        public ProductBuilder featured(Boolean featured) {
            product.featured = featured;
            return this;
        }

        public Product build() {
            // ✅ Ensure defaults
            if (product.rating == null) product.rating = 0.0;
            if (product.reviewCount == null) product.reviewCount = 0;
            if (product.active == null) product.active = true;
            if (product.featured == null) product.featured = false;
            if (product.images == null) product.images = new ArrayList<>();
            if (product.frameImages == null) product.frameImages = new ArrayList<>();
            if (product.reorderPoint == null) product.reorderPoint = 10;
            if (product.minStockLevel == null) product.minStockLevel = 5;

            return product;
        }
    }
}