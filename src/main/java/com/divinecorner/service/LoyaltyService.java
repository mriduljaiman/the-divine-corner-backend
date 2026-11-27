package com.divinecorner.service;

import com.divinecorner.dto.loyalty.LoyaltyDtos.*;
import com.divinecorner.dto.response.PageResponse;
import com.divinecorner.entity.LoyaltyAccount;
import com.divinecorner.entity.LoyaltySettings;
import com.divinecorner.entity.LoyaltyTransaction;
import com.divinecorner.entity.OfflineBill;
import com.divinecorner.entity.Order;
import com.divinecorner.exception.BadRequestException;
import com.divinecorner.repository.LoyaltyAccountRepository;
import com.divinecorner.repository.LoyaltySettingsRepository;
import com.divinecorner.repository.LoyaltyTransactionRepository;
import com.divinecorner.tenant.TenantContext;
import com.divinecorner.utils.TimeUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * TDC loyalty points.
 *
 * A bill earns floor(amount x earnPercent% x pointsPerRupee) points; points are spent at the counter at
 * 1 / pointsPerRupee rupees each. Balances only change through {@link LoyaltyTransaction} rows, and every
 * balance change locks the customer's account row, so two counters can't spend the same points.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoyaltyService {

    public static final String EARN = "EARN";
    public static final String REDEEM = "REDEEM";
    public static final String EARN_REVERSED = "EARN_REVERSED";
    public static final String REDEEM_REFUNDED = "REDEEM_REFUNDED";
    public static final String ADJUST = "ADJUST";

    /** Sales channels that can each be switched on for earning. */
    public static final String POS = "POS";
    public static final String ONLINE = "ONLINE";
    public static final String MANUAL = "MANUAL";

    private final LoyaltySettingsRepository settingsRepository;
    private final LoyaltyAccountRepository accountRepository;
    private final LoyaltyTransactionRepository transactionRepository;

    // ------------------------------------------------------------------ settings

    @Transactional(readOnly = true)
    public LoyaltySettings settings() {
        String shop = TenantContext.currentShopId();
        return settingsRepository.findById(shop).orElseGet(() -> LoyaltySettings.builder().shopId(shop).build());
    }

    @Transactional(readOnly = true)
    public LoyaltySettingsResponse getSettings() {
        return toResponse(settings());
    }

    @Transactional
    public LoyaltySettingsResponse updateSettings(LoyaltySettingsRequest req) {
        LoyaltySettings s = settings();
        s.setEnabled(req.enabled());
        if (req.programName() != null && !req.programName().isBlank()) s.setProgramName(req.programName().trim());
        s.setEarnPercent(req.earnPercent().setScale(2, RoundingMode.HALF_UP));
        s.setPointsPerRupee(req.pointsPerRupee().setScale(2, RoundingMode.HALF_UP));
        s.setMinRedeemPoints(req.minRedeemPoints() == null ? 0L : req.minRedeemPoints());
        if (req.earnOnPos() != null) s.setEarnOnPos(req.earnOnPos());
        if (req.earnOnOnline() != null) s.setEarnOnOnline(req.earnOnOnline());
        if (req.earnOnManual() != null) s.setEarnOnManual(req.earnOnManual());
        s = settingsRepository.saveAndFlush(s);
        log.info("Loyalty settings updated: enabled={}, earn={}%, Rs1={} points, min={}, pos/online/manual={}/{}/{}",
                s.getEnabled(), s.getEarnPercent(), s.getPointsPerRupee(), s.getMinRedeemPoints(),
                earnsOn(s, POS), earnsOn(s, ONLINE), earnsOn(s, MANUAL));
        return toResponse(s);
    }

    // ------------------------------------------------------------------ maths (shared with the POS screen)

    /** Points a purchase of {@code amount} earns. */
    public static long pointsFor(BigDecimal amount, LoyaltySettings s) {
        if (amount == null || amount.signum() <= 0 || !Boolean.TRUE.equals(s.getEnabled())) return 0;
        return amount.multiply(s.getEarnPercent()).multiply(s.getPointsPerRupee())
                .divide(BigDecimal.valueOf(100), 0, RoundingMode.FLOOR).longValue();
    }

    /** Is earning switched on for this channel (POS / ONLINE / MANUAL)? Older rows without the flag: POS only. */
    public static boolean earnsOn(LoyaltySettings s, String channel) {
        if (!Boolean.TRUE.equals(s.getEnabled())) return false;
        return switch (channel) {
            case ONLINE -> Boolean.TRUE.equals(s.getEarnOnOnline());
            case MANUAL -> Boolean.TRUE.equals(s.getEarnOnManual());
            default -> !Boolean.FALSE.equals(s.getEarnOnPos());
        };
    }

    /** Rupee value of {@code points}, rounded down to the paisa. */
    public static BigDecimal valueOf(long points, LoyaltySettings s) {
        if (points <= 0) return BigDecimal.ZERO.setScale(2);
        return BigDecimal.valueOf(points).divide(s.getPointsPerRupee(), 2, RoundingMode.DOWN);
    }

    /** The most points that fit in a bill of {@code amount}. */
    public static long pointsCovering(BigDecimal amount, LoyaltySettings s) {
        if (amount == null || amount.signum() <= 0) return 0;
        return amount.multiply(s.getPointsPerRupee()).setScale(0, RoundingMode.FLOOR).longValue();
    }

    // ------------------------------------------------------------------ used by billing (inside its transaction)

    /** Result of taking points off a bill before it is saved. */
    public record Redemption(LoyaltyAccount account, long points, BigDecimal value) {
    }

    /**
     * Check and reserve a redemption for a bill that is about to be created. The account stays locked until
     * the billing transaction commits; {@link #recordBill} writes the ledger rows once the bill has an id.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Redemption prepareRedemption(String phone, Long requestedPoints, BigDecimal billAmount) {
        if (requestedPoints == null || requestedPoints <= 0) return null;
        LoyaltySettings s = settings();
        if (!Boolean.TRUE.equals(s.getEnabled())) {
            throw new BadRequestException("Loyalty points are switched off");
        }
        LoyaltyAccount account = lockAccount(phone, null);
        long balance = account.getBalance();
        if (requestedPoints > balance) {
            throw new BadRequestException("Customer has only " + Math.max(balance, 0) + " points");
        }
        if (balance < s.getMinRedeemPoints()) {
            throw new BadRequestException("At least " + s.getMinRedeemPoints() + " points are needed to redeem");
        }
        long max = pointsCovering(billAmount, s);
        if (requestedPoints > max) {
            throw new BadRequestException("Only " + max + " points can be used on a bill of Rs " + billAmount);
        }
        return new Redemption(account, requestedPoints, valueOf(requestedPoints, s));
    }

    /**
     * Write the points movements of a freshly saved bill (redeemed first, then earned on what is charged)
     * and stamp the figures on the bill for the receipt.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordBill(OfflineBill bill, Redemption redemption, UUID adminId) {
        LoyaltySettings s = settings();
        String channel = MANUAL.equals(bill.getSource()) ? MANUAL : POS;
        long earned = earnsOn(s, channel) ? pointsFor(bill.getTotal(), s) : 0;
        if (redemption == null && earned == 0) return;

        LoyaltyAccount account = redemption != null ? redemption.account() : lockAccount(bill.getCustomerPhone(), bill.getCustomerName());
        if (bill.getCustomerName() != null) account.setCustomerName(bill.getCustomerName());
        if (redemption != null) {
            move(account, REDEEM, -redemption.points(), redemption.value(), bill, adminId, null);
            account.setTotalRedeemed(account.getTotalRedeemed() + redemption.points());
            bill.setLoyaltyPointsRedeemed(redemption.points());
            bill.setLoyaltyRedeemedValue(redemption.value());
        }
        if (earned > 0) {
            move(account, EARN, earned, bill.getTotal(), bill, adminId,
                    s.getEarnPercent().stripTrailingZeros().toPlainString() + "% of bill");
            account.setTotalEarned(account.getTotalEarned() + earned);
            bill.setLoyaltyPointsEarned(earned);
        }
        accountRepository.save(account);
        bill.setLoyaltyBalanceAfter(account.getBalance());
    }

    /**
     * Undo a bill's points (void or edit): the points it used go back to the customer first, then the
     * points it earned are taken back. With {@code neverBelowZero} (void) only what is still in the
     * balance is taken back, so a customer who already spent those points never ends up negative.
     * Clears the bill's loyalty figures so it can be recorded again after an edit.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void reverseBill(OfflineBill bill, UUID adminId, String note, boolean neverBelowZero) {
        long earned = nz(bill.getLoyaltyPointsEarned());
        long redeemed = nz(bill.getLoyaltyPointsRedeemed());
        if (earned == 0 && redeemed == 0) return;
        LoyaltyAccount account = lockAccount(bill.getCustomerPhone(), null);
        if (redeemed > 0) {
            move(account, REDEEM_REFUNDED, redeemed, bill.getLoyaltyRedeemedValue(), bill, adminId, note);
            account.setTotalRedeemed(account.getTotalRedeemed() - redeemed);
        }
        long takeBack = neverBelowZero ? Math.min(earned, Math.max(account.getBalance(), 0)) : earned;
        if (takeBack > 0) {
            move(account, EARN_REVERSED, -takeBack, bill.getTotal(), bill, adminId,
                    takeBack < earned ? note + " (" + (earned - takeBack) + " already spent, not taken back)" : note);
            account.setTotalEarned(account.getTotalEarned() - takeBack);
        }
        accountRepository.save(account);
        bill.setLoyaltyPointsEarned(null);
        bill.setLoyaltyPointsRedeemed(null);
        bill.setLoyaltyRedeemedValue(null);
        bill.setLoyaltyBalanceAfter(neverBelowZero ? account.getBalance() : null);
    }

    /**
     * The bill total changed without touching the points it used (bargain given after billing):
     * bring the earned points in line with the new total. Never takes the balance below zero.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void reEarn(OfflineBill bill, UUID adminId, String note) {
        LoyaltySettings s = settings();
        String channel = MANUAL.equals(bill.getSource()) ? MANUAL : POS;
        long had = nz(bill.getLoyaltyPointsEarned());
        long should = earnsOn(s, channel) ? pointsFor(bill.getTotal(), s) : had;
        if (should == had) return;
        LoyaltyAccount account = lockAccount(bill.getCustomerPhone(), bill.getCustomerName());
        long delta = should - had;
        if (delta < 0) delta = -Math.min(-delta, Math.max(account.getBalance(), 0));
        if (delta == 0) return;
        move(account, delta > 0 ? EARN : EARN_REVERSED, delta, bill.getTotal(), bill, adminId, note);
        account.setTotalEarned(account.getTotalEarned() + delta);
        accountRepository.save(account);
        bill.setLoyaltyPointsEarned(had + delta);
        bill.setLoyaltyBalanceAfter(account.getBalance());
    }

    /**
     * After a bill edit the balance may have dipped below zero (earned points were already spent and the
     * edited bill earns less). Balances never stay negative: top it back up to 0 and say why.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void keepNonNegative(String phone, UUID adminId, OfflineBill bill) {
        LoyaltyAccount account = accountRepository.lockByShopIdAndCustomerPhone(TenantContext.currentShopId(), phone).orElse(null);
        if (account == null || account.getBalance() >= 0) return;
        long gap = -account.getBalance();
        move(account, ADJUST, gap, null, bill, adminId, "Already spent points not taken back after bill edit");
        account.setTotalEarned(account.getTotalEarned() + gap);
        accountRepository.save(account);
        if (phone.equals(bill.getCustomerPhone()) && bill.getLoyaltyBalanceAfter() != null) {
            bill.setLoyaltyBalanceAfter(account.getBalance());
        }
    }

    /** A website order was delivered: give points on the goods value (not shipping) to the customer's mobile. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordDeliveredOrder(Order order) {
        LoyaltySettings s = settings();
        if (!earnsOn(s, ONLINE) || order.getLoyaltyPointsEarned() != null) return;
        String phone = orderPhone(order);
        if (phone == null) {
            log.info("Order {} delivered but has no valid mobile number; no loyalty points", order.getOrderNumber());
            return;
        }
        BigDecimal goods = order.getTotalAmount().subtract(order.getShippingCharges() != null ? order.getShippingCharges() : BigDecimal.ZERO);
        long earned = pointsFor(goods, s);
        if (earned <= 0) return;
        String name = order.getUser() != null
                ? blankToNull((Objects.toString(order.getUser().getFirstName(), "") + " " + Objects.toString(order.getUser().getLastName(), "")).trim())
                : null;
        LoyaltyAccount account = lockAccount(phone, name);
        if (account.getCustomerName() == null && name != null) account.setCustomerName(name);
        account.setBalance(account.getBalance() + earned);
        account.setTotalEarned(account.getTotalEarned() + earned);
        transactionRepository.save(LoyaltyTransaction.builder()
                .shopId(account.getShopId())
                .customerPhone(phone)
                .type(EARN)
                .points(earned)
                .balanceAfter(account.getBalance())
                .amount(goods)
                .orderId(order.getId())
                .billNumber(order.getOrderNumber())
                .note("Website order delivered")
                .build());
        accountRepository.save(account);
        order.setLoyaltyPointsEarned(earned);
        log.info("Order {}: +{} loyalty points to {}", order.getOrderNumber(), earned, phone);
    }

    private static String orderPhone(Order order) {
        for (String raw : new String[]{order.getCustomerPhone(), order.getUser() != null ? order.getUser().getPhone() : null}) {
            if (raw == null || raw.isBlank()) continue;
            try {
                return BillingService.normalizePhone(raw);
            } catch (BadRequestException ignored) {
                // try the next number
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ admin screens

    @Transactional(readOnly = true)
    public LoyaltyAccountResponse account(String rawPhone) {
        String phone = BillingService.normalizePhone(rawPhone);
        String shop = TenantContext.currentShopId();
        LoyaltySettings s = settings();
        LoyaltyAccount a = accountRepository.findByShopIdAndCustomerPhone(shop, phone).orElse(null);
        if (a == null) {
            return new LoyaltyAccountResponse(phone, null, 0, BigDecimal.ZERO.setScale(2), 0, 0, null, List.of());
        }
        List<LoyaltyTransactionResponse> tx = transactionRepository
                .findByShopIdAndCustomerPhoneOrderByCreatedAtDesc(shop, phone, PageRequest.of(0, 100))
                .stream().map(LoyaltyService::toResponse).toList();
        return toResponse(a, s, tx);
    }

    @Transactional(readOnly = true)
    public PageResponse<LoyaltyAccountResponse> accounts(String q, int page, int size) {
        String term = q == null || q.isBlank() ? null : q.trim();
        LoyaltySettings s = settings();
        Page<LoyaltyAccount> result = accountRepository.search(TenantContext.currentShopId(), term,
                PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100), Sort.by(Sort.Direction.DESC, "balance", "updatedAt")));
        return PageResponse.<LoyaltyAccountResponse>builder()
                .content(result.getContent().stream().map(a -> toResponse(a, s, null)).toList())
                .page(result.getNumber())
                .size(result.getSize())
                .totalElements(result.getTotalElements())
                .totalPages(result.getTotalPages())
                .last(result.isLast())
                .build();
    }

    @Transactional
    public LoyaltyAccountResponse adjust(UUID adminId, String rawPhone, LoyaltyAdjustRequest req) {
        String phone = BillingService.normalizePhone(rawPhone);
        if (req.points() == 0) throw new BadRequestException("Points cannot be 0");
        LoyaltyAccount account = lockAccount(phone, blankToNull(req.customerName()));
        if (req.points() < 0 && account.getBalance() + req.points() < 0) {
            throw new BadRequestException("Customer has only " + Math.max(account.getBalance(), 0) + " points");
        }
        move(account, ADJUST, req.points(), null, null, adminId, req.note().trim());
        accountRepository.save(account);
        log.info("Loyalty adjust {} for {}: {} -> balance {}", req.points(), phone, req.note(), account.getBalance());
        return account(phone);
    }

    // ------------------------------------------------------------------ helpers

    private LoyaltyAccount lockAccount(String phone, String name) {
        String shop = TenantContext.currentShopId();
        return accountRepository.lockByShopIdAndCustomerPhone(shop, phone).orElseGet(() ->
                accountRepository.saveAndFlush(LoyaltyAccount.builder()
                        .shopId(shop).customerPhone(phone).customerName(name)
                        .balance(0L).totalEarned(0L).totalRedeemed(0L).build()));
    }

    private void move(LoyaltyAccount account, String type, long points, BigDecimal amount, OfflineBill bill, UUID adminId, String note) {
        account.setBalance(account.getBalance() + points);
        transactionRepository.save(LoyaltyTransaction.builder()
                .shopId(account.getShopId())
                .customerPhone(account.getCustomerPhone())
                .type(type)
                .points(points)
                .balanceAfter(account.getBalance())
                .amount(amount)
                .billId(bill != null ? bill.getId() : null)
                .billNumber(bill != null ? bill.getBillNumber() : null)
                .note(note)
                .createdBy(adminId)
                .build());
    }

    private LoyaltySettingsResponse toResponse(LoyaltySettings s) {
        String shop = s.getShopId();
        long customers = accountRepository.countByShopId(shop);
        Long outstanding = accountRepository.outstandingPoints(shop);
        long pts = outstanding == null ? 0 : outstanding;
        return new LoyaltySettingsResponse(Boolean.TRUE.equals(s.getEnabled()), s.getProgramName(), s.getEarnPercent(),
                s.getPointsPerRupee(), nz(s.getMinRedeemPoints()),
                !Boolean.FALSE.equals(s.getEarnOnPos()), Boolean.TRUE.equals(s.getEarnOnOnline()), Boolean.TRUE.equals(s.getEarnOnManual()),
                BigDecimal.ONE.divide(s.getPointsPerRupee(), 4, RoundingMode.HALF_UP).stripTrailingZeros(),
                customers, pts, valueOf(pts, s), TimeUtil.format(s.getUpdatedAt()));
    }

    private static LoyaltyAccountResponse toResponse(LoyaltyAccount a, LoyaltySettings s, List<LoyaltyTransactionResponse> tx) {
        return new LoyaltyAccountResponse(a.getCustomerPhone(), a.getCustomerName(), a.getBalance(), valueOf(a.getBalance(), s),
                nz(a.getTotalEarned()), nz(a.getTotalRedeemed()), TimeUtil.format(a.getUpdatedAt()), tx);
    }

    private static LoyaltyTransactionResponse toResponse(LoyaltyTransaction t) {
        return new LoyaltyTransactionResponse(t.getId(), t.getType(), t.getPoints(), t.getBalanceAfter(), t.getAmount(),
                t.getBillId(), t.getOrderId(), t.getBillNumber(), t.getNote(), TimeUtil.format(t.getCreatedAt()));
    }

    private static long nz(Long v) {
        return v == null ? 0 : v;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
