package com.divinecorner.controller;

import com.divinecorner.dto.pos.PosDtos.*;
import com.divinecorner.dto.response.PageResponse;
import com.divinecorner.service.BillingService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Counter billing (POS) and customer dues. Admin only.
 */
@RestController
@RequestMapping("/admin/pos")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminPosController {

    private final BillingService billingService;

    @PostMapping("/bills")
    public ResponseEntity<BillResponse> createBill(@AuthenticationPrincipal UUID adminId,
                                                   @Valid @RequestBody CreateBillRequest request) {
        return ResponseEntity.ok(billingService.createBill(adminId, request));
    }

    @GetMapping("/bills")
    public ResponseEntity<PageResponse<BillResponse>> searchBills(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "false") boolean includeVoided,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(billingService.searchBills(from, to, q, includeVoided, page, size));
    }

    @GetMapping("/bills/{id}")
    public ResponseEntity<BillResponse> getBill(@PathVariable UUID id) {
        return ResponseEntity.ok(billingService.getBill(id));
    }

    /** Edit a saved bill (items, prices, points, payment, notes, customer). */
    @PutMapping("/bills/{id}")
    public ResponseEntity<BillResponse> updateBill(@AuthenticationPrincipal UUID adminId, @PathVariable UUID id,
                                                   @Valid @RequestBody CreateBillRequest request) {
        return ResponseEntity.ok(billingService.updateBill(adminId, id, request));
    }

    /** Record that the TDC points WhatsApp message was sent (once per bill). */
    @PostMapping("/bills/{id}/loyalty-message")
    public ResponseEntity<BillResponse> loyaltyMessageSent(@PathVariable UUID id) {
        return ResponseEntity.ok(billingService.markLoyaltyMessageSent(id));
    }

    @PostMapping("/bills/{id}/payments")
    public ResponseEntity<BillResponse> recordPayment(@AuthenticationPrincipal UUID adminId, @PathVariable UUID id,
                                                      @Valid @RequestBody RecordPaymentRequest request) {
        return ResponseEntity.ok(billingService.recordPayment(adminId, id, request));
    }

    @PostMapping("/bills/{id}/void")
    public ResponseEntity<BillResponse> voidBill(@AuthenticationPrincipal UUID adminId, @PathVariable UUID id,
                                                 @Valid @RequestBody VoidBillRequest request) {
        return ResponseEntity.ok(billingService.voidBill(adminId, id, request));
    }

    @PostMapping("/dues/manual")
    public ResponseEntity<BillResponse> manualDue(@AuthenticationPrincipal UUID adminId,
                                                  @Valid @RequestBody ManualDueRequest request) {
        return ResponseEntity.ok(billingService.createManualDue(adminId, request));
    }

    @PostMapping("/bills/{id}/discount")
    public ResponseEntity<BillResponse> discount(@PathVariable UUID id, @Valid @RequestBody BillDiscountRequest request) {
        return ResponseEntity.ok(billingService.applyBillDiscount(id, request));
    }

    @PutMapping("/bills/{id}/due-date")
    public ResponseEntity<BillResponse> setDueDate(@PathVariable UUID id, @RequestBody DueDateRequest request) {
        return ResponseEntity.ok(billingService.setDueDate(id, request));
    }

    @GetMapping("/customers/{phone}/ledger")
    public ResponseEntity<LedgerResponse> ledger(@PathVariable String phone) {
        return ResponseEntity.ok(billingService.ledger(phone));
    }

    @PostMapping("/customers/{phone}/reminded")
    public ResponseEntity<Void> reminded(@PathVariable String phone) {
        billingService.markReminded(phone);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/dues")
    public ResponseEntity<List<DueCustomerResponse>> dues() {
        return ResponseEntity.ok(billingService.dueCustomers());
    }

    /** Billing customers: everyone billed at the counter, with totals. */
    @GetMapping("/customers")
    public ResponseEntity<List<BillingCustomerResponse>> billingCustomers() {
        return ResponseEntity.ok(billingService.billingCustomers());
    }

    /** New-bill search: name or number containing q, from billing + registered customers. */
    @GetMapping("/customers/search")
    public ResponseEntity<List<CustomerSearchResult>> searchCustomers(@RequestParam("q") String q,
                                                                      @RequestParam(value = "limit", defaultValue = "10") int limit) {
        return ResponseEntity.ok(billingService.searchCustomers(q, limit));
    }

    @GetMapping("/customers/{phone}/bills")
    public ResponseEntity<List<BillResponse>> customerBills(@PathVariable String phone) {
        return ResponseEntity.ok(billingService.customerBills(phone));
    }

    /** Customers whose money (advance) the shop is holding. */
    @GetMapping("/advances")
    public ResponseEntity<List<AdvanceBalanceResponse>> advances() {
        return ResponseEntity.ok(billingService.advanceCustomers());
    }

    @GetMapping("/customers/{phone}/advance")
    public ResponseEntity<AdvanceBalanceResponse> advance(@PathVariable String phone) {
        return ResponseEntity.ok(billingService.advanceBalance(phone));
    }

    /** Take an advance, or hand it back. */
    @PostMapping("/customers/{phone}/advance")
    public ResponseEntity<AdvanceBalanceResponse> changeAdvance(@AuthenticationPrincipal UUID adminId, @PathVariable String phone,
                                                                @Valid @RequestBody AdvanceRequest request) {
        return ResponseEntity.ok(billingService.changeAdvance(adminId, phone, request));
    }

    /** Name for a mobile number (from bills, loyalty, registered customers, online orders). */
    @GetMapping("/customers/{phone}/name")
    public ResponseEntity<CustomerNameResponse> customerName(@PathVariable String phone) {
        return ResponseEntity.ok(billingService.customerName(phone));
    }

    @PostMapping("/customers/{phone}/payments")
    public ResponseEntity<List<BillResponse>> collectFromCustomer(@AuthenticationPrincipal UUID adminId, @PathVariable String phone,
                                                                  @Valid @RequestBody RecordPaymentRequest request) {
        return ResponseEntity.ok(billingService.collectFromCustomer(adminId, phone, request));
    }
}
