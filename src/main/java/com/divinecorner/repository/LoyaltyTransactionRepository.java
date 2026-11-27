package com.divinecorner.repository;

import com.divinecorner.entity.LoyaltyTransaction;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface LoyaltyTransactionRepository extends JpaRepository<LoyaltyTransaction, UUID> {

    List<LoyaltyTransaction> findByShopIdAndCustomerPhoneOrderByCreatedAtDesc(String shopId, String customerPhone, Pageable pageable);
}
