package com.divinecorner.repository;

import com.divinecorner.entity.LoyaltyGift;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface LoyaltyGiftRepository extends JpaRepository<LoyaltyGift, UUID> {

    List<LoyaltyGift> findByShopIdOrderByPointsCostAscNameAsc(String shopId);
}
