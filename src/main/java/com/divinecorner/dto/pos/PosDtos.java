package com.divinecorner.dto.pos;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Request/response shapes for counter billing (POS), dues, expenses and analytics.
 */
public final class PosDtos {

    private PosDtos() {
    }

    // ------------------------------------------------------------------ billing

    public record BillItemRequest(
            /** Null = item typed by hand (not in inventory, no stock change); then name is required. */
            UUID productId,
            @Size(max = 200) String name,
            @NotNull @Min(1) Integer quantity,
            /** Price actually charged per unit (after bargaining). */
            @NotNull @DecimalMin(value = "0.01") BigDecimal unitPrice) {
    }

    public record CreateBillRequest(
            @Size(max = 100) String customerName,
            @NotBlank String customerPhone,
            @NotEmpty @Size(max = 200) List<@Valid BillItemRequest> items,
            /** Null = paid in full. */
            @DecimalMin(value = "0.00") BigDecimal amountPaid,
            String paymentMethod,
            @Size(max = 1000) String notes,
            /** Promise date for the due part (optional). */
            LocalDate dueDate,
            /** Bargain on the whole bill ("₹30 bill, settled at ₹20" -> 10). Not a due. */
            @DecimalMin(value = "0.00") BigDecimal billDiscount,
            /** Loyalty points the customer spends on this bill (taken off after the bargain). */
            @Min(0) Long redeemPoints,
            /** Free gifts taken for points instead of money off (one id per gift). */
            @Size(max = 20) List<UUID> giftIds,
            /** Date of the sale for a back-dated entry; null = now (on edit: keep the old date). Never in the future. */
            LocalDate billDate,
            /** Part of the bill paid from the customer's advance (new bills only; not included in amountPaid). */
            @DecimalMin(value = "0.00") BigDecimal useAdvance,
            /** Money given on top of a fully paid bill (new bills only) and where it goes: ADVANCE or OLD_DUE. */
            @DecimalMin(value = "0.00") BigDecimal extraAmount,
            String extraTo) {
    }

    /** Lower the price of an existing bill after a bargain; reduces what is owed, never a payment. */
    public record BillDiscountRequest(
            @NotNull @DecimalMin(value = "0.01") BigDecimal amount,
            @Size(max = 500) String note) {
    }

    /** An item in a hand-written due entry; productId is optional and never moves stock. */
    public record ManualItemRequest(
            UUID productId,
            @Size(max = 200) String name,
            @NotNull @Min(1) Integer quantity,
            @NotNull @DecimalMin(value = "0.01") BigDecimal unitPrice) {
    }

    /** Record an old / off-system credit sale: who took what, when, total, paid and due. */
    public record ManualDueRequest(
            @Size(max = 100) String customerName,
            @NotBlank String customerPhone,
            LocalDate billDate,
            @NotEmpty @Size(max = 100) List<@Valid ManualItemRequest> items,
            @DecimalMin(value = "0.00") BigDecimal amountPaid,
            String paymentMethod,
            LocalDate dueDate,
            @Size(max = 1000) String notes) {
    }

    public record DueDateRequest(LocalDate dueDate) {
    }

    public record BillItemResponse(
            UUID productId,
            String productName,
            String productSku,
            Integer quantity,
            BigDecimal mrp,
            BigDecimal unitPrice,
            BigDecimal costPrice,
            BigDecimal subtotal,
            BigDecimal pointsDiscount) {
    }

    public record PaymentResponse(UUID id, BigDecimal amount, String paymentMethod, String note, String paidAt) {
    }

    public record BillResponse(
            UUID id,
            String billNumber,
            String billDate,
            String customerName,
            String customerPhone,
            List<BillItemResponse> items,
            int totalQuantity,
            BigDecimal subtotal,
            BigDecimal discount,
            BigDecimal total,
            BigDecimal amountPaid,
            BigDecimal amountDue,
            String paymentMethod,
            String notes,
            String createdBy,
            boolean voided,
            String voidReason,
            String source,
            LocalDate dueDate,
            BigDecimal writtenOff,
            List<PaymentResponse> payments,
            Long loyaltyPointsEarned,
            Long loyaltyPointsRedeemed,
            BigDecimal loyaltyRedeemedValue,
            Long loyaltyBalanceAfter,
            BigDecimal paidAtBilling,
            String editedAt,
            int editCount,
            Long loyaltyGiftPoints,
            String loyaltyGifts,
            List<UUID> loyaltyGiftIds,
            String loyaltyMsgSentAt,
            BigDecimal advanceUsed,
            BigDecimal advanceAdded,
            BigDecimal oldDuePaid) {
    }

    /** One item on the customer's own bill link (no cost price). */
    public record PublicBillItem(String productName, Integer quantity, BigDecimal mrp, BigDecimal unitPrice,
                                 BigDecimal subtotal, BigDecimal pointsDiscount) {
    }

