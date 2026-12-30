package com.divinecorner.service;

import com.divinecorner.entity.Category;
import com.divinecorner.entity.CategoryDisplay;
import com.divinecorner.entity.Product;
import com.divinecorner.exception.BadRequestException;
import com.divinecorner.exception.NotFoundException;
import com.divinecorner.repository.CategoryDisplayRepository;
import com.divinecorner.repository.CategoryRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Customise Display settings per category (they also cover every sub category below it).
 * The JSON is mostly for the storefront; here we only read what the server must enforce:
 * the Buy X Get Y offers (cart + order totals) and the wall templates (product "display" look).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DisplayService {

    private static final int MAX_CONFIG_CHARS = 400_000;
    private static final long CACHE_MS = 60_000;          // sub category moves show up within a minute
    private static final Pattern TEMPLATE_KEY = Pattern.compile("[a-z0-9][a-z0-9_-]{0,39}");

    private final CategoryDisplayRepository displayRepository;
    private final CategoryRepository categoryRepository;
    private final CategoryService categoryService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    /** One enabled settings document with the category ids it covers. */
    public record Active(UUID categoryId, String categoryName, List<UUID> treeIds, JsonNode config) {}

    private volatile List<Active> cache;
    private volatile long cacheAt;

    // ------------------------------------------------------------------ reading

    @Transactional(readOnly = true)
    public List<Active> activeDisplays() {
        List<Active> c = cache;
        if (c != null && System.currentTimeMillis() - cacheAt < CACHE_MS) return c;
        List<Active> fresh = new ArrayList<>();
        for (CategoryDisplay d : displayRepository.findByEnabledTrue()) {
            Optional<Category> cat = categoryRepository.findById(d.getCategoryId());
            if (cat.isEmpty() || !Boolean.TRUE.equals(cat.get().getActive())) continue;
            try {
                fresh.add(new Active(d.getCategoryId(), cat.get().getName(),
                        categoryService.descendantIds(d.getCategoryId()), objectMapper.readTree(d.getConfigJson())));
            } catch (Exception e) {
                log.error("Display settings of category {} could not be read: {}", d.getCategoryId(), e.getMessage());
            }
        }
        cache = List.copyOf(fresh);
        cacheAt = System.currentTimeMillis();
        return cache;
    }

    public void forgetCache() {
        cache = null;
    }

    /** The settings that cover this category (the nearest one when settings are nested). */
    public Optional<Active> forCategory(UUID categoryId) {
        if (categoryId == null) return Optional.empty();
        return activeDisplays().stream()
                .filter(a -> a.treeIds().contains(categoryId))
                .min(Comparator.comparingInt(a -> a.treeIds().size()));
    }

    /**
     * The wall template a product is shown in, ready for the storefront: the template's own fields
     * plus "frames" (the product's frame count, else the template default). Null = plain photo.
     */
    public Map<String, Object> lookFor(Product product) {
        String key = product.getDisplayTemplate();
        if (key == null || key.isBlank() || product.getCategory() == null) return null;
        Optional<Active> owner = forCategory(product.getCategory().getId());
        if (owner.isEmpty()) return null;
        for (JsonNode t : owner.get().config().path("templates")) {
            if (key.equals(t.path("key").asText()) && t.path("enabled").asBoolean(true)) {
                @SuppressWarnings("unchecked")
                Map<String, Object> look = objectMapper.convertValue(t, LinkedHashMap.class);
                int frames = product.getDisplayFrames() != null ? product.getDisplayFrames() : t.path("frames").asInt(1);
                look.put("frames", Math.max(1, Math.min(12, frames)));
                return look;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ stock

    /** Most pieces of one product in one order when its store makes prints on demand. */
    public static final int DEFAULT_MAX_PER_ORDER = 30;

    /**
     * Made-to-order products (stock not tracked in their store's settings, the default for a poster store):
     * the most pieces allowed per order. Null = normal product, stock is counted.
     */
    public Integer madeToOrderLimit(Product product) {
        if (product == null || product.getCategory() == null) return null;
        Optional<Active> owner = forCategory(product.getCategory().getId());
        if (owner.isEmpty()) return null;
        JsonNode stock = owner.get().config().path("stock");
        // not set yet: poster stores print on demand, every other store keeps counting stock
        boolean posterStore = owner.get().categoryName() != null && owner.get().categoryName().toLowerCase().contains("poster");
        if (stock.path("track").asBoolean(!posterStore)) return null;
        int max = stock.path("maxPerOrder").asInt(DEFAULT_MAX_PER_ORDER);
        return Math.max(1, Math.min(1000, max));
    }

    /** Stock (or, for made-to-order products, the per-order limit) allows this many pieces. */
    public void checkCanOrder(Product product, int quantity) {
        Integer limit = madeToOrderLimit(product);
        if (limit != null) {
            if (quantity > limit) {
                throw new BadRequestException("You can order up to " + limit + " pieces of " + product.getName());
            }
            return;
        }
        Integer stock = product.getStockQuantity();
        if (stock == null || stock < quantity) {
            throw new BadRequestException("Insufficient stock for " + product.getName());
        }
    }

    /** Whether stock is counted (and moved) for this product. */
    public boolean tracksStock(Product product) {
        return madeToOrderLimit(product) == null;
    }

    // ------------------------------------------------------------------ offers

    /** One cart / order line as the offer engine sees it. */
    public record Line(Object key, UUID categoryId, BigDecimal unitPrice, int quantity) {}

    /** Discount of a cart: total, labels to show, a "add N more" nudge and the free pieces per line. */
    public record OfferResult(BigDecimal discount, List<String> labels, String hint, Map<Object, Integer> freeQuantity) {
        public static OfferResult none() {
            return new OfferResult(BigDecimal.ZERO, List.of(), null, Map.of());
        }
    }

    private record Tier(int buy, int get, boolean repeat) {
        int need() { return buy + get; }
        int freeFor(int n) {
            if (n < need()) return 0;
            return repeat ? (n / need()) * get : get;
        }
        String label() { return "BUY " + buy + " GET " + get + " FREE"; }
    }

    /**
     * Buy X Get Y: among the tiers the cart qualifies for, the one giving the most free pieces wins
     * (each tier once per order unless "repeat" is ticked). The cheapest eligible pieces become free.
     */
    public OfferResult applyOffers(List<Line> lines) {
        if (lines == null || lines.isEmpty()) return OfferResult.none();
        BigDecimal discount = BigDecimal.ZERO;
        List<String> labels = new ArrayList<>();
        String hint = null;
        Map<Object, Integer> free = new HashMap<>();

        for (Active a : activeDisplays()) {
            JsonNode offers = a.config().path("offers");
            if (!offers.path("enabled").asBoolean(false)) continue;
            List<Tier> tiers = tiers(offers);
            if (tiers.isEmpty()) continue;
            Set<UUID> eligibleCats = eligibleCategories(a, offers);

            List<Line> eligible = lines.stream()
                    .filter(l -> l.categoryId() != null && eligibleCats.contains(l.categoryId()) && l.quantity() > 0)
                    .toList();
            int n = eligible.stream().mapToInt(Line::quantity).sum();
            if (n == 0) continue;

            Tier best = null;
            int bestFree = 0;
            for (Tier t : tiers) {
                int f = t.freeFor(n);
                if (f > bestFree || (f == bestFree && f > 0 && best != null && t.need() > best.need())) {
                    best = t;
                    bestFree = f;
                }
            }
            bestFree = Math.min(bestFree, n);

            if (bestFree > 0) {
                // cheapest pieces first
                List<Line> byPrice = new ArrayList<>(eligible);
                byPrice.sort(Comparator.comparing(Line::unitPrice));
                int left = bestFree;
                for (Line l : byPrice) {
                    if (left == 0) break;
                    int take = Math.min(left, l.quantity());
                    free.merge(l.key(), take, Integer::sum);
                    discount = discount.add(l.unitPrice().multiply(BigDecimal.valueOf(take)));
                    left -= take;
                }
                labels.add(best.label());
            }

            // nudge towards the next better tier
            if (hint == null) {
                String word = offers.path("itemWord").asText("").trim();
                if (word.isEmpty()) word = "posters";
                int current = bestFree;
                Tier next = tiers.stream()
                        .filter(t -> t.need() > n && t.freeFor(t.need()) > current)
                        .min(Comparator.comparingInt(Tier::need))
                        .orElse(null);
                if (next != null) {
                    int more = next.need() - n;
                    hint = "Add " + more + " more " + (more == 1 ? singular(word) : word)
                            + " to get " + next.get() + " FREE (" + next.label() + ")";
                }
            }
        }
        return new OfferResult(discount, labels, hint, free);
    }

    private static String singular(String word) {
        return word.endsWith("s") && word.length() > 1 ? word.substring(0, word.length() - 1) : word;
    }

    private List<Tier> tiers(JsonNode offers) {
        List<Tier> out = new ArrayList<>();
        for (JsonNode t : offers.path("tiers")) {
            if (!t.path("enabled").asBoolean(true)) continue;
            int buy = t.path("buy").asInt(0);
            int get = t.path("get").asInt(0);
            if (buy >= 1 && get >= 1) out.add(new Tier(buy, get, t.path("repeat").asBoolean(false)));
        }
        return out;
    }

    /** Offer applies to the whole category tree, or only to the sub categories picked in the settings. */
    private Set<UUID> eligibleCategories(Active a, JsonNode offers) {
        Set<UUID> ids = new HashSet<>();
        JsonNode only = offers.path("categoryIds");
        if (only.isArray() && !only.isEmpty()) {
            for (JsonNode id : only) {
                try {
                    UUID u = UUID.fromString(id.asText());
                    if (a.treeIds().contains(u)) ids.addAll(categoryService.descendantIds(u));
                } catch (IllegalArgumentException ignored) {
                    // skip
                }
            }
        }
        if (ids.isEmpty()) ids.addAll(a.treeIds());
        JsonNode excluded = offers.path("excludeCategoryIds");
        for (JsonNode id : excluded) {
            try {
                ids.removeAll(categoryService.descendantIds(UUID.fromString(id.asText())));
            } catch (IllegalArgumentException ignored) {
                // skip
            }
        }
        return ids;
    }

    // ------------------------------------------------------------------ admin

    /** Settings as plain maps/lists: the web layer (Jackson 3) can't read or write Jackson 2 JsonNode. */
    public record AdminView(UUID categoryId, String categoryName, boolean enabled, Map<String, Object> config, LocalDateTime updatedAt) {}

    @SuppressWarnings("unchecked")
    public Map<String, Object> toMap(JsonNode node) {
        return node == null || node.isNull() ? null : objectMapper.convertValue(node, LinkedHashMap.class);
    }

    @Transactional(readOnly = true)
    public List<AdminView> listAll() {
        List<AdminView> out = new ArrayList<>();
        for (CategoryDisplay d : displayRepository.findAll()) {
            String name = categoryRepository.findById(d.getCategoryId()).map(Category::getName).orElse("(deleted category)");
            out.add(new AdminView(d.getCategoryId(), name, Boolean.TRUE.equals(d.getEnabled()), toMap(read(d.getConfigJson())), d.getUpdatedAt()));
        }
        return out;
    }

    @Transactional(readOnly = true)
    public AdminView get(UUID categoryId) {
        Category cat = categoryService.findCategoryById(categoryId);
        return displayRepository.findByCategoryId(categoryId)
                .map(d -> new AdminView(categoryId, cat.getName(), Boolean.TRUE.equals(d.getEnabled()), toMap(read(d.getConfigJson())), d.getUpdatedAt()))
                .orElse(new AdminView(categoryId, cat.getName(), false, null, null));
    }

    @Transactional
    @CacheEvict(value = {"products", "featuredProducts"}, allEntries = true)
    public AdminView save(UUID categoryId, Boolean enabled, Map<String, Object> raw) {
        Category cat = categoryService.findCategoryById(categoryId);
        if (raw == null) throw new BadRequestException("Settings must be a JSON object");
        JsonNode config = objectMapper.valueToTree(raw);
        validate((ObjectNode) config);
        String json;
        try {
            json = objectMapper.writeValueAsString(config);
        } catch (Exception e) {
            throw new BadRequestException("Settings could not be saved");
        }
        if (json.length() > MAX_CONFIG_CHARS) throw new BadRequestException("Settings are too large");

        CategoryDisplay d = displayRepository.findByCategoryId(categoryId).orElseGet(() -> {
            CategoryDisplay n = new CategoryDisplay();
            n.setCategoryId(categoryId);
            return n;
        });
        d.setConfigJson(json);
        if (enabled != null) d.setEnabled(enabled);
        d = displayRepository.save(d);
        forgetCache();
        return new AdminView(categoryId, cat.getName(), Boolean.TRUE.equals(d.getEnabled()), toMap(config), d.getUpdatedAt());
    }

    @Transactional
    @CacheEvict(value = {"products", "featuredProducts"}, allEntries = true)
    public void delete(UUID categoryId) {
        CategoryDisplay d = displayRepository.findByCategoryId(categoryId)
                .orElseThrow(() -> new NotFoundException("No display settings for this category"));
        displayRepository.delete(d);
        forgetCache();
    }

    private void validate(ObjectNode config) {
        JsonNode offers = config.path("offers");
        for (JsonNode t : offers.path("tiers")) {
            int buy = t.path("buy").asInt(0);
            int get = t.path("get").asInt(0);
            if (buy < 1 || get < 1 || buy > 1000 || get > 1000) {
                throw new BadRequestException("Offer: Buy and Get must be between 1 and 1000");
            }
        }
        Set<String> keys = new HashSet<>();
        for (JsonNode t : config.path("templates")) {
            String key = t.path("key").asText("");
            if (!TEMPLATE_KEY.matcher(key).matches()) {
                throw new BadRequestException("Template key '" + key + "' may only have small letters, digits, - and _");
            }
            if (!keys.add(key)) throw new BadRequestException("Two templates have the same key '" + key + "'");
        }
        JsonNode popup = config.path("popup");
        if (popup.has("delaySeconds")) {
            int delay = popup.path("delaySeconds").asInt(-1);
            if (delay < 0 || delay > 600) throw new BadRequestException("Popup delay must be 0 to 600 seconds");
        }
    }

    private JsonNode read(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }
}
