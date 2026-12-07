package com.example.moneybook.ledger;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static com.example.moneybook.ledger.SettlementController.Mode.*;
import static org.junit.jupiter.api.Assertions.*;

class SettlementDivisionTest {
    @Test
    void equalSplitAssignsTheOddWonByMemberId() {
        var parts = List.of(part(50, 0), part(49, 0));
        assertEquals(Map.of(49L, 6_201L, 50L, 6_200L), SettlementController.divide(12_401, EQUAL, parts));
    }

    @Test
    void ratioAssignsTheRemainderToTheLargestFraction() {
        var parts = List.of(part(49, 1), part(50, 2));
        assertEquals(Map.of(49L, 3_334L, 50L, 6_667L), SettlementController.divide(10_001, RATIO, parts));
        assertThrows(IllegalArgumentException.class, () -> SettlementController.divide(10, RATIO,
            List.of(part(49, 0), part(50, 1))));
    }

    @Test
    void fixedAmountsMustMatchTheExpense() {
        var parts = List.of(part(49, 4_000), part(50, 6_001));
        assertEquals(Map.of(49L, 4_000L, 50L, 6_001L), SettlementController.divide(10_001, FIXED, parts));
        assertThrows(IllegalArgumentException.class, () -> SettlementController.divide(10_000, FIXED, parts));
    }

    @Test
    void ratioWeightsAndMultiplicationCanExceedLongRange() {
        var max = Long.MAX_VALUE;
        var parts = List.of(part(49, max), part(50, max));
        assertEquals(Map.of(49L, max / 2 + 1, 50L, max / 2), SettlementController.divide(max, RATIO, parts));
    }

    private static SettlementController.Part part(long member, long value) {
        return new SettlementController.Part(member, value);
    }
}
