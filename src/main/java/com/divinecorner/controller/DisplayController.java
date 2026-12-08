package com.divinecorner.controller;

import com.divinecorner.dto.response.ApiResponse;
import com.divinecorner.service.DisplayService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Customise Display: public read for the storefront, admin read/write. */
@RestController
@RequiredArgsConstructor
public class DisplayController {

    private final DisplayService displayService;

    /** Every enabled settings document with the category ids it covers (storefront: popups, offer bar, look). */
    @GetMapping("/categories/displays")
    public ResponseEntity<List<Map<String, Object>>> activeDisplays() {
        return ResponseEntity.ok(displayService.activeDisplays().stream().map(this::toPublic).toList());
    }

    /** Settings that cover one category (its own or its parent's); empty object when none. */
    @GetMapping("/categories/{id}/display")
    public ResponseEntity<Map<String, Object>> forCategory(@PathVariable UUID id) {
        return ResponseEntity.ok(displayService.forCategory(id).map(this::toPublic).orElseGet(Map::of));
    }

    @GetMapping("/admin/display")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<List<DisplayService.AdminView>> list() {
        return ResponseEntity.ok(displayService.listAll());
    }

    @GetMapping("/admin/display/{categoryId}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<DisplayService.AdminView> get(@PathVariable UUID categoryId) {
        return ResponseEntity.ok(displayService.get(categoryId));
    }

    public record SaveRequest(Boolean enabled, Map<String, Object> config) {}

    @PutMapping("/admin/display/{categoryId}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<DisplayService.AdminView> save(@PathVariable UUID categoryId, @RequestBody SaveRequest body) {
        return ResponseEntity.ok(displayService.save(categoryId, body.enabled(), body.config()));
    }

    @DeleteMapping("/admin/display/{categoryId}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse> delete(@PathVariable UUID categoryId) {
        displayService.delete(categoryId);
        return ResponseEntity.ok(ApiResponse.builder().success(true).message("Display settings removed").build());
    }

    private Map<String, Object> toPublic(DisplayService.Active a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("categoryId", a.categoryId());
        m.put("categoryName", a.categoryName());
        m.put("treeIds", a.treeIds());
        m.put("config", displayService.toMap(a.config()));
        return m;
    }
}
