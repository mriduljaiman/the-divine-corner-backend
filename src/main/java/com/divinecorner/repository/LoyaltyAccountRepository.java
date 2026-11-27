package com.divinecorner.repository;

import com.divinecorner.entity.LoyaltyAccount;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface LoyaltyAccountRepository extends JpaRepository<LoyaltyAccount, UUID> {

    Optional<LoyaltyAccount> findByShopIdAndCustomerPhone(String shopId, String customerPhone);

    long countByShopId(String shopId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from LoyaltyAccount a where a.shopId = :shopId and a.customerPhone = :phone")
    Optional<LoyaltyAccount> lockByShopIdAndCustomerPhone(@Param("shopId") String shopId, @Param("phone") String phone);

    @Query("select a from LoyaltyAccount a where a.shopId = :shopId and (:q is null or a.customerPhone like concat('%', :q, '%') " +
            "or lower(a.customerName) like lower(concat('%', :q, '%')))")
    Page<LoyaltyAccount> search(@Param("shopId") String shopId, @Param("q") String q, Pageable pageable);

    @Query("select coalesce(sum(a.balance), 0) from LoyaltyAccount a where a.shopId = :shopId and a.balance > 0")
    Long outstandingPoints(@Param("shopId") String shopId);
}
