package com.divinecorner.service;

import com.divinecorner.entity.CustomerAdvance;
import com.divinecorner.entity.OfflineBill;
import com.divinecorner.exception.BadRequestException;
import com.divinecorner.repository.CustomerAdvanceRepository;
import com.divinecorner.tenant.TenantContext;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.TreeSet;
import java.util.UUID;

/** Customer advances: money the shop is holding for a customer. The balance can never go below zero. */
@Service
@RequiredArgsConstructor
public class AdvanceService {

    private final CustomerAdvanceRepository repository;

    @Transactional(readOnly = true)
    public BigDecimal balance(String phone) {
        return repository.balance(shop(), phone).setScale(2, RoundingMode.HALF_UP);
    }

    @Transactional(readOnly = true)
    public List<CustomerAdvance> entries(String phone) {
        return repository.findByShopIdAndCustomerPhoneOrderByEntryAtAsc(shop(), phone);
    }

    @Transactional(readOnly = true)
    public List<Object[]> balances() {
        return repository.balances(shop());
    }

    @Transactional(readOnly = true)
    public BigDecimal netCashBetween(LocalDateTime from, LocalDateTime to) {
        return repository.netCashBetween(shop(), from, to);
    }

    /** Customer left money with the shop; bill is the one it came with (null = given on its own). */
    @Transactional
    public void receive(String phone, String name, BigDecimal amount, String method, OfflineBill bill, String note,
                        LocalDateTime at, UUID adminId) {
        save(phone, name, CustomerAdvance.RECEIVED, amount, method, bill, note, at, adminId);
    }

    /** Hand advance money back to the customer. */
    @Transactional
    public void giveBack(String phone, String name, BigDecimal amount, String method, String note, UUID adminId) {
        requireBalance(phone, amount);
        save(phone, name, CustomerAdvance.RETURNED, amount.negate(), method, null, note, LocalDateTime.now(), adminId);
    }

    /** Spend advance on a bill. The caller records the matching ADVANCE payment on the bill. */
    @Transactional
    public void use(OfflineBill bill, BigDecimal amount, LocalDateTime at, UUID adminId) {
        requireBalance(bill.getCustomerPhone(), amount);
        save(bill.getCustomerPhone(), bill.getCustomerName(), CustomerAdvance.USED, amount.negate(), null, bill, null, at, adminId);
    }

    /** The bill was voided: the advance spent on it is available again. */
    @Transactional
    public void restore(OfflineBill bill, BigDecimal amount, UUID adminId) {
        save(bill.getCustomerPhone(), bill.getCustomerName(), CustomerAdvance.RESTORED, amount, null, bill, "Bill voided",
                LocalDateTime.now(), adminId);
    }

    /** Bill moved to another mobile number: its advance entries move along with it. */
    @Transactional
    public void moveBill(OfflineBill bill, String oldPhone, String newPhone) {
        for (String p : new TreeSet<>(List.of(oldPhone, newPhone))) lockedEntries(p);
        List<CustomerAdvance> rows = lockedEntries(oldPhone).stream()
                .filter(a -> bill.getId().equals(a.getBillId())).toList();
        if (rows.isEmpty()) return;
        rows.forEach(a -> a.setCustomerPhone(newPhone));
        repository.saveAllAndFlush(rows);
        if (balance(oldPhone).signum() < 0 || balance(newPhone).signum() < 0) {
            throw new BadRequestException("Mobile number can't be changed: advance linked to this bill is already used");
        }
    }

    /**
     * Wait for any other counter using this customer's advance, then read the rows. Two steps on purpose:
     * a single locking read that had to wait can miss the row the other counter just added.
     */
    private List<CustomerAdvance> lockedEntries(String phone) {
        repository.firstId(shop(), phone, PageRequest.of(0, 1)).forEach(repository::lockById);
        return repository.lockAll(shop(), phone);
    }

    private void requireBalance(String phone, BigDecimal amount) {
        BigDecimal balance = lockedEntries(phone).stream()
                .map(CustomerAdvance::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (amount.compareTo(balance) > 0) {
            throw new BadRequestException("Only ₹" + balance.setScale(2, RoundingMode.HALF_UP) + " advance is available for this customer");
        }
    }

    private void save(String phone, String name, String type, BigDecimal amount, String method, OfflineBill bill, String note,
                      LocalDateTime at, UUID adminId) {
        repository.save(CustomerAdvance.builder()
                .shopId(shop())
                .customerPhone(phone)
                .customerName(name)
                .type(type)
                .amount(amount)
                .paymentMethod(method)
                .billId(bill != null ? bill.getId() : null)
                .billNumber(bill != null ? bill.getBillNumber() : null)
                .note(note)
                .entryAt(at)
                .createdBy(adminId)
                .build());
    }

    private static String shop() {
        return TenantContext.currentShopId();
    }
}
