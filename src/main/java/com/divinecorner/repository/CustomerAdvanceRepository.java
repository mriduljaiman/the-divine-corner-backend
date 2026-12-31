package com.divinecorner.repository;

import com.divinecorner.entity.CustomerAdvance;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CustomerAdvanceRepository extends JpaRepository<CustomerAdvance, UUID> {

    List<CustomerAdvance> findByShopIdAndCustomerPhoneOrderByEntryAtAsc(String shopId, String customerPhone);

    /** The customer's first entry; locking it (by id) is what makes two counters take turns. */
    @Query("SELECT a.id FROM CustomerAdvance a WHERE a.shopId = :shopId AND a.customerPhone = :phone ORDER BY a.createdAt, a.id")
    List<UUID> firstId(@Param("shopId") String shopId, @Param("phone") String phone, Pageable one);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM CustomerAdvance a WHERE a.id = :id")
    Optional<CustomerAdvance> lockById(@Param("id") UUID id);

    /** All rows, read with a lock so the latest committed ones are seen. Lock the first entry before calling this. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM CustomerAdvance a WHERE a.shopId = :shopId AND a.customerPhone = :phone ORDER BY a.id")
    List<CustomerAdvance> lockAll(@Param("shopId") String shopId, @Param("phone") String phone);

    @Query("SELECT COALESCE(SUM(a.amount), 0) FROM CustomerAdvance a WHERE a.shopId = :shopId AND a.customerPhone = :phone")
    BigDecimal balance(@Param("shopId") String shopId, @Param("phone") String phone);

    /** phone, name, balance, last movement — customers who still have money with the shop. */
    @Query("SELECT a.customerPhone, MAX(a.customerName), SUM(a.amount), MAX(a.entryAt) FROM CustomerAdvance a " +
            "WHERE a.shopId = :shopId GROUP BY a.customerPhone HAVING SUM(a.amount) > 0 ORDER BY SUM(a.amount) DESC")
    List<Object[]> balances(@Param("shopId") String shopId);

    /** Net cash that came in as advance (received minus handed back). */
    @Query("SELECT COALESCE(SUM(a.amount), 0) FROM CustomerAdvance a WHERE a.shopId = :shopId " +
            "AND a.type IN ('RECEIVED', 'RETURNED') AND a.entryAt >= :from AND a.entryAt < :to")
    BigDecimal netCashBetween(@Param("shopId") String shopId, @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);
}
