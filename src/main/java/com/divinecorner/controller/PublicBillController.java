package com.divinecorner.controller;

import com.divinecorner.dto.pos.PosDtos.PublicBillResponse;
import com.divinecorner.service.BillingService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * The bill link sent to the customer on WhatsApp. No login: the random bill id is the key,
 * and only that one bill (as it is now) is shown, without any shop-internal details.
 */
@RestController
@RequestMapping("/public/bills")
@RequiredArgsConstructor
public class PublicBillController {

    private final BillingService billingService;

    @GetMapping("/{id}")
    public ResponseEntity<PublicBillResponse> bill(@PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(billingService.publicBill(id));
    }
}
