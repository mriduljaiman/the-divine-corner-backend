package com.divinecorner.service;

import com.divinecorner.dto.pos.PosDtos.*;
import com.divinecorner.dto.response.PageResponse;
import com.divinecorner.entity.*;
import com.divinecorner.enums.MovementType;
import com.divinecorner.exception.BadRequestException;
import com.divinecorner.exception.NotFoundException;
import com.divinecorner.repository.*;
import com.divinecorner.utils.TimeUtil;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Counter billing (POS): scanned items, bargained prices, partial payments and dues.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BillingService {

    private static final Pattern INDIAN_MOBILE = Pattern.compile("^[6-9]\\d{9}$");
    private static final Set<String> PAYMENT_METHODS = Set.of("CASH", "UPI", "CARD", "MIXED", "DUE");
    /** Payment method of the part of a bill settled from the customer's advance (no new cash). */
    private static final String ADVANCE = "ADVANCE";
    private static final DateTimeFormatter BILL_NO_DATE = DateTimeFormatter.ofPattern("yyMMdd");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final OfflineBillRepository billRepository;
    private final DuePaymentRepository duePaymentRepository;
    private final ProductRepository productRepository;
    private final StockMovementRepository stockMovementRepository;
    private final UserRepository userRepository;
    private final DueReminderRepository dueReminderRepository;
    private final EntityManager entityManager;
    private final LoyaltyService loyaltyService;
    private final OrderRepository orderRepository;
    private final DisplayService displayService;
    private final AdvanceService advanceService;

    /**
     * Mobile numbers typed anywhere (billing, orders, sign-up, profile, admin) must be exactly 10 digits:
     * no +91, no leading 0, no spaces. Shop rule.
     */
    public static String normalizePhone(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BadRequestException("Mobile number is required");
        }
        String phone = raw.trim();
        if (!INDIAN_MOBILE.matcher(phone).matches()) {
            throw new BadRequestException("Mobile number must be exactly 10 digits");
        }
        return phone;
    }

    /**
     * For numbers already stored in older formats ("+91 98765 43210", "09876543210"): returns the
     * 10 digits, or null when it can't be read. Never used for new input.
     */
    public static String readStoredPhone(String raw) {
        if (raw == null) return null;
        String digits = raw.replaceAll("\\D", "");
        if (digits.length() == 12 && digits.startsWith("91")) digits = digits.substring(2);
        if (digits.length() == 11 && digits.startsWith("0")) digits = digits.substring(1);
        return INDIAN_MOBILE.matcher(digits).matches() ? digits : null;
    }

    @Transactional
    @CacheEvict(value = {"products", "featuredProducts"}, allEntries = true)
    public BillResponse createBill(UUID adminId, CreateBillRequest request) {
        String phone = normalizePhone(request.customerPhone());
        User admin = userRepository.findById(adminId)
                .orElseThrow(() -> new NotFoundException("User not found"));

        // Lock each product once, in a stable order, then validate stock for the whole bill.
        // Items without a productId were typed by hand: no stock check, no stock movement.
        Map<UUID, Integer> wanted = qtyByProduct(request.items());
        Map<UUID, Product> products = lockProducts(wanted.keySet());
        wanted.forEach((id, qty) -> checkCanSell(products.get(id), qty));

        Priced p = price(request.items(), products, request.billDiscount(), phone, request.redeemPoints(), request.giftIds());
        BigDecimal total = p.total();

        // money handed over now (cash) + the customer's advance = paid on this bill
        BigDecimal fromAdvance = money(request.useAdvance());
        if (fromAdvance.compareTo(total) > 0) {
            throw new BadRequestException("Advance used cannot be more than the bill total (₹" + total + ")");
        }
        BigDecimal cash = request.amountPaid() == null ? total.subtract(fromAdvance) : money(request.amountPaid());
        BigDecimal paid = cash.add(fromAdvance);
        if (paid.compareTo(total) > 0) {
            throw new BadRequestException("Paid amount cannot be more than the bill total (₹" + total + ")");
        }
        BigDecimal due = total.subtract(paid);

        // anything on top of a fully paid bill goes to older dues or is kept as advance
        BigDecimal extra = money(request.extraAmount());
        boolean extraToOldDue = "OLD_DUE".equals(request.extraTo());
        if (extra.signum() > 0) {
            if (due.signum() > 0) {
                throw new BadRequestException("Extra amount is only possible when this bill is fully paid");
            }
            if (!extraToOldDue && !"ADVANCE".equals(request.extraTo())) {
                throw new BadRequestException("Choose where the extra ₹" + extra + " goes: advance or old due");
            }
        }

        OfflineBill bill = OfflineBill.builder()
                .billNumber(generateBillNumber())
                .billDate(saleTime(request.billDate()))
                .createdBy(admin)
                .customerName(blankToNull(request.customerName()))
                .customerPhone(phone)
                .subtotal(money(total.add(p.discount())))
                .discount(p.discount())
                .tax(BigDecimal.ZERO)
                .total(total)
                .amountPaid(paid)
                .paidAtBilling(cash)
                .advanceUsed(fromAdvance.signum() > 0 ? fromAdvance : null)
                .amountDue(due)
                .paymentMethod(billMethod(request.paymentMethod(), total, cash, fromAdvance))
                .notes(blankToNull(request.notes()))
                .voided(false)
                .source("POS")
                .dueDate(due.signum() > 0 ? validDueDate(request.dueDate()) : null)
                .build();
        bill = billRepository.save(bill);

        for (OfflineBillItem item : p.items()) {
            item.setBill(bill);
            bill.getItems().add(item);
            if (item.getProduct() != null) {
                moveStock(item.getProduct(), item.getQuantity(), item, bill, admin, "Counter bill ");
            }
        }
        if (fromAdvance.signum() > 0) {
            advanceService.use(bill, fromAdvance, bill.getBillDate(), adminId);
            duePaymentRepository.save(DuePayment.builder()
                    .bill(bill).amount(fromAdvance).paymentMethod(ADVANCE).paidAt(bill.getBillDate()).receivedBy(admin).build());
        }
        if (extra.signum() > 0) {
            String method = normalizeMethod(request.paymentMethod());
            BigDecimal left = extraToOldDue ? payOldDues(bill, extra, method, adminId) : extra;
            if (left.compareTo(extra) < 0) bill.setOldDuePaid(extra.subtract(left));
            if (left.signum() > 0) {
                advanceService.receive(phone, bill.getCustomerName(), left, method, bill, null, bill.getBillDate(), adminId);
                bill.setAdvanceAdded(left);
            }
        }
        loyaltyService.recordBill(bill, p.redemption(), adminId);
        bill = billRepository.save(bill);
        log.info("Bill {} created: total={}, paid={}, due={}, points -{} +{}, advance -{} +{}, old due paid={}", bill.getBillNumber(), total, paid, due,
                bill.getLoyaltyPointsRedeemed(), bill.getLoyaltyPointsEarned(), fromAdvance, bill.getAdvanceAdded(), bill.getOldDuePaid());
        return toResponse(bill, duePaymentRepository.findByBillIdOrderByPaidAtAsc(bill.getId()));
    }

    /** Extra money given with {@code source} settles the customer's older dues, oldest first. Returns what is left over. */
    private BigDecimal payOldDues(OfflineBill source, BigDecimal amount, String method, UUID adminId) {
        LocalDate day = TimeUtil.toShopDate(source.getBillDate());
        BigDecimal remaining = amount;
        for (OfflineBill old : billRepository.findByCustomerPhoneAndVoidedFalseAndAmountDueGreaterThanOrderByBillDateAsc(
                source.getCustomerPhone(), BigDecimal.ZERO)) {
            if (remaining.signum() <= 0) break;
            entityManager.refresh(old, LockModeType.PESSIMISTIC_WRITE);
            BigDecimal part = remaining.min(old.getAmountDue());
            if (part.signum() <= 0 || Boolean.TRUE.equals(old.getVoided())) continue;
            LocalDate oldDay = TimeUtil.toShopDate(old.getBillDate());
            applyPayment(old, part, new RecordPaymentRequest(part, method, "Extra given with bill " + source.getBillNumber(),
                    oldDay.isAfter(day) ? oldDay : day, false), adminId, true);
            remaining = remaining.subtract(part);
        }
        return remaining;
    }

    /**
     * Change anything on a saved bill: items (add / remove / qty / price, typed or scanned), bargain,
     * loyalty points used, amount received at billing, payment method, notes, customer name and mobile.
     *
     * Stock moves only by the difference against the old items. Loyalty is redone from scratch: what the
     * old bill earned/used is undone on the old number, then the new bill earns/uses on the new number.
     * Payments received later (dues) stay attached to the bill, so the new total can't drop below them.
     */
    @Transactional
    @CacheEvict(value = {"products", "featuredProducts"}, allEntries = true)
    public BillResponse updateBill(UUID adminId, UUID billId, CreateBillRequest request) {
        OfflineBill bill = findBill(billId);
        entityManager.refresh(bill, LockModeType.PESSIMISTIC_WRITE);
        if (Boolean.TRUE.equals(bill.getVoided())) {
            throw new BadRequestException("A void bill cannot be edited");
        }
        if (money(request.useAdvance()).signum() > 0 || money(request.extraAmount()).signum() > 0) {
            throw new BadRequestException("Advance can't be changed while editing a bill — use the customer's khata");
        }
        String phone = normalizePhone(request.customerPhone());
        String oldPhone = bill.getCustomerPhone();
        User admin = adminId != null ? userRepository.findById(adminId).orElse(null) : null;
        boolean movesStock = !"MANUAL".equals(bill.getSource());

        Map<UUID, Integer> oldQty = new HashMap<>();
        for (OfflineBillItem it : bill.getItems()) {
            if (it.getProduct() != null) oldQty.merge(it.getProduct().getId(), it.getQuantity(), Integer::sum);
        }
        Map<UUID, Integer> newQty = qtyByProduct(request.items());
        Set<UUID> touched = new HashSet<>(oldQty.keySet());
        touched.addAll(newQty.keySet());
        Map<UUID, Product> products = lockProducts(touched);
        if (movesStock) {
            newQty.forEach((id, qty) -> {
                int extra = qty - oldQty.getOrDefault(id, 0);
                if (extra > 0) checkCanSell(products.get(id), extra);
            });
        }

        // undo the old bill's points before the new bill is priced (frees the points it used)
        loyaltyService.reverseBill(bill, adminId, "Bill edited", false);
        Priced p = price(request.items(), products, request.billDiscount(), phone, request.redeemPoints(), request.giftIds());
        BigDecimal total = p.total();

        List<DuePayment> payments = duePaymentRepository.findByBillIdOrderByPaidAtAsc(billId);
        BigDecimal later = BigDecimal.ZERO;
        BigDecimal writtenOff = BigDecimal.ZERO;
        BigDecimal fromAdvance = advancePaid(payments);
        for (DuePayment dp : payments) {
            if ("WRITE_OFF".equals(dp.getPaymentMethod())) writtenOff = writtenOff.add(dp.getAmount());
            else later = later.add(dp.getAmount());
        }
        BigDecimal settledLater = later.add(writtenOff);
        if (total.compareTo(settledLater) < 0) {
            throw new BadRequestException("₹" + settledLater + " was already settled on this bill later — the new total can't be less");
        }
        BigDecimal atBilling = request.amountPaid() == null ? total.subtract(settledLater) : money(request.amountPaid());
        if (atBilling.signum() < 0 || atBilling.add(settledLater).compareTo(total) > 0) {
            throw new BadRequestException("Amount paid at billing must be between ₹0 and ₹" + total.subtract(settledLater));
        }
        BigDecimal due = total.subtract(atBilling).subtract(settledLater);

        // stock: only the difference against the old bill
        if (movesStock) {
            OfflineBillItem ref = null;
            for (UUID id : new TreeSet<>(touched)) {
                int delta = newQty.getOrDefault(id, 0) - oldQty.getOrDefault(id, 0);
                if (delta == 0) continue;
                final UUID pid = id;
                ref = p.items().stream().filter(i -> i.getProduct() != null && i.getProduct().getId().equals(pid)).findFirst().orElse(null);
                moveStock(products.get(id), delta, ref, bill, admin, "Bill edited ");
            }
        }

        bill.getItems().clear();
        for (OfflineBillItem item : p.items()) {
            item.setBill(bill);
            bill.getItems().add(item);
        }
        bill.setCustomerPhone(phone);
        bill.setCustomerName(blankToNull(request.customerName()));
        bill.setSubtotal(money(total.add(p.discount())));
        bill.setDiscount(p.discount());
        bill.setTotal(total);
        bill.setPaidAtBilling(atBilling);
        bill.setAmountPaid(atBilling.add(later));
        bill.setAmountDue(due);
        bill.setPaymentMethod(billMethod(request.paymentMethod(), total, atBilling.add(later).subtract(fromAdvance), fromAdvance));
        bill.setNotes(blankToNull(request.notes()));
        if (due.signum() <= 0) {
            bill.setDueDate(null);
        } else if (!Objects.equals(request.dueDate(), bill.getDueDate())) {
            bill.setDueDate(validDueDate(request.dueDate()));
        }
        if (request.billDate() != null && !request.billDate().equals(TimeUtil.toShopDate(bill.getBillDate()))) {
            bill.setBillDate(saleTime(request.billDate()));
        }
        bill.setEditedAt(LocalDateTime.now());
        bill.setEditCount((bill.getEditCount() == null ? 0 : bill.getEditCount()) + 1);
        bill = billRepository.save(bill);

        if (!oldPhone.equals(phone)) advanceService.moveBill(bill, oldPhone, phone);
        loyaltyService.recordBill(bill, p.redemption(), adminId);
        loyaltyService.keepNonNegative(oldPhone, adminId, bill);
        if (!oldPhone.equals(phone)) loyaltyService.keepNonNegative(phone, adminId, bill);
        bill = billRepository.save(bill);
        log.info("Bill {} edited: total={}, paid={}, due={}, phone {} -> {}", bill.getBillNumber(), total, bill.getAmountPaid(), due, oldPhone, phone);
        return toResponse(bill, payments);
    }

    // ------------------------------------------------------------------ bill building blocks

    /** Line items priced with the bill bargain and loyalty points spread over them (not yet attached to a bill). */
    private record Priced(BigDecimal total, BigDecimal discount, List<OfflineBillItem> items, LoyaltyService.Redemption redemption) {
    }

    private Priced price(List<BillItemRequest> req, Map<UUID, Product> products, BigDecimal rawDiscount, String phone, Long redeemPoints,
                         List<UUID> giftIds) {
        BigDecimal total = BigDecimal.ZERO;
        BigDecimal mrpTotal = BigDecimal.ZERO;
        List<BigDecimal> lineTotals = new ArrayList<>();
        for (BillItemRequest item : req) {
            Product product = item.productId() != null ? products.get(item.productId()) : null;
            BigDecimal qty = BigDecimal.valueOf(item.quantity());
            BigDecimal line = money(money(item.unitPrice()).multiply(qty));
            lineTotals.add(line);
            total = total.add(line);
            mrpTotal = mrpTotal.add((product != null ? listedPrice(product) : money(item.unitPrice())).multiply(qty));
        }
        total = money(total);

        BigDecimal billDiscount = money(rawDiscount);
        if (billDiscount.compareTo(total) >= 0) {
            throw new BadRequestException("Bargain discount must be less than the bill total (₹" + total + ")");
        }
        total = total.subtract(billDiscount);

        // loyalty points are spent on what is left after the bargain
        LoyaltyService.Redemption redemption = loyaltyService.prepareRedemption(phone, redeemPoints, total, giftIds);
        BigDecimal pointsValue = redemption != null ? redemption.value() : BigDecimal.ZERO.setScale(2);
        total = total.subtract(pointsValue);

        List<BigDecimal> bargainShares = spread(lineTotals, billDiscount);
        List<BigDecimal> afterBargain = new ArrayList<>();
        for (int i = 0; i < lineTotals.size(); i++) afterBargain.add(lineTotals.get(i).subtract(bargainShares.get(i)));
        List<BigDecimal> pointShares = spread(afterBargain, pointsValue);

        List<OfflineBillItem> items = new ArrayList<>();
        for (int i = 0; i < req.size(); i++) {
            BillItemRequest item = req.get(i);
            Product product = item.productId() != null ? products.get(item.productId()) : null;
            BigDecimal lineTotal = afterBargain.get(i).subtract(pointShares.get(i));
            BigDecimal mrp = product != null ? listedPrice(product) : money(item.unitPrice());
            items.add(OfflineBillItem.builder()
                    .product(product)
                    .productName(product != null ? product.getName() : item.name().trim())
                    .productSku(product != null ? product.getSku() : null)
                    .quantity(item.quantity())
                    .unitPrice(lineTotal.divide(BigDecimal.valueOf(item.quantity()), 2, RoundingMode.HALF_UP))
                    .mrp(mrp)
                    .costPrice(product != null ? product.getPurchasingPrice() : null)
                    .discount(money(mrp.multiply(BigDecimal.valueOf(item.quantity())).subtract(lineTotal).max(BigDecimal.ZERO)))
                    .pointsDiscount(pointShares.get(i).signum() > 0 ? pointShares.get(i) : null)
                    .subtotal(lineTotal)
                    .build());
        }
        return new Priced(total, money(mrpTotal.subtract(total).max(BigDecimal.ZERO)), items, redemption);
    }

    private static Map<UUID, Integer> qtyByProduct(List<BillItemRequest> items) {
        Map<UUID, Integer> qty = new HashMap<>();
        for (BillItemRequest item : items) {
            if (item.productId() != null) {
                qty.merge(item.productId(), item.quantity(), Integer::sum);
            } else if (blankToNull(item.name()) == null) {
                throw new BadRequestException("Every hand-typed item needs a name");
            }
        }
        return qty;
    }

    /** Lock products in a stable order (avoids deadlocks between two counters). */
    private Map<UUID, Product> lockProducts(Set<UUID> ids) {
        Map<UUID, Product> products = new HashMap<>();
        for (UUID id : new TreeSet<>(ids)) {
            Product product = entityManager.find(Product.class, id, LockModeType.PESSIMISTIC_WRITE);
            if (product == null) {
                throw new NotFoundException("Product not found");
            }
            entityManager.refresh(product, LockModeType.PESSIMISTIC_WRITE);
            products.put(id, product);
        }
        return products;
    }

    private void checkCanSell(Product product, int qty) {
        if (!Boolean.TRUE.equals(product.getActive())) {
            throw new BadRequestException(product.getName() + " is no longer active");
        }
        if (!displayService.tracksStock(product)) return;   // printed on demand
        if (product.getStockQuantity() < qty) {
            throw new BadRequestException("Only " + product.getStockQuantity() + " in stock for " + product.getName());
        }
    }

    /** Take {@code qty} out of stock (negative = put back) and write the stock ledger row. */
    private void moveStock(Product product, int qty, OfflineBillItem line, OfflineBill bill, User admin, String remark) {
        if (!displayService.tracksStock(product)) return;   // made to order: no stock to move
        int newBalance = product.getStockQuantity() - qty;
        product.setStockQuantity(newBalance);
        BigDecimal unit = line != null ? line.getUnitPrice() : null;
        stockMovementRepository.save(StockMovement.builder()
                .product(product)
                .movementType(qty > 0 ? MovementType.OFFLINE_SALE : MovementType.ADJUSTMENT)
                .quantity(-qty)
                .balanceAfter(newBalance)
                .movementDate(LocalDateTime.now())
                .referenceType(remark.startsWith("Counter") ? "OFFLINE_BILL" : "OFFLINE_BILL_EDIT")
                .referenceId(bill.getId().toString())
                .createdBy(admin)
                .unitCost(unit)
                .totalValue(unit != null ? money(unit.multiply(BigDecimal.valueOf(Math.abs(qty)))) : null)
                .remarks(remark + bill.getBillNumber())
                .build());
    }

    private static String billMethod(String requested, BigDecimal total, BigDecimal paid, BigDecimal fromAdvance) {
        String method = requested == null || requested.isBlank() ? "CASH" : requested.trim().toUpperCase();
        if ("POINTS".equals(method) || "DUE".equals(method) || ADVANCE.equals(method)) method = "CASH";   // re-derived below
        if (!PAYMENT_METHODS.contains(method)) {
            throw new BadRequestException("Invalid payment method");
        }
        if (total.signum() == 0) return "POINTS";   // fully paid with loyalty points
        if (paid.signum() == 0) return fromAdvance.signum() > 0 ? ADVANCE : "DUE";
        return method;
    }

    /**
     * Record a credit sale written down outside the POS (e.g. an old "udhaar" from the notebook).
     * Items can be free text; nothing here touches stock.
     */
    @Transactional
    public BillResponse createManualDue(UUID adminId, ManualDueRequest request) {
        String phone = normalizePhone(request.customerPhone());
        User admin = userRepository.findById(adminId).orElseThrow(() -> new NotFoundException("User not found"));
        LocalDate today = TimeUtil.shopToday();
        LocalDate date = request.billDate() != null ? request.billDate() : today;
        if (date.isAfter(today)) {
            throw new BadRequestException("Purchase date cannot be in the future");
        }

        List<OfflineBillItem> items = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (ManualItemRequest it : request.items()) {
            Product product = it.productId() != null ? productRepository.findById(it.productId()).orElse(null) : null;
            String name = product != null ? product.getName() : blankToNull(it.name());
            if (name == null) {
                throw new BadRequestException("Every item needs a name");
            }
            BigDecimal unit = money(it.unitPrice());
            BigDecimal line = money(unit.multiply(BigDecimal.valueOf(it.quantity())));
            total = total.add(line);
            items.add(OfflineBillItem.builder()
                    .product(product)
                    .productName(name)
                    .productSku(product != null ? product.getSku() : null)
                    .quantity(it.quantity())
                    .unitPrice(unit)
                    .mrp(unit)
                    .costPrice(product != null ? product.getPurchasingPrice() : null)
                    .discount(BigDecimal.ZERO)
                    .subtotal(line)
                    .build());
        }
        total = money(total);
        BigDecimal paid = request.amountPaid() == null ? BigDecimal.ZERO.setScale(2) : money(request.amountPaid());
        if (paid.compareTo(total) > 0) {
            throw new BadRequestException("Paid amount cannot be more than the total (₹" + total + ")");
        }
        BigDecimal due = total.subtract(paid);
        String method = paid.signum() == 0 ? "DUE" : normalizeMethod(request.paymentMethod());

        OfflineBill bill = OfflineBill.builder()
                .billNumber(generateBillNumber())
                .billDate(date.equals(today) ? LocalDateTime.now() : shopNoon(date))
                .createdBy(admin)
                .customerName(blankToNull(request.customerName()))
                .customerPhone(phone)
                .subtotal(total)
                .discount(BigDecimal.ZERO)
                .tax(BigDecimal.ZERO)
                .total(total)
                .amountPaid(paid)
                .paidAtBilling(paid)
                .amountDue(due)
                .paymentMethod(method)
                .notes(blankToNull(request.notes()))
                .voided(false)
                .source("MANUAL")
                .dueDate(due.signum() > 0 ? validDueDate(request.dueDate()) : null)
                .build();
        bill = billRepository.save(bill);
        for (OfflineBillItem item : items) {
            item.setBill(bill);
            bill.getItems().add(item);
        }
        loyaltyService.recordBill(bill, null, adminId);   // earns only if "manual entries" is ticked in loyalty settings
        bill = billRepository.save(bill);
        log.info("Manual due {} for {}: total={}, paid={}, due={}", bill.getBillNumber(), phone, total, paid, due);
        return toResponse(bill, List.of());
    }

    /**
     * The customer bargained after the bill was made (e.g. ₹30 bill, paid ₹20 and the shop agreed).
     * Lowers the bill total and the due by the same amount; it is a discount, not a payment.
     */
    @Transactional
    public BillResponse applyBillDiscount(UUID billId, BillDiscountRequest request) {
        OfflineBill bill = findBill(billId);
        entityManager.refresh(bill, LockModeType.PESSIMISTIC_WRITE);
        if (Boolean.TRUE.equals(bill.getVoided())) {
            throw new BadRequestException("Bill is void");
        }
        BigDecimal amount = money(request.amount());
        if (amount.compareTo(bill.getAmountDue()) > 0) {
            throw new BadRequestException("Discount cannot be more than the due (₹" + bill.getAmountDue() + ")");
        }
        List<OfflineBillItem> items = bill.getItems();
        List<BigDecimal> shares = spread(items.stream().map(OfflineBillItem::getSubtotal).toList(), amount);
        for (int i = 0; i < items.size(); i++) {
            OfflineBillItem it = items.get(i);
            BigDecimal sub = it.getSubtotal().subtract(shares.get(i));
            it.setSubtotal(sub);
            it.setUnitPrice(sub.divide(BigDecimal.valueOf(it.getQuantity()), 2, RoundingMode.HALF_UP));
            it.setDiscount(money((it.getDiscount() != null ? it.getDiscount() : BigDecimal.ZERO).add(shares.get(i))));
        }
        bill.setTotal(bill.getTotal().subtract(amount));
        bill.setDiscount(money((bill.getDiscount() != null ? bill.getDiscount() : BigDecimal.ZERO).add(amount)));
        bill.setAmountDue(bill.getAmountDue().subtract(amount));
        if (bill.getAmountDue().signum() == 0) {
            bill.setDueDate(null);
        }
        String note = "Bargain discount ₹" + amount + (request.note() != null && !request.note().isBlank() ? " — " + request.note().trim() : "");
        bill.setNotes(bill.getNotes() == null ? note : bill.getNotes() + " | " + note);
        loyaltyService.reEarn(bill, null, "Bargain after billing");
        log.info("Bill {}: bargain discount {} applied, due now {}", bill.getBillNumber(), amount, bill.getAmountDue());
        return toResponse(billRepository.save(bill), duePaymentRepository.findByBillIdOrderByPaidAtAsc(billId));
    }

    /**
     * Split {@code amount} across lines in proportion to their value, to the paisa;
     * rounding leftovers go to the biggest lines so the shares always add up exactly.
     */
    static List<BigDecimal> spread(List<BigDecimal> lines, BigDecimal amount) {
        List<BigDecimal> shares = new ArrayList<>();
        BigDecimal sum = lines.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        if (amount.signum() == 0 || sum.signum() == 0) {
            lines.forEach(l -> shares.add(BigDecimal.ZERO.setScale(2)));
            return shares;
        }
        BigDecimal given = BigDecimal.ZERO;
        for (BigDecimal l : lines) {
            BigDecimal s = amount.multiply(l).divide(sum, 2, RoundingMode.DOWN);
            shares.add(s);
            given = given.add(s);
        }
        BigDecimal left = amount.subtract(given);
        Integer[] order = new Integer[lines.size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        Arrays.sort(order, (a, b) -> lines.get(b).compareTo(lines.get(a)));
        BigDecimal paisa = new BigDecimal("0.01");
        for (int k = 0; left.signum() > 0; k = (k + 1) % order.length) {
            int i = order[k];
            if (shares.get(i).add(paisa).compareTo(lines.get(i)) <= 0) {
                shares.set(i, shares.get(i).add(paisa));
                left = left.subtract(paisa);
            }
        }
        return shares;
    }

    /** The "your TDC points" WhatsApp message can be sent once per bill; the next bill allows it again. */
    @Transactional
    public BillResponse markLoyaltyMessageSent(UUID billId) {
        OfflineBill bill = findBill(billId);
        entityManager.refresh(bill, LockModeType.PESSIMISTIC_WRITE);
        if (Boolean.TRUE.equals(bill.getVoided())) {
            throw new BadRequestException("Bill is void");
        }
        if (bill.getLoyaltyMsgSentAt() != null) {
            throw new BadRequestException("TDC points message was already sent for this bill on " + TimeUtil.format(bill.getLoyaltyMsgSentAt()));
        }
        bill.setLoyaltyMsgSentAt(LocalDateTime.now());
        return toResponse(billRepository.save(bill), duePaymentRepository.findByBillIdOrderByPaidAtAsc(billId));
    }

    @Transactional
    public BillResponse setDueDate(UUID billId, DueDateRequest request) {
        OfflineBill bill = findBill(billId);
        if (Boolean.TRUE.equals(bill.getVoided()) || bill.getAmountDue().signum() <= 0) {
            throw new BadRequestException("This bill has no pending due");
        }
        bill.setDueDate(request.dueDate() == null ? null : validDueDate(request.dueDate()));
        return toResponse(billRepository.save(bill), duePaymentRepository.findByBillIdOrderByPaidAtAsc(billId));
    }

    @Transactional(readOnly = true)
    public PageResponse<BillResponse> searchBills(LocalDate from, LocalDate to, String q, boolean includeVoided, int page, int size) {
        LocalDate start = from != null ? from : TimeUtil.shopToday().minusDays(30);
        LocalDate end = to != null ? to : TimeUtil.shopToday();
        if (end.isBefore(start)) {
            throw new BadRequestException("'to' date must be after 'from' date");
        }
        String term = q == null || q.isBlank() ? null : q.trim();
        Page<OfflineBill> result = billRepository.search(TimeUtil.startOfShopDay(start), TimeUtil.startOfShopDay(end.plusDays(1)),
                term, includeVoided, PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100), Sort.by("billDate").descending()));
        return PageResponse.<BillResponse>builder()
                .content(result.getContent().stream().map(b -> toResponse(b, null)).toList())
                .page(result.getNumber())
                .size(result.getSize())
                .totalElements(result.getTotalElements())
                .totalPages(result.getTotalPages())
                .last(result.isLast())
                .build();
    }

    /** The customer's view of one bill, opened from the link in the WhatsApp bill message. */
    @Transactional(readOnly = true)
    public PublicBillResponse publicBill(UUID id) {
        OfflineBill b = findBill(id);
        List<PublicBillItem> items = b.getItems().stream()
                .map(i -> new PublicBillItem(i.getProductName(), i.getQuantity(), i.getMrp(), i.getUnitPrice(), i.getSubtotal(), i.getPointsDiscount()))
                .toList();
        int qty = b.getItems().stream().mapToInt(OfflineBillItem::getQuantity).sum();
        String phone = readStoredPhone(b.getCustomerPhone());
        String masked = phone != null && phone.length() >= 4 ? "XXXXXX" + phone.substring(phone.length() - 4) : null;
        return new PublicBillResponse(b.getId(), b.getBillNumber(), TimeUtil.format(b.getBillDate()), b.getCustomerName(), masked,
                items, qty, b.getSubtotal(), b.getDiscount(), b.getTotal(), b.getAmountPaid(), b.getAmountDue(), b.getPaymentMethod(),
                b.getNotes(), Boolean.TRUE.equals(b.getVoided()), b.getVoidReason(),
                b.getLoyaltyPointsEarned(), b.getLoyaltyPointsRedeemed(), b.getLoyaltyRedeemedValue(), b.getLoyaltyBalanceAfter(),
                b.getLoyaltyGiftPoints(), b.getLoyaltyGifts(), b.getAdvanceUsed(), b.getAdvanceAdded(), b.getOldDuePaid());
    }

    @Transactional(readOnly = true)
    public BillResponse getBill(UUID id) {
        OfflineBill bill = findBill(id);
        return toResponse(bill, duePaymentRepository.findByBillIdOrderByPaidAtAsc(id));
    }

    @Transactional
    public BillResponse recordPayment(UUID adminId, UUID billId, RecordPaymentRequest request) {
        OfflineBill bill = findBill(billId);
        entityManager.refresh(bill, LockModeType.PESSIMISTIC_WRITE);
        if (Boolean.TRUE.equals(bill.getVoided())) {
            throw new BadRequestException("Bill is void");
        }
        if (ADVANCE.equals(request.paymentMethod()) && !Boolean.TRUE.equals(request.writeOff())) {
            advanceService.use(bill, money(request.amount()), LocalDateTime.now(), adminId);
        }
        applyPayment(bill, money(request.amount()), request, adminId, true);
        return toResponse(bill, duePaymentRepository.findByBillIdOrderByPaidAtAsc(billId));
    }

    /** Collect a payment from a customer and settle their oldest dues first (FIFO). Method ADVANCE spends their advance. */
    @Transactional
    public List<BillResponse> collectFromCustomer(UUID adminId, String rawPhone, RecordPaymentRequest request) {
        String phone = normalizePhone(rawPhone);
        BigDecimal remaining = money(request.amount());
        List<OfflineBill> open = billRepository.findByCustomerPhoneAndVoidedFalseAndAmountDueGreaterThanOrderByBillDateAsc(phone, BigDecimal.ZERO);
        BigDecimal totalDue = open.stream().map(OfflineBill::getAmountDue).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (open.isEmpty()) {
            throw new BadRequestException("No pending due for this customer");
        }
        if (remaining.compareTo(totalDue) > 0) {
            throw new BadRequestException("Amount is more than the total due (₹" + totalDue + ")");
        }
        boolean fromAdvance = ADVANCE.equals(request.paymentMethod()) && !Boolean.TRUE.equals(request.writeOff());
        List<BillResponse> touched = new ArrayList<>();
        for (OfflineBill bill : open) {
            if (remaining.signum() <= 0) break;
            entityManager.refresh(bill, LockModeType.PESSIMISTIC_WRITE);
            BigDecimal part = remaining.min(bill.getAmountDue());
            if (part.signum() <= 0) continue;
            if (fromAdvance) advanceService.use(bill, part, LocalDateTime.now(), adminId);
            applyPayment(bill, part, request, adminId, false);
            remaining = remaining.subtract(part);
            touched.add(toResponse(bill, null));
        }
        return touched;
    }

    @Transactional
    @CacheEvict(value = {"products", "featuredProducts"}, allEntries = true)
    public BillResponse voidBill(UUID adminId, UUID billId, VoidBillRequest request) {
        OfflineBill bill = findBill(billId);
        entityManager.refresh(bill, LockModeType.PESSIMISTIC_WRITE);
        if (Boolean.TRUE.equals(bill.getVoided())) {
            throw new BadRequestException("Bill is already void");
        }
        User admin = userRepository.findById(adminId).orElse(null);
        bill.getItems().stream()
                .map(OfflineBillItem::getProduct)
                .filter(Objects::nonNull)
                .distinct()
                .sorted(Comparator.comparing(p -> p.getId().toString()))
                .forEach(p -> entityManager.refresh(p, LockModeType.PESSIMISTIC_WRITE));
        boolean restock = !"MANUAL".equals(bill.getSource());
        for (OfflineBillItem item : bill.getItems()) {
            Product product = item.getProduct();
            if (!restock || product == null || !displayService.tracksStock(product)) continue;
            int newBalance = product.getStockQuantity() + item.getQuantity();
            product.setStockQuantity(newBalance);
            stockMovementRepository.save(StockMovement.builder()
                    .product(product)
                    .movementType(MovementType.ADJUSTMENT)
                    .quantity(item.getQuantity())
                    .balanceAfter(newBalance)
                    .movementDate(LocalDateTime.now())
                    .referenceType("OFFLINE_BILL_VOID")
                    .referenceId(bill.getId().toString())
                    .createdBy(admin)
                    .unitCost(item.getUnitPrice())
                    .totalValue(item.getSubtotal())
                    .remarks("Bill voided: " + bill.getBillNumber())
                    .build());
        }
        loyaltyService.reverseBill(bill, adminId, "Bill voided", true);
        // advance spent on this bill goes back to the customer's advance; extra money given with it stays where it was put
        BigDecimal fromAdvance = advancePaid(duePaymentRepository.findByBillIdOrderByPaidAtAsc(billId));
        if (fromAdvance.signum() > 0) advanceService.restore(bill, fromAdvance, adminId);
        bill.setVoided(true);
        bill.setVoidedAt(LocalDateTime.now());
        bill.setVoidReason(request.reason().trim());
        bill.setAmountDue(BigDecimal.ZERO);
        return toResponse(billRepository.save(bill), duePaymentRepository.findByBillIdOrderByPaidAtAsc(billId));
    }

    private static final int STALE_DAYS = 30;
    private static final List<String> STATUS_ORDER = List.of("OVERDUE", "DUE_TODAY", "STALE", "UPCOMING", "NO_DATE");

    /**
     * One row per customer with money pending, ordered by urgency:
     * overdue promises first, then due today, then old dues without a promise date.
     */
    @Transactional(readOnly = true)
    public List<DueCustomerResponse> dueCustomers() {
        LocalDate today = TimeUtil.shopToday();
        Map<String, List<OfflineBill>> byPhone = new HashMap<>();
        for (OfflineBill b : billRepository.findByVoidedFalseAndAmountDueGreaterThan(BigDecimal.ZERO)) {
            byPhone.computeIfAbsent(b.getCustomerPhone(), k -> new ArrayList<>()).add(b);
        }
        Map<String, DueReminder> reminders = new HashMap<>();
        dueReminderRepository.findByCustomerPhoneIn(byPhone.keySet()).forEach(r -> reminders.put(r.getCustomerPhone(), r));

        List<DueCustomerResponse> out = new ArrayList<>(byPhone.size());
        byPhone.forEach((phone, bills) -> {
            BigDecimal due = bills.stream().map(OfflineBill::getAmountDue).reduce(BigDecimal.ZERO, BigDecimal::add);
            LocalDateTime oldest = bills.stream().map(OfflineBill::getBillDate).min(Comparator.naturalOrder()).orElse(null);
            LocalDateTime latest = bills.stream().map(OfflineBill::getBillDate).max(Comparator.naturalOrder()).orElse(null);
            LocalDate nextDue = bills.stream().map(OfflineBill::getDueDate).filter(Objects::nonNull).min(Comparator.naturalOrder()).orElse(null);
            String name = bills.stream().sorted(Comparator.comparing(OfflineBill::getBillDate).reversed())
                    .map(OfflineBill::getCustomerName).filter(Objects::nonNull).findFirst().orElse(null);
            LocalDate oldestDate = TimeUtil.toShopDate(oldest);
            long days = oldestDate != null ? java.time.temporal.ChronoUnit.DAYS.between(oldestDate, today) : 0;
            String status = nextDue != null
                    ? (nextDue.isBefore(today) ? "OVERDUE" : nextDue.equals(today) ? "DUE_TODAY" : "UPCOMING")
                    : (days > STALE_DAYS ? "STALE" : "NO_DATE");
            DueReminder r = reminders.get(phone);
            out.add(new DueCustomerResponse(phone, name, money(due), bills.size(), TimeUtil.format(latest), oldestDate, days,
                    nextDue, status, r != null ? TimeUtil.format(r.getLastRemindedAt()) : null, r != null ? r.getRemindCount() : 0));
        });
        out.sort(Comparator.comparingInt((DueCustomerResponse d) -> STATUS_ORDER.indexOf(d.status()))
                .thenComparing(d -> d.nextDueDate() != null ? d.nextDueDate() : LocalDate.MAX)
                .thenComparing(DueCustomerResponse::totalDue, Comparator.reverseOrder()));
        return out;
    }

    /** Full account statement for one customer with a running balance. */
    @Transactional(readOnly = true)
    public LedgerResponse ledger(String rawPhone) {
        String phone = normalizePhone(rawPhone);
        List<OfflineBill> bills = billRepository.findByCustomerPhoneOrderByBillDateDesc(phone).stream()
                .filter(b -> !Boolean.TRUE.equals(b.getVoided()))
                .toList();
        List<CustomerAdvance> advances = advanceService.entries(phone);
        if (bills.isEmpty() && advances.isEmpty()) {
            throw new NotFoundException("No bills for this customer");
        }
        Map<UUID, OfflineBill> billById = new HashMap<>();
        bills.forEach(b -> billById.put(b.getId(), b));

        record Raw(LocalDateTime at, int order, LedgerEntry proto) {
        }
        List<Raw> raws = new ArrayList<>();
        for (OfflineBill b : bills) {
            String desc = b.getItems().stream()
                    .map(i -> i.getProductName() + " × " + i.getQuantity())
                    .reduce((a, c) -> a + ", " + c).orElse("Purchase");
            raws.add(new Raw(b.getBillDate(), 0, new LedgerEntry(null, "BILL", b.getId(), b.getBillNumber(), desc,
                    b.getTotal(), BigDecimal.ZERO, null, null, b.getNotes())));
            BigDecimal atBilling = b.getPaidAtBilling() != null ? b.getPaidAtBilling() : BigDecimal.ZERO;
            if (atBilling.signum() > 0) {
                raws.add(new Raw(b.getBillDate(), 1, new LedgerEntry(null, "PAYMENT", b.getId(), b.getBillNumber(),
                        "Paid at purchase", BigDecimal.ZERO, atBilling, null, b.getPaymentMethod(), null)));
            }
        }
        BigDecimal writtenOff = BigDecimal.ZERO;
        for (DuePayment p : duePaymentRepository.findByBillIdIn(billById.keySet())) {
            if (ADVANCE.equals(p.getPaymentMethod())) continue;   // already credited when the advance was given
            boolean wo = "WRITE_OFF".equals(p.getPaymentMethod());
            if (wo) writtenOff = writtenOff.add(p.getAmount());
            raws.add(new Raw(p.getPaidAt() != null ? p.getPaidAt() : p.getRecordedAt(), 2, new LedgerEntry(null, wo ? "WRITE_OFF" : "PAYMENT",
                    p.getBill().getId(), p.getBill().getBillNumber(), wo ? "Written off" : "Due payment received",
                    BigDecimal.ZERO, p.getAmount(), null, p.getPaymentMethod(), p.getNote())));
        }
        for (CustomerAdvance a : advances) {
            boolean in = CustomerAdvance.RECEIVED.equals(a.getType());
            if (!in && !CustomerAdvance.RETURNED.equals(a.getType())) continue;   // used / restored: no money moved
            BigDecimal amt = a.getAmount().abs();
            UUID linked = a.getBillId() != null && billById.containsKey(a.getBillId()) ? a.getBillId() : null;
            raws.add(new Raw(a.getEntryAt(), 2, new LedgerEntry(null, in ? "ADVANCE" : "ADVANCE_RETURN", linked, a.getBillNumber(),
                    in ? "Advance received" : "Advance returned", in ? BigDecimal.ZERO : amt, in ? amt : BigDecimal.ZERO,
                    null, a.getPaymentMethod(), a.getNote())));
        }
        raws.sort(Comparator.comparing(Raw::at).thenComparingInt(Raw::order));

        BigDecimal balance = BigDecimal.ZERO;
        BigDecimal purchased = BigDecimal.ZERO;
        BigDecimal paid = BigDecimal.ZERO;
        List<LedgerEntry> entries = new ArrayList<>(raws.size());
        for (Raw r : raws) {
            LedgerEntry e = r.proto();
            balance = balance.add(e.debit()).subtract(e.credit());
            if ("BILL".equals(e.type())) purchased = purchased.add(e.debit());
            if ("PAYMENT".equals(e.type()) || "ADVANCE".equals(e.type())) paid = paid.add(e.credit());
            if ("ADVANCE_RETURN".equals(e.type())) paid = paid.subtract(e.debit());
            entries.add(new LedgerEntry(TimeUtil.format(r.at()), e.type(), e.billId(), e.reference(), e.description(),
                    e.debit(), e.credit(), balance, e.method(), e.note()));
        }
        LocalDate nextDue = bills.stream().filter(b -> b.getAmountDue().signum() > 0).map(OfflineBill::getDueDate)
                .filter(Objects::nonNull).min(Comparator.naturalOrder()).orElse(null);
        String name = bills.stream().map(OfflineBill::getCustomerName).filter(Objects::nonNull).findFirst()
                .orElseGet(() -> advances.stream().map(CustomerAdvance::getCustomerName).filter(Objects::nonNull).findFirst().orElse(null));
        BigDecimal totalDue = bills.stream().map(OfflineBill::getAmountDue).reduce(BigDecimal.ZERO, BigDecimal::add);
        DueReminder rem = dueReminderRepository.findByCustomerPhone(phone).orElse(null);
        return new LedgerResponse(phone, name, money(purchased), money(paid), money(writtenOff), money(balance),
                balance.signum() == 0, nextDue, rem != null ? TimeUtil.format(rem.getLastRemindedAt()) : null,
                rem != null ? rem.getRemindCount() : 0, entries, money(totalDue), advanceService.balance(phone));
    }

    // ------------------------------------------------------------------ customer advance

    @Transactional(readOnly = true)
    public AdvanceBalanceResponse advanceBalance(String rawPhone) {
        String phone = normalizePhone(rawPhone);
        return new AdvanceBalanceResponse(phone, null, advanceService.balance(phone), null);
    }

    @Transactional(readOnly = true)
    public List<AdvanceBalanceResponse> advanceCustomers() {
        return advanceService.balances().stream()
                .map(r -> new AdvanceBalanceResponse((String) r[0], (String) r[1], money((BigDecimal) r[2]), TimeUtil.format((LocalDateTime) r[3])))
                .toList();
    }

    @Transactional
    public AdvanceBalanceResponse changeAdvance(UUID adminId, String rawPhone, AdvanceRequest request) {
        String phone = normalizePhone(rawPhone);
        BigDecimal amount = money(request.amount());
        String method = normalizeMethod(request.paymentMethod());
        String name = billRepository.findNamesByPhone(phone, PageRequest.of(0, 1)).stream().findFirst().orElse(null);
        if (Boolean.TRUE.equals(request.giveBack())) {
            advanceService.giveBack(phone, name, amount, method, blankToNull(request.note()), adminId);
        } else {
            advanceService.receive(phone, name, amount, method, null, blankToNull(request.note()), LocalDateTime.now(), adminId);
        }
        return advanceBalance(phone);
    }

    private static BigDecimal advancePaid(List<DuePayment> payments) {
        return payments.stream().filter(p -> ADVANCE.equals(p.getPaymentMethod()))
                .map(DuePayment::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Log that a reminder was sent (e.g. via WhatsApp) so the team doesn't nag twice. */
    @Transactional
    public void markReminded(String rawPhone) {
        String phone = normalizePhone(rawPhone);
        DueReminder r = dueReminderRepository.findByCustomerPhone(phone)
                .orElseGet(() -> DueReminder.builder().customerPhone(phone).remindCount(0).build());
        r.setLastRemindedAt(LocalDateTime.now());
        r.setRemindCount((r.getRemindCount() == null ? 0 : r.getRemindCount()) + 1);
        dueReminderRepository.save(r);
    }

    @Transactional(readOnly = true)
    public List<BillResponse> customerBills(String rawPhone) {
        return billRepository.findByCustomerPhoneOrderByBillDateDesc(normalizePhone(rawPhone)).stream()
                .map(b -> toResponse(b, null))
                .toList();
    }

    /**
     * Best known name for a mobile number, looked up on the server so it works from any device:
     * past counter bills, then the loyalty account, then a registered customer, then an online order.
     */
    @Transactional(readOnly = true)
    public CustomerNameResponse customerName(String rawPhone) {
        String phone = normalizePhone(rawPhone);
        String name = billRepository.findNamesByPhone(phone, PageRequest.of(0, 1)).stream().findFirst().orElse(null);
        String source = name != null ? "BILL" : null;
        if (name == null) {
            try {
                String n = loyaltyService.account(phone).customerName();
                if (n != null && !n.isBlank()) { name = n; source = "LOYALTY"; }
            } catch (RuntimeException ignored) { /* loyalty off or not set up */ }
        }
        if (name == null) {
            name = userRepository.findFirstByPhone(phone).map(BillingService::fullName).orElse(null);
            if (name != null) source = "CUSTOMER";
        }
        if (name == null) {
            name = orderRepository.findFirstByCustomerPhoneOrderByCreatedAtDesc(phone)
                    .map(Order::getUser).map(BillingService::fullName).orElse(null);
            if (name != null) source = "ORDER";
        }
        return new CustomerNameResponse(phone, name == null ? null : name.trim(), source);
    }

    /** Everyone billed at the counter (one row per mobile number), newest bill first. */
    @Transactional(readOnly = true)
    public List<BillingCustomerResponse> billingCustomers() {
        Map<String, String> names = new HashMap<>();
        for (Object[] r : billRepository.phoneNamesNewestFirst()) names.putIfAbsent((String) r[0], ((String) r[1]).trim());
        Set<String> registered = new HashSet<>();
        for (String p : userRepository.customerPhones()) {
            String d = readStoredPhone(p);
            if (d != null) registered.add(d);
        }
        List<Object[]> rows = new ArrayList<>(billRepository.billingCustomerSummary());
        rows.sort(Comparator.comparing((Object[] r) -> (LocalDateTime) r[5], Comparator.nullsLast(Comparator.reverseOrder())));
        List<BillingCustomerResponse> out = new ArrayList<>(rows.size());
        for (Object[] r : rows) {
            String phone = (String) r[0];
            if (phone == null || phone.isBlank()) continue;
            out.add(new BillingCustomerResponse(phone, names.get(phone), ((Number) r[1]).longValue(),
                    money((BigDecimal) r[2]), money((BigDecimal) r[3]),
                    TimeUtil.format((LocalDateTime) r[4]), TimeUtil.format((LocalDateTime) r[5]), registered.contains(phone)));
        }
        return out;
    }

    /**
     * New-bill customer search: name or number containing q (like '%q%') among billing customers
     * (saved bills) and registered customers. One hit per mobile number.
     */
    @Transactional(readOnly = true)
    public List<CustomerSearchResult> searchCustomers(String rawQ, int limit) {
        String q = rawQ == null ? "" : rawQ.trim();
        if (q.length() < 2) return List.of();
        int max = Math.max(1, Math.min(limit, 30));
        Map<String, String[]> hits = new LinkedHashMap<>(); // phone -> {name, source}

        for (Object[] r : billRepository.searchCustomers(q, PageRequest.of(0, 200))) {
            String phone = (String) r[0];
            String name = r[1] == null || ((String) r[1]).isBlank() ? null : ((String) r[1]).trim();
            String[] h = hits.get(phone);
            if (h == null) {
                if (hits.size() >= max) continue;
                hits.put(phone, new String[]{name, "BILLING"});
            } else if (h[0] == null && name != null) {
                h[0] = name;
            }
        }
        for (User u : userRepository.searchCustomers(q, PageRequest.of(0, 50))) {
            String phone = readStoredPhone(u.getPhone());
            if (phone == null) continue;
            String[] h = hits.get(phone);
            if (h != null) {
                h[1] = "BOTH";
                if (h[0] == null) h[0] = fullName(u);
            } else if (hits.size() < max) {
                hits.put(phone, new String[]{fullName(u), "REGISTERED"});
            }
        }
        List<CustomerSearchResult> out = new ArrayList<>(hits.size());
        hits.forEach((phone, h) -> {
            String name = h[0];
            if (name == null) name = billRepository.findNamesByPhone(phone, PageRequest.of(0, 1)).stream().findFirst().orElse(null);
            out.add(new CustomerSearchResult(phone, name == null ? null : name.trim(), h[1]));
        });
        return out;
    }

    private static String fullName(User u) {
        if (u == null) return null;
        String n = ((u.getFirstName() == null ? "" : u.getFirstName()) + " " + (u.getLastName() == null ? "" : u.getLastName())).trim();
        return n.isEmpty() ? null : n;
    }

    // ------------------------------------------------------------------ helpers

    private void applyPayment(OfflineBill bill, BigDecimal amount, RecordPaymentRequest request, UUID adminId, boolean strict) {
        if (amount.signum() <= 0) {
            throw new BadRequestException("Amount must be greater than 0");
        }
        if (amount.compareTo(bill.getAmountDue()) > 0) {
            if (strict) throw new BadRequestException("Amount is more than the due (₹" + bill.getAmountDue() + ")");
            amount = bill.getAmountDue();
        }
        boolean writeOff = Boolean.TRUE.equals(request.writeOff());
        String pm = writeOff ? "WRITE_OFF" : ADVANCE.equals(request.paymentMethod()) ? ADVANCE : normalizeMethod(request.paymentMethod());

        LocalDate today = TimeUtil.shopToday();
        LocalDate paidOn = request.paidOn() != null ? request.paidOn() : today;
        if (paidOn.isAfter(today)) {
            throw new BadRequestException("Payment date cannot be in the future");
        }
        if (paidOn.isBefore(TimeUtil.toShopDate(bill.getBillDate()))) {
            throw new BadRequestException("Payment date cannot be before the bill date");
        }

        if (!writeOff) {
            bill.setAmountPaid(bill.getAmountPaid().add(amount));
        }
        bill.setAmountDue(bill.getAmountDue().subtract(amount));
        if (bill.getAmountDue().signum() == 0) {
            bill.setDueDate(null);
        }
        billRepository.save(bill);
        duePaymentRepository.save(DuePayment.builder()
                .bill(bill)
                .amount(amount)
                .paymentMethod(pm)
                .note(blankToNull(request.note()))
                .paidAt(paidOn.equals(today) ? LocalDateTime.now() : shopNoon(paidOn))
                .receivedBy(adminId != null ? userRepository.findById(adminId).orElse(null) : null)
                .build());
    }

    private static String normalizeMethod(String method) {
        String pm = method == null || method.isBlank() ? "CASH" : method.trim().toUpperCase();
        if (!PAYMENT_METHODS.contains(pm) || "DUE".equals(pm)) {
            throw new BadRequestException("Invalid payment method");
        }
        return pm;
    }

    private static LocalDate validDueDate(LocalDate d) {
        if (d != null && d.isBefore(TimeUtil.shopToday())) {
            throw new BadRequestException("Promise date cannot be in the past");
        }
        return d;
    }

    /** When a counter sale happened: now for today (or no date), noon of that day for a back-dated bill. */
    private static LocalDateTime saleTime(LocalDate d) {
        LocalDate today = TimeUtil.shopToday();
        if (d == null || d.equals(today)) return LocalDateTime.now();
        if (d.isAfter(today)) throw new BadRequestException("Bill date cannot be in the future");
        return shopNoon(d);
    }

    /** Noon of a shop-local day, in server time (used for back-dated entries). */
    private static LocalDateTime shopNoon(LocalDate d) {
        return TimeUtil.startOfShopDay(d).plusHours(12);
    }

    private OfflineBill findBill(UUID id) {
        return billRepository.findById(id).orElseThrow(() -> new NotFoundException("Bill not found"));
    }

    private String generateBillNumber() {
        String number;
        do {
            number = "DC-" + TimeUtil.shopToday().format(BILL_NO_DATE) + "-" + String.format("%04d", RANDOM.nextInt(10000));
        } while (billRepository.existsByBillNumber(number));
        return number;
    }

    private static BigDecimal listedPrice(Product p) {
        return money(p.getDiscountPrice() != null ? p.getDiscountPrice() : p.getPrice());
    }

    private static BigDecimal money(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v.setScale(2, RoundingMode.HALF_UP);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private BillResponse toResponse(OfflineBill b, List<DuePayment> payments) {
        List<BillItemResponse> items = b.getItems().stream()
                .map(i -> new BillItemResponse(i.getProduct() != null ? i.getProduct().getId() : null, i.getProductName(), i.getProductSku(), i.getQuantity(),
                        i.getMrp(), i.getUnitPrice(), i.getCostPrice(), i.getSubtotal(), i.getPointsDiscount()))
                .toList();
        int qty = b.getItems().stream().mapToInt(OfflineBillItem::getQuantity).sum();
        List<PaymentResponse> paymentList = payments == null ? null : payments.stream()
                .map(p -> new PaymentResponse(p.getId(), p.getAmount(), p.getPaymentMethod(), p.getNote(),
                        TimeUtil.format(p.getPaidAt() != null ? p.getPaidAt() : p.getRecordedAt())))
                .toList();
        String createdBy = b.getCreatedBy() != null
                ? (Objects.toString(b.getCreatedBy().getFirstName(), "") + " " + Objects.toString(b.getCreatedBy().getLastName(), "")).trim()
                : null;
        BigDecimal writtenOff = payments == null ? null : payments.stream()
                .filter(p -> "WRITE_OFF".equals(p.getPaymentMethod()))
                .map(DuePayment::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new BillResponse(b.getId(), b.getBillNumber(), TimeUtil.format(b.getBillDate()), b.getCustomerName(), b.getCustomerPhone(),
                items, qty, b.getSubtotal(), b.getDiscount(), b.getTotal(), b.getAmountPaid(), b.getAmountDue(), b.getPaymentMethod(),
                b.getNotes(), createdBy, Boolean.TRUE.equals(b.getVoided()), b.getVoidReason(),
                b.getSource() != null ? b.getSource() : "POS", b.getDueDate(), writtenOff, paymentList,
                b.getLoyaltyPointsEarned(), b.getLoyaltyPointsRedeemed(), b.getLoyaltyRedeemedValue(), b.getLoyaltyBalanceAfter(),
                b.getPaidAtBilling(), TimeUtil.format(b.getEditedAt()), b.getEditCount() == null ? 0 : b.getEditCount(),
                b.getLoyaltyGiftPoints(), b.getLoyaltyGifts(), giftIds(b.getLoyaltyGiftIds()), TimeUtil.format(b.getLoyaltyMsgSentAt()),
                b.getAdvanceUsed(), b.getAdvanceAdded(), b.getOldDuePaid());
    }

    private static List<UUID> giftIds(String csv) {
        if (csv == null || csv.isBlank()) return List.of();
        return Arrays.stream(csv.split(",")).map(String::trim).filter(x -> !x.isEmpty()).map(UUID::fromString).toList();
    }
}