    /**
     * The bill as the customer sees it from the link sent on WhatsApp: only what the printed receipt shows.
     * Mobile is masked; no cost price, cashier, payment history or edit details.
     */
    public record PublicBillResponse(
            UUID id,
            String billNumber,
            String billDate,
            String customerName,
            String customerPhone,
            List<PublicBillItem> items,
            int totalQuantity,
            BigDecimal subtotal,
            BigDecimal discount,
            BigDecimal total,
            BigDecimal amountPaid,
            BigDecimal amountDue,
            String paymentMethod,
            String notes,
            boolean voided,
            String voidReason,
            Long loyaltyPointsEarned,
            Long loyaltyPointsRedeemed,
            BigDecimal loyaltyRedeemedValue,
            Long loyaltyBalanceAfter,
            Long loyaltyGiftPoints,
            String loyaltyGifts,
            BigDecimal advanceUsed,
            BigDecimal advanceAdded,
            BigDecimal oldDuePaid) {
    }

    public record RecordPaymentRequest(
            @NotNull @DecimalMin(value = "0.01") BigDecimal amount,
            String paymentMethod,
            @Size(max = 500) String note,
            /** Day the money was received; defaults to today, cannot be in the future. */
            LocalDate paidOn,
            /** true = forgive this amount instead of receiving it (closes the account). */
            Boolean writeOff) {
    }

    public record VoidBillRequest(@NotBlank @Size(max = 500) String reason) {
    }

    public record DueCustomerResponse(
            String customerPhone,
            String customerName,
            BigDecimal totalDue,
            long billCount,
            String lastBillDate,
            LocalDate oldestBillDate,
            long daysOutstanding,
            LocalDate nextDueDate,
            /** OVERDUE, DUE_TODAY, STALE (no promise date, older than 30 days), UPCOMING, NO_DATE */
            String status,
            String lastRemindedAt,
            int remindCount) {
    }

    public record LedgerEntry(
            String date,
            /** BILL, PAYMENT, WRITE_OFF, ADVANCE (left with the shop), ADVANCE_RETURN */
            String type,
            UUID billId,
            String reference,
            String description,
            BigDecimal debit,
            BigDecimal credit,
            BigDecimal balance,
            String method,
            String note) {
    }

    public record LedgerResponse(
            String customerPhone,
            String customerName,
            BigDecimal totalPurchased,
            BigDecimal totalPaid,
            BigDecimal totalWrittenOff,
            /** What the customer owes minus their advance; negative = the shop holds their money. */
            BigDecimal balance,
            boolean settled,
            LocalDate nextDueDate,
            String lastRemindedAt,
            int remindCount,
            List<LedgerEntry> entries,
            /** Unpaid on bills, before counting the advance. */
            BigDecimal totalDue,
            BigDecimal advance) {
    }

    /** Take an advance from a customer, or hand it back. */
    public record AdvanceRequest(
            @NotNull @DecimalMin(value = "0.01") BigDecimal amount,
            String paymentMethod,
            @Size(max = 500) String note,
            /** true = money given back to the customer. */
            Boolean giveBack) {
    }

    public record AdvanceBalanceResponse(String customerPhone, String customerName, BigDecimal advance, String lastEntryAt) {
    }

    // ------------------------------------------------------------------ expenses

    public record ExpenseRequest(
            LocalDate expenseDate,
            @NotBlank @Size(max = 60) String category,
            @NotNull @DecimalMin(value = "0.01") BigDecimal amount,
            String paymentMethod,
            @Size(max = 500) String note) {
    }

    public record ExpenseResponse(
            UUID id,
            LocalDate expenseDate,
            String category,
            BigDecimal amount,
            String paymentMethod,
            String note,
            String createdAt) {
    }

    // ------------------------------------------------------------------ analytics

    public record PeriodStats(
            BigDecimal onlineSales,
            long onlineOrders,
            BigDecimal offlineSales,
            long offlineBills,
            BigDecimal totalSales,
            BigDecimal grossProfit,
            BigDecimal collected,
            BigDecimal expenses,
            BigDecimal purchases,
            BigDecimal netProfit) {
    }

    public record DailyPoint(LocalDate date, BigDecimal online, BigDecimal offline) {
    }

    public record TopProduct(UUID productId, String name, long quantity, BigDecimal revenue) {
    }

    public record NameAmount(String name, BigDecimal amount) {
    }

    public record AnalyticsResponse(
            LocalDate today,
            PeriodStats todayStats,
            PeriodStats monthStats,
            List<DailyPoint> daily,
            BigDecimal outstandingDue,
            long dueCustomers,
            long totalCustomers,
            long newCustomersThisMonth,
            long pendingOrders,
            long lowStockProducts,
            long activeProducts,
            List<TopProduct> topProducts,
            List<NameAmount> expenseByCategory) {
    }

    /** Known name for a mobile number; name is null when nothing is on record. */
    public record CustomerNameResponse(String phone, String name, String source) {
    }

    /** Someone billed at the counter (from saved bills), with totals. */
    public record BillingCustomerResponse(String phone, String name, long bills, BigDecimal totalBilled, BigDecimal totalDue,
                                          String firstBill, String lastBill, boolean registered) {
    }

    /** New-bill customer search hit. source = BILLING, REGISTERED or BOTH. */
    public record CustomerSearchResult(String phone, String name, String source) {
    }
}
