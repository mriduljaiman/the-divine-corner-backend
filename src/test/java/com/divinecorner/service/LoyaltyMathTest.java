package com.divinecorner.service;

import com.divinecorner.entity.LoyaltySettings;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LoyaltyMathTest {

    private static LoyaltySettings rules(String percent, String pointsPerRupee) {
        return LoyaltySettings.builder().shopId("default").enabled(true)
                .earnPercent(new BigDecimal(percent)).pointsPerRupee(new BigDecimal(pointsPerRupee)).build();
    }

    @Test
    void earnsPercentOfBillInPoints() {
        // 2% of Rs 1000 = Rs 20; Rs 1 = 10 points -> 200 points
        assertEquals(200, LoyaltyService.pointsFor(new BigDecimal("1000.00"), rules("2", "10")));
        // 2% of Rs 75 = Rs 1.50 at Rs 1 = 1 point -> 1 point (rounded down)
        assertEquals(1, LoyaltyService.pointsFor(new BigDecimal("75.00"), rules("2", "1")));
    }

    @Test
    void earnsNothingWhenSwitchedOff() {
        // the program is off when no earning place is ticked
        LoyaltySettings off = rules("5", "1");
        off.setEarnOnPos(false);
        off.setEarnOnOnline(false);
        off.setEarnOnManual(false);
        assertEquals(0, LoyaltyService.pointsFor(new BigDecimal("500"), off));
    }

    @Test
    void pointsValueAndBillCap() {
        LoyaltySettings s = rules("2", "10");
        assertEquals(new BigDecimal("25.00"), LoyaltyService.valueOf(250, s));
        assertEquals(new BigDecimal("0.30"), LoyaltyService.valueOf(3, s));
        // a Rs 49.99 bill can take at most 499 points (= Rs 49.90)
        assertEquals(499, LoyaltyService.pointsCovering(new BigDecimal("49.99"), s));
    }
}
