package com.divinecorner.service;

import com.divinecorner.entity.Category;
import com.divinecorner.entity.CategoryDisplay;
import com.divinecorner.entity.Product;
import com.divinecorner.repository.CategoryDisplayRepository;
import com.divinecorner.repository.CategoryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Buy X Get Y engine and size prices (Customise Display offers). */
class DisplayOffersTest {

    private final UUID posters = UUID.randomUUID();
    private final UUID anime = UUID.randomUUID();
    private final UUID bookmarks = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();
    private DisplayService service;
    private String config;

    @BeforeEach
    void setUp() {
        config = """
                {"offers":{"enabled":true,"itemWord":"posters","excludeCategoryIds":["%s"],
                 "tiers":[{"buy":1,"get":1},{"buy":6,"get":3},{"buy":10,"get":20},{"buy":20,"get":45}]},
                 "templates":[{"key":"hang-wall","layout":"hang","frames":1},{"key":"frames-3","layout":"frames","frames":3}]}
                """.formatted(bookmarks);
        service = build(config);
    }

    private DisplayService build(String json) {
        CategoryDisplayRepository displays = mock(CategoryDisplayRepository.class);
        CategoryRepository categories = mock(CategoryRepository.class);
        CategoryService categoryService = mock(CategoryService.class);
        CategoryDisplay d = new CategoryDisplay();
        d.setCategoryId(posters);
        d.setEnabled(true);
        d.setConfigJson(json);
        when(displays.findByEnabledTrue()).thenReturn(List.of(d));
        Category cat = Category.builder().id(posters).name("Posters").active(true).build();
        when(categories.findById(posters)).thenReturn(Optional.of(cat));
        when(categoryService.descendantIds(any())).thenAnswer(inv -> {
            UUID id = inv.getArgument(0);
            return id.equals(posters) ? List.of(posters, anime, bookmarks) : List.of(id);
        });
        return new DisplayService(displays, categories, categoryService);
    }

    private DisplayService.Line line(Object key, UUID cat, String price, int qty) {
        return new DisplayService.Line(key, cat, new BigDecimal(price), qty);
    }

    @Test
    void oneItemNoDiscountButHint() {
        var r = service.applyOffers(List.of(line("a", anime, "69", 1)));
        assertEquals(0, r.discount().signum());
        assertEquals("Add 1 more poster to get 1 FREE (BUY 1 GET 1 FREE)", r.hint());
    }

    @Test
    void buyOneGetOneMakesCheapestFree() {
        var r = service.applyOffers(List.of(line("a", anime, "69", 1), line("b", posters, "45", 1)));
        assertEquals(new BigDecimal("45"), r.discount());
        assertEquals(List.of("BUY 1 GET 1 FREE"), r.labels());
        assertEquals(Map.of("b", 1), r.freeQuantity());
    }

    @Test
    void nineGetsThreeFreeAndOnlyOncePerOrder() {
        var r = service.applyOffers(List.of(line("a", anime, "69", 9)));
        assertEquals(new BigDecimal("207"), r.discount());           // 3 × 69
        assertEquals(List.of("BUY 6 GET 3 FREE"), r.labels());
        assertTrue(r.hint().startsWith("Add 21 more posters to get 20 FREE"));
    }

    @Test
    void biggestTier() {
        var r = service.applyOffers(List.of(line("a", anime, "69", 65)));
        assertEquals(new BigDecimal("3105"), r.discount());          // 45 × 69
        assertNull(r.hint());
    }

    @Test
    void excludedAndOtherCategoriesDontCount() {
        var r = service.applyOffers(List.of(line("a", anime, "69", 1), line("b", bookmarks, "30", 1), line("c", other, "10", 3)));
        assertEquals(0, r.discount().signum());
    }

    @Test
    void repeatTier() {
        DisplayService s = build("""
                {"offers":{"enabled":true,"tiers":[{"buy":1,"get":1,"repeat":true}]}}""");
        var r = s.applyOffers(List.of(line("a", anime, "50", 5)));
        assertEquals(new BigDecimal("100"), r.discount());           // 2 of 5 free
    }

    @Test
    void offersOffMeansNoDiscount() {
        DisplayService s = build("""
                {"offers":{"enabled":false,"tiers":[{"buy":1,"get":1}]}}""");
        assertEquals(0, s.applyOffers(List.of(line("a", anime, "50", 4))).discount().signum());
    }

    @Test
    void lookUsesProductFrames() {
        Product p = new Product();
        p.setCategory(Category.builder().id(anime).name("Anime").build());
        p.setDisplayTemplate("frames-3");
        assertEquals(3, service.lookFor(p).get("frames"));
        p.setDisplayFrames(5);
        assertEquals(5, service.lookFor(p).get("frames"));
        p.setDisplayTemplate("missing");
        assertNull(service.lookFor(p));
        p.setDisplayTemplate(null);
        assertNull(service.lookFor(p));
    }

    @Test
    void sizePrices() {
        Product p = new Product();
        p.setPrice(new BigDecimal("99"));
        p.setDiscountPrice(new BigDecimal("79"));
        p.setSizePrices("A4:69:149,A6:45,bad,A3:x");
        assertEquals(new BigDecimal("69"), p.unitPriceFor("a4"));
        assertEquals(new BigDecimal("149"), p.mrpFor("A4"));
        assertEquals(new BigDecimal("45"), p.unitPriceFor("A6"));
        assertEquals(new BigDecimal("45"), p.mrpFor("A6"));
        assertEquals(new BigDecimal("79"), p.unitPriceFor("A5"));
        assertEquals(new BigDecimal("79"), p.unitPriceFor(null));
        assertEquals(2, Product.parseSizePrices(p.getSizePrices()).size());
    }
}
