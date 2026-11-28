package com.divinecorner.controller;

import com.divinecorner.dto.loyalty.LoyaltyDtos.*;
import com.divinecorner.dto.response.PageResponse;
import com.divinecorner.service.LoyaltyService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** Loyalty points program: rules, customer balances, manual corrections. Admin only. */
@RestController
@RequestMapping("/admin/loyalty")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminLoyaltyController {

    private final LoyaltyService loyaltyService;

    @GetMapping("/settings")
    public ResponseEntity<LoyaltySettingsResponse> settings() {
        return ResponseEntity.ok(loyaltyService.getSettings());
    }

    @PutMapping("/settings")
    public ResponseEntity<LoyaltySettingsResponse> updateSettings(@Valid @RequestBody LoyaltySettingsRequest request) {
        return ResponseEntity.ok(loyaltyService.updateSettings(request));
    }

    @GetMapping("/customers")
    public ResponseEntity<PageResponse<LoyaltyAccountResponse>> customers(
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "30") int size) {
        return ResponseEntity.ok(loyaltyService.accounts(q, page, size));
    }

    /** Always 200: a number that never bought anything simply has 0 points. */
    @GetMapping("/customers/{phone}")
    public ResponseEntity<LoyaltyAccountResponse> customer(@PathVariable String phone) {
        return ResponseEntity.ok(loyaltyService.account(phone));
    }

    // ---- free gifts

    @GetMapping("/gifts")
    public ResponseEntity<List<LoyaltyGiftResponse>> gifts(@RequestParam(defaultValue = "false") boolean activeOnly) {
        return ResponseEntity.ok(loyaltyService.gifts(activeOnly));
    }

    @PostMapping("/gifts")
    public ResponseEntity<LoyaltyGiftResponse> addGift(@Valid @RequestBody LoyaltyGiftRequest request) {
        return ResponseEntity.ok(loyaltyService.saveGift(null, request));
    }

    @PutMapping("/gifts/{id}")
    public ResponseEntity<LoyaltyGiftResponse> updateGift(@PathVariable UUID id, @Valid @RequestBody LoyaltyGiftRequest request) {
        return ResponseEntity.ok(loyaltyService.saveGift(id, request));
    }

    @DeleteMapping("/gifts/{id}")
    public ResponseEntity<Void> deleteGift(@PathVariable UUID id) {
        loyaltyService.deleteGift(id);
        return ResponseEntity.noContent().build();
    }

    /** Give a free gift for points without making a bill. */
    @PostMapping("/customers/{phone}/gift")
    public ResponseEntity<LoyaltyAccountResponse> giveGift(@AuthenticationPrincipal UUID adminId, @PathVariable String phone,
                                                           @Valid @RequestBody LoyaltyGiftRedeemRequest request) {
        return ResponseEntity.ok(loyaltyService.redeemGift(adminId, phone, request));
    }

    @PostMapping("/customers/{phone}/adjust")
    public ResponseEntity<LoyaltyAccountResponse> adjust(@AuthenticationPrincipal UUID adminId, @PathVariable String phone,
                                                         @Valid @RequestBody LoyaltyAdjustRequest request) {
        return ResponseEntity.ok(loyaltyService.adjust(adminId, phone, request));
    }
}
