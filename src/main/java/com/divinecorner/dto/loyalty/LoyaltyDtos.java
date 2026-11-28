package com.divinecorner.dto.loyalty;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Request/response shapes for the loyalty points program. */
public final class LoyaltyDtos {

    private LoyaltyDtos() {
    }

    public record LoyaltySettingsRequest(
            /** Ignored: the program is ON when any earning place is ticked. */
            Boolean enabled,
            @Size(max = 60) String programName,
            /** % of the bill amount given back, 0 - 100. */
            @NotNull @DecimalMin("0.00") @DecimalMax("100.00") BigDecimal earnPercent,
            /** Rs 1 = this many points. */
            @NotNull @DecimalMin("0.01") @DecimalMax("10000.00") BigDecimal pointsPerRupee,
            @Min(0) Long minRedeemPoints,
            /** Where points are earned; null keeps the current choice. */
            Boolean earnOnPos,
            Boolean earnOnOnline,
            Boolean earnOnManual,
            /** Points come off only on bills of at least this many rupees (0 = any bill). */
            @DecimalMin("0.00") BigDecimal redeemMinBill) {
    }

    public record LoyaltySettingsResponse(
            boolean enabled,
            String programName,
            BigDecimal earnPercent,
            BigDecimal pointsPerRupee,
            long minRedeemPoints,
            boolean earnOnPos,
            boolean earnOnOnline,
            boolean earnOnManual,
            BigDecimal redeemMinBill,
            /** Rupee value of a single point, for display. */
            BigDecimal rupeesPerPoint,
            long customers,
            long outstandingPoints,
            BigDecimal outstandingValue,
            String updatedAt) {
    }

    public record LoyaltyTransactionResponse(
            UUID id,
            String type,
            long points,
            long balanceAfter,
            BigDecimal amount,
            UUID billId,
            UUID orderId,
            String billNumber,
            String note,
            String createdAt) {
    }

    public record LoyaltyAccountResponse(
            String customerPhone,
            String customerName,
            long balance,
            /** What the balance is worth off a bill today. */
            BigDecimal balanceValue,
            long totalEarned,
            long totalRedeemed,
            String lastActivity,
            List<LoyaltyTransactionResponse> transactions) {
    }

    public record LoyaltyGiftRequest(
            @NotNull @Size(min = 1, max = 100) String name,
            @NotNull @Min(1) Long pointsCost,
            Boolean active) {
    }

    public record LoyaltyGiftResponse(UUID id, String name, long pointsCost, boolean active) {
    }

    /** Give a free gift for points without making a bill. */
    public record LoyaltyGiftRedeemRequest(
            @NotNull UUID giftId,
            @Size(max = 100) String customerName,
            @Size(max = 300) String note) {
    }

    /** What a logged-in customer sees on their website profile. */
    public record MyLoyaltyResponse(
            boolean enabled,
            String programName,
            String phone,
            long balance,
            BigDecimal balanceValue,
            BigDecimal earnPercent,
            BigDecimal redeemMinBill,
            List<LoyaltyGiftResponse> gifts,
            List<MyLoyaltyEntry> history) {
    }

    public record MyLoyaltyEntry(String date, String type, long points, String detail) {
    }

    /** Admin correction: positive adds points, negative takes them away. */
    public record LoyaltyAdjustRequest(
            @NotNull Long points,
            @Size(max = 100) String customerName,
            @NotNull @Size(min = 2, max = 300) String note) {
    }
}
