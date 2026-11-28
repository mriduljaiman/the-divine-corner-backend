package com.divinecorner.service;

import com.divinecorner.dto.loyalty.LoyaltyDtos.*;
import com.divinecorner.dto.response.PageResponse;
import com.divinecorner.entity.LoyaltyAccount;
import com.divinecorner.entity.LoyaltyGift;
import com.divinecorner.entity.User;
import com.divinecorner.entity.LoyaltySettings;
import com.divinecorner.entity.LoyaltyTransaction;
import com.divinecorner.entity.OfflineBill;
import com.divinecorner.entity.Order;
import com.divinecorner.exception.BadRequestException;
import com.divinecorner.repository.LoyaltyAccountRepository;
import com.divinecorner.repository.LoyaltyGiftRepository;
import com.divinecorner.repository.UserRepository;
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
    public static final String GIFT = "GIFT";

    /** Sales channels that can each be switched on for earning. */
    public static final String POS = "POS";
    public static final String ONLINE = "ONLINE";
    public static final String MANUAL = "MANUAL";

    private final LoyaltySettingsRepository settingsRepository;
    private final LoyaltyAccountRepository accountRepository;
    private final LoyaltyTransactionRepository transactionRepository;
    private final LoyaltyGiftRepository giftRepository;
    private final UserRepository userRepository;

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
        if (req.programName() != null && !req.programName().isBlank()) s.setProgramName(req.programName().trim());
        s.setEarnPercent(req.earnPercent().setScale(2, RoundingMode.HALF_UP));
        s.setPointsPerRupee(req.pointsPerRupee().setScale(2, RoundingMode.HALF_UP));
        s.setMinRedeemPoints(req.minRedeemPoints() == null ? 0L : req.minRedeemPoints());
        if (req.earnOnPos() != null) s.setEarnOnPos(req.earnOnPos());
        if (req.earnOnOnline() != null) s.setEarnOnOnline(req.earnOnOnline());
        if (req.earnOnManual() != null) s.setEarnOnManual(req.earnOnManual());
        if (req.redeemMinBill() != null) s.setRedeemMinBill(req.redeemMinBill().setScale(2, RoundingMode.HALF_UP));
        // the program runs whenever at least one place is ticked; all unticked = switched off
        s.setEnabled(!Boolean.FALSE.equals(s.getEarnOnPos()) || Boolean.TRUE.equals(s.getEarnOnOnline())
                || Boolean.TRUE.equals(s.getEarnOnManual()));
        s = settingsRepository.saveAndFlush(s);
        log.info("Loyalty settings updated: on={}, earn={}%, Rs1={} points, min={}, pos/online/manual={}/{}/{}",
                isOn(s), s.getEarnPercent(), s.getPointsPerRupee(), s.getMinRedeemPoints(),
                earnsOn(s, POS), earnsOn(s, ONLINE), earnsOn(s, MANUAL));
        return toResponse(s);
    }

    // ------------------------------------------------------------------ maths (shared with the POS screen)

    /** Points a purchase of {@code amount} earns. */
    public static long pointsFor(BigDecimal amount, LoyaltySettings s) {
        if (amount == null || amount.signum() <= 0 || !isOn(s)) return 0;
        return amount.multiply(s.getEarnPercent()).multiply(s.getPointsPerRupee())
                .divide(BigDecimal.valueOf(100), 0, RoundingMode.FLOOR).longValue();
    }

    /**
     * Is the program running? Yes when any earning place is ticked. (Rows saved before the
     * checkboxes existed fall back to the old ON/OFF switch.)
     */
    public static boolean isOn(LoyaltySettings s) {
        boolean anyTicked = Boolean.TRUE.equals(s.getEarnOnPos()) || Boolean.TRUE.equals(s.getEarnOnOnline())
                || Boolean.TRUE.equals(s.getEarnOnManual());
        boolean anySet = s.getEarnOnPos() != null || s.getEarnOnOnline() != null || s.getEarnOnManual() != null;
        return anySet ? anyTicked : Boolean.TRUE.equals(s.getEnabled());
    }

    /** Is earning switched on for this channel (POS / ONLINE / MANUAL)? Older rows without the flag: POS only. */
    public static boolean earnsOn(LoyaltySettings s, String channel) {
        if (!isOn(s)) return false;
        return switch (channel) {
            case ONLINE -> Boolean.TRUE.equals(s.getEarnOnOnline());
            case MANUAL -> Boolean.TRUE.equals(s.getEarnOnManual());
            default -> !Boolean.FALSE.equals(s.getEarnOnPos());
        };
    }

    /** Smallest bill (Rs) on which points can be taken off; 0 = any bill. */
    public static BigDecimal redeemMinBill(LoyaltySettings s) {
        return s.getRedeemMinBill() == null ? BigDecimal.ZERO.setScale(2) : s.getRedeemMinBill();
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

    /** Points a bill will use: money off ({@code points} worth {@code value}) and/or free gifts. */
    public record Redemption(LoyaltyAccount account, long points, BigDecimal value, List<LoyaltyGift> gifts) {
        long giftPoints() {
            return gifts.stream().mapToLong(LoyaltyGift::getPointsCost).sum();
        }
    }

    /**
     * Check and reserve a redemption for a bill that is about to be created. The account stays locked until
     * the billing transaction commits; {@link #recordBill} writes the ledger rows once the bill has an id.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Redemption prepareRedemption(String phone, Long requestedPoints, BigDecimal billAmount, List<UUID> giftIds) {
        long pts = requestedPoints == null ? 0 : requestedPoints;
        List<LoyaltyGift> gifts = resolveGifts(giftIds);
        if (pts <= 0 && gifts.isEmpty()) return null;
        LoyaltySettings s = settings();
        if (!isOn(s)) {
            throw new BadRequestException("Loyalty points are switched off");
        }
        LoyaltyAccount account = lockAccount(phone, null);
        long balance = account.getBalance();
        long giftPoints = gifts.stream().mapToLong(LoyaltyGift::getPointsCost).sum();
        if (pts + giftPoints > balance) {
            throw new BadRequestException("Customer has only " + Math.max(balance, 0) + " points"
                    + (giftPoints > 0 ? " (gifts need " + giftPoints + ")" : ""));
        }
        if (balance < s.getMinRedeemPoints()) {
            throw new BadRequestException("At least " + s.getMinRedeemPoints() + " points are needed to redeem");
        }
        BigDecimal minBill = redeemMinBill(s);
        if (pts > 0 && billAmount.compareTo(minBill) < 0) {
            throw new BadRequestException("Points can be taken off only on bills of Rs " + minBill.stripTrailingZeros().toPlainString() + " or more");
        }
        long max = pointsCovering(billAmount, s);
        if (pts > max) {
            throw new BadRequestException("Only " + max + " points can be used on a bill of Rs " + billAmount);
        }
        return new Redemption(account, Math.max(pts, 0), valueOf(pts, s), gifts);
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
        if (redemption != null && redemption.points() > 0) {
            move(account, REDEEM, -redemption.points(), redemption.value(), bill, adminId, null);
            account.setTotalRedeemed(account.getTotalRedeemed() + redemption.points());
            bill.setLoyaltyPointsRedeemed(redemption.points());
            bill.setLoyaltyRedeemedValue(redemption.value());
        }
        if (redemption != null && !redemption.gifts().isEmpty()) {
            for (LoyaltyGift g : redemption.gifts()) {
                move(account, GIFT, -g.getPointsCost(), null, bill, adminId, g.getName());
            }
            account.setTotalRedeemed(account.getTotalRedeemed() + redemption.giftPoints());
            bill.setLoyaltyGiftPoints(redemption.giftPoints());
            bill.setLoyaltyGifts(String.join(", ", redemption.gifts().stream().map(LoyaltyGift::getName).toList()));
            bill.setLoyaltyGiftIds(String.join(",", redemption.gifts().stream().map(g -> g.getId().toString()).toList()));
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
        long giftPoints = nz(bill.getLoyaltyGiftPoints());
        if (earned == 0 && redeemed == 0 && giftPoints == 0) return;
        LoyaltyAccount account = lockAccount(bill.getCustomerPhone(), null);
        if (redeemed > 0) {
            move(account, REDEEM_REFUNDED, redeemed, bill.getLoyaltyRedeemedValue(), bill, adminId, note);
            account.setTotalRedeemed(account.getTotalRedeemed() - redeemed);
        }
        if (giftPoints > 0) {
            move(account, REDEEM_REFUNDED, giftPoints, null, bill, adminId, note + " - gift returned: " + bill.getLoyaltyGifts());
            account.setTotalRedeemed(account.getTotalRedeemed() - giftPoints);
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
        bill.setLoyaltyGiftPoints(null);
        bill.setLoyaltyGifts(null);
        bill.setLoyaltyGiftIds(null);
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
            String phone = BillingService.readStoredPhone(raw);
            if (phone != null) return phone;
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

    // ------------------------------------------------------------------ free gifts

    @Transactional(readOnly = true)
    public List<LoyaltyGiftResponse> gifts(boolean activeOnly) {
        return giftRepository.findByShopIdOrderByPointsCostAscNameAsc(TenantContext.currentShopId()).stream()
                .filter(g -> !activeOnly || Boolean.TRUE.equals(g.getActive()))
                .map(LoyaltyService::toResponse).toList();
    }

    @Transactional
    public LoyaltyGiftResponse saveGift(UUID id, LoyaltyGiftRequest req) {
        LoyaltyGift g = id == null
                ? LoyaltyGift.builder().shopId(TenantContext.currentShopId()).active(true).build()
                : findGift(id);
        g.setName(req.name().trim());
        g.setPointsCost(req.pointsCost());
        if (req.active() != null) g.setActive(req.active());
        return toResponse(giftRepository.save(g));
    }

    @Transactional
    public void deleteGift(UUID id) {
        giftRepository.delete(findGift(id));   // history keeps the gift's name in the note
    }

    /** Hand over a gift at the counter without a bill. */
    @Transactional
    public LoyaltyAccountResponse redeemGift(UUID adminId, String rawPhone, LoyaltyGiftRedeemRequest req) {
        String phone = BillingService.normalizePhone(rawPhone);
        LoyaltySettings s = settings();
        if (!isOn(s)) throw new BadRequestException("Loyalty points are switched off");
        LoyaltyGift g = findGift(req.giftId());
        if (!Boolean.TRUE.equals(g.getActive())) throw new BadRequestException(g.getName() + " is not available now");
        LoyaltyAccount account = lockAccount(phone, blankToNull(req.customerName()));
        if (account.getBalance() < Math.max(g.getPointsCost(), nz(s.getMinRedeemPoints()))) {
            throw new BadRequestException("Customer has only " + Math.max(account.getBalance(), 0) + " points; "
                    + g.getName() + " needs " + g.getPointsCost());
        }
        String note = g.getName() + (req.note() != null && !req.note().isBlank() ? " - " + req.note().trim() : "");
        move(account, GIFT, -g.getPointsCost(), null, null, adminId, note);
        account.setTotalRedeemed(account.getTotalRedeemed() + g.getPointsCost());
        accountRepository.save(account);
        log.info("Gift {} ({} points) given to {}", g.getName(), g.getPointsCost(), phone);
        return account(phone);
    }

    private List<LoyaltyGift> resolveGifts(List<UUID> ids) {
        if (ids == null || ids.isEmpty()) return List.of();
        List<LoyaltyGift> out = new java.util.ArrayList<>();
        for (UUID id : ids) {
            LoyaltyGift g = findGift(id);
            if (!Boolean.TRUE.equals(g.getActive())) throw new BadRequestException(g.getName() + " is not available now");
            out.add(g);
        }
        return out;
    }

    private LoyaltyGift findGift(UUID id) {
        return giftRepository.findById(id)
                .filter(g -> TenantContext.currentShopId().equals(g.getShopId()))
                .orElseThrow(() -> new BadRequestException("Gift not found"));
    }

    // ------------------------------------------------------------------ customer's own view (website profile)

    @Transactional(readOnly = true)
    public MyLoyaltyResponse myLoyalty(UUID userId) {
        LoyaltySettings s = settings();
        User user = userRepository.findById(userId).orElseThrow(() -> new BadRequestException("User not found"));
        String phone = BillingService.readStoredPhone(user.getPhone());
        List<LoyaltyGiftResponse> gifts = isOn(s) ? gifts(true) : List.of();
        if (phone == null) {
            return new MyLoyaltyResponse(isOn(s), s.getProgramName(), null, 0, BigDecimal.ZERO.setScale(2), s.getEarnPercent(), redeemMinBill(s), gifts, List.of());
        }
        String shop = TenantContext.currentShopId();
        LoyaltyAccount a = accountRepository.findByShopIdAndCustomerPhone(shop, phone).orElse(null);
        List<MyLoyaltyEntry> history = a == null ? List.of() : transactionRepository
                .findByShopIdAndCustomerPhoneOrderByCreatedAtDesc(shop, phone, PageRequest.of(0, 20)).stream()
                .map(t -> new MyLoyaltyEntry(TimeUtil.format(t.getCreatedAt()), t.getType(), t.getPoints(),
                        GIFT.equals(t.getType()) ? t.getNote()
                                : t.getAmount() != null && EARN.equals(t.getType()) ? "Purchase of Rs " + t.getAmount().stripTrailingZeros().toPlainString()
                                : t.getAmount() != null && REDEEM.equals(t.getType()) ? "Rs " + t.getAmount().stripTrailingZeros().toPlainString() + " off a bill"
                                : null))
                .toList();
        long balance = a == null ? 0 : Math.max(a.getBalance(), 0);
        return new MyLoyaltyResponse(isOn(s), s.getProgramName(), phone, balance, valueOf(balance, s), s.getEarnPercent(), redeemMinBill(s), gifts, history);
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
        return new LoyaltySettingsResponse(isOn(s), s.getProgramName(), s.getEarnPercent(),
                s.getPointsPerRupee(), nz(s.getMinRedeemPoints()),
                !Boolean.FALSE.equals(s.getEarnOnPos()), Boolean.TRUE.equals(s.getEarnOnOnline()), Boolean.TRUE.equals(s.getEarnOnManual()),
                redeemMinBill(s),
                BigDecimal.ONE.divide(s.getPointsPerRupee(), 4, RoundingMode.HALF_UP).stripTrailingZeros(),
                customers, pts, valueOf(pts, s), TimeUtil.format(s.getUpdatedAt()));
    }

    private static LoyaltyAccountResponse toResponse(LoyaltyAccount a, LoyaltySettings s, List<LoyaltyTransactionResponse> tx) {
        return new LoyaltyAccountResponse(a.getCustomerPhone(), a.getCustomerName(), a.getBalance(), valueOf(a.getBalance(), s),
                nz(a.getTotalEarned()), nz(a.getTotalRedeemed()), TimeUtil.format(a.getUpdatedAt()), tx);
    }

    private static LoyaltyGiftResponse toResponse(LoyaltyGift g) {
        return new LoyaltyGiftResponse(g.getId(), g.getName(), g.getPointsCost(), Boolean.TRUE.equals(g.getActive()));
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
