package org.fourz.RVNKQuests.service.reward;

import org.fourz.RVNKQuests.data.dto.RewardDTO;
import org.fourz.RVNKQuests.data.dto.RewardType;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** REGION_FLAG parsing (#2703): "clear" removes the flag, ids go lower-case. */
class RegionFlagSpecTest {

    private static RewardDTO reward(String value, String flagValue) {
        return RewardDTO.builder().rewardId("r").type(RewardType.REGION_FLAG).value(value)
                .metadata(Map.of("world", "world", "flag", "mob-spawning", "flag_value", flagValue)).build();
    }

    @Test
    void parsesAValue() {
        RegionFlagRewardProcessor.Spec s = RegionFlagRewardProcessor.parse(reward("Lanternfall_Gate", "deny"));
        assertTrue(s.ok());
        assertEquals("lanternfall_gate", s.region());
        assertEquals("mob-spawning", s.flag());
        assertEquals("deny", s.writeValue());
    }

    @Test
    void clearWritesNull() {
        RegionFlagRewardProcessor.Spec s = RegionFlagRewardProcessor.parse(reward("gate", "CLEAR"));
        assertTrue(s.ok());
        assertNull(s.writeValue());
    }
}
