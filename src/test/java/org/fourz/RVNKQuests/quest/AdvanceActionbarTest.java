package org.fourz.RVNKQuests.quest;

import org.bukkit.entity.Player;
import org.fourz.RVNKQuests.data.dto.RewardDTO;
import org.fourz.RVNKQuests.data.dto.RewardType;
import org.fourz.RVNKQuests.service.IRewardService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Actionbar feedback for a committed beat (#2440): the reach line, the reward summary, and the rule
 * that the two lines of one advance never hide each other.
 */
@DisplayName("Advance actionbar (#2440)")
class AdvanceActionbarTest {

    private final List<String> sent = new ArrayList<>();
    private long now;
    private AdvanceActionbar bar;
    private Player player;

    @BeforeEach
    void setUp() {
        sent.clear();
        now = 1_000_000L;
        bar = new AdvanceActionbar((p, text) -> sent.add(text), () -> now);
        player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
    }

    private static RewardDTO reward(String id, RewardType type, String value, int amount, String description) {
        return new RewardDTO(id, type, value, amount, description, null);
    }

    // ==================== reach label ====================

    @Test
    @DisplayName("reach label: waypoint label, else description, else a readable id")
    void reachLabelFallback() {
        assertEquals("The boss chamber", AdvanceActionbar.reachLabel("The boss chamber", "Climb down", "obj_boss"));
        assertEquals("Climb down", AdvanceActionbar.reachLabel(null, "Climb down", "obj_boss"));
        assertEquals("Climb down", AdvanceActionbar.reachLabel("  ", "Climb down", "obj_boss"));
        assertEquals("Well head", AdvanceActionbar.reachLabel(null, null, "obj_well_head"));
        assertEquals("Spawn gate", AdvanceActionbar.reachLabel(null, "", "trig_spawn_gate"));
        assertEquals("Reach skylands", AdvanceActionbar.reachLabel(null, null, "reach_skylands"));
        assertEquals("Objective", AdvanceActionbar.reachLabel(null, null, null));
        assertEquals("§a✓ Reached: §fThe undercroft well", AdvanceActionbar.reachLine("The undercroft well"));
    }

    // ==================== reward summary ====================

    @Test
    @DisplayName("reward summary: XP, a described reward, items, coins")
    void rewardSummary() {
        assertEquals("+10 XP, 1 hook", AdvanceActionbar.rewardSummary(List.of(
            reward("a_xp", RewardType.EXPERIENCE, "points", 10, null),
            reward("b_hook", RewardType.COMMAND, "scoreboard players add %player% hook 1", 1, "hook"))));
        assertEquals("3 diamond", AdvanceActionbar.rewardSummary(List.of(
            reward("a", RewardType.ITEM, "DIAMOND", 3, null))));
        assertEquals("1 diamond", AdvanceActionbar.rewardSummary(List.of(
            reward("a", RewardType.ITEM, "minecraft:diamond", 1, null))));
        assertEquals("+50 coins", AdvanceActionbar.rewardSummary(List.of(
            reward("a", RewardType.CURRENCY, null, 50, null))));
        assertEquals("1 The Wayfarer's Guide", AdvanceActionbar.rewardSummary(List.of(
            reward("a", RewardType.LORE_ITEM, "The Wayfarer's Guide", 1, null))));
    }

    @Test
    @DisplayName("reward summary: an undescribed reward is counted; none described is 'Reward received'")
    void rewardSummaryFallback() {
        RewardDTO cmd = reward("k", RewardType.COMMAND, "lore item give %player% Key", 1, null);
        assertEquals(AdvanceActionbar.FALLBACK_REWARD, AdvanceActionbar.rewardSummary(List.of(cmd)));
        assertEquals("+10 XP, +1 reward", AdvanceActionbar.rewardSummary(List.of(
            reward("a", RewardType.EXPERIENCE, null, 10, null), cmd)));
        assertEquals("+1 XP, +2 XP, +3 XP, +2 rewards", AdvanceActionbar.rewardSummary(List.of(
            reward("a", RewardType.EXPERIENCE, null, 1, null), reward("b", RewardType.EXPERIENCE, null, 2, null),
            reward("c", RewardType.EXPERIENCE, null, 3, null), reward("d", RewardType.EXPERIENCE, null, 4, null),
            cmd)), "at most three named parts; the rest counted");
        assertNull(AdvanceActionbar.rewardSummary(List.of()), "nothing delivered: send nothing");
        assertNull(AdvanceActionbar.rewardSummary(null));
    }

    @Test
    @DisplayName("reward summary strips colour codes and caps a long description")
    void rewardSummaryCleansText() {
        assertEquals("1 Key", AdvanceActionbar.rewardSummary(List.of(
            reward("a", RewardType.COMMAND, "x", 1, "&6Key"))));
        String s = AdvanceActionbar.rewardSummary(List.of(
            reward("a", RewardType.COMMAND, "x", 1, "A very long description of a reward that goes on")));
        assertTrue(s.length() <= 2 + 24, s);
        assertTrue(s.endsWith("…"), s);
    }

    @Test
    @DisplayName("delivered rewards: successful results, else the attempted list when all counted")
    void deliveredRewards() {
        RewardDTO xp = reward("a", RewardType.EXPERIENCE, null, 10, null);
        RewardDTO item = reward("b", RewardType.ITEM, "DIAMOND", 1, null);
        IRewardService.BatchRewardResult partial = new IRewardService.BatchRewardResult(2, 1, 1, List.of(
            IRewardService.RewardDeliveryResult.success(xp, "ok"),
            IRewardService.RewardDeliveryResult.failure(item, "full", "INVENTORY_FULL")), false);
        assertEquals(List.of(xp), DataDrivenQuest.deliveredRewards(partial, List.of(xp, item)));

        IRewardService.BatchRewardResult unlisted = new IRewardService.BatchRewardResult(2, 2, 0, List.of(), false);
        assertEquals(List.of(xp, item), DataDrivenQuest.deliveredRewards(unlisted, List.of(xp, item)));

        IRewardService.BatchRewardResult none = new IRewardService.BatchRewardResult(1, 0, 1, List.of(), false);
        assertTrue(DataDrivenQuest.deliveredRewards(none, List.of(xp)).isEmpty(), "nothing delivered, nothing said");
    }

    // ==================== no overwrite ====================

    @Test
    @DisplayName("reach then rewards on one advance: the second line carries both")
    void combinesReachThenRewards() {
        bar.reached(player, "q/obj_boss", "The boss chamber");
        now += 150;
        bar.rewarded(player, "q/obj_boss", "+10 XP");
        assertEquals(List.of("§a✓ Reached: §fThe boss chamber",
            "§a✓ Reached: §fThe boss chamber §8· §6+10 XP"), sent);
    }

    @Test
    @DisplayName("rewards then reach (either order): the second line carries both")
    void combinesRewardsThenReach() {
        bar.rewarded(player, "q/obj_boss", "+10 XP");
        bar.reached(player, "q/obj_boss", "The boss chamber");
        assertEquals("§a✓ Reached: §fThe boss chamber §8· §6+10 XP", sent.get(1));
    }

    @Test
    @DisplayName("another component, or after the window: no stale part is carried over")
    void noStaleCombination() {
        bar.reached(player, "q/obj_well", "The undercroft well");
        bar.rewarded(player, "q/obj_boss", "+10 XP");
        assertEquals("§6+10 XP", sent.get(1), "a different beat starts a new line");

        bar.reached(player, "q/obj_boss", "The boss chamber");
        now += AdvanceActionbar.COMBINE_WINDOW_MILLIS + 1;
        bar.rewarded(player, "q/obj_boss", "+5 XP");
        assertEquals("§6+5 XP", sent.get(3), "outside the window the old reach line is gone from the screen");
    }

    @Test
    @DisplayName("party members each get their own line")
    void perPlayer() {
        Player member = mock(Player.class);
        when(member.getUniqueId()).thenReturn(UUID.randomUUID());
        bar.reached(player, "q/obj_boss", "The boss chamber");
        bar.rewarded(member, "q/obj_boss", "+10 XP");
        assertEquals(List.of("§a✓ Reached: §fThe boss chamber", "§6+10 XP"), sent);
    }

    @Test
    @DisplayName("an offline player (null) or a blank text sends nothing")
    void nothingForNull() {
        bar.reached(null, "q/x", "Label");
        bar.rewarded(player, "q/x", " ");
        assertTrue(sent.isEmpty());
    }

    // ==================== which beats speak ====================

    private static Map<String, Object> config(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(String.valueOf(kv[i]), kv[i + 1]);
        return m;
    }

    @Test
    @DisplayName("a reach beat: mid-quest, not the completion, and a place (REACH, LOCATION_PROXIMITY or waypoint)")
    void reachBeatRule() {
        Map<String, Object> reach = config("objective_type", "REACH");
        assertTrue(DataDrivenQuest.isReachBeat(reach, false, false, QuestState.OBJECTIVE_FOUND));
        assertTrue(DataDrivenQuest.isReachBeat(reach, false, false, QuestState.QUEST_ACTIVE));
        assertFalse(DataDrivenQuest.isReachBeat(reach, false, false, QuestState.COMPLETED), "completion popup covers it");
        assertFalse(DataDrivenQuest.isReachBeat(reach, false, true, QuestState.TRIGGER_FOUND), "start popup covers it");
        assertTrue(DataDrivenQuest.isReachBeat(config("type", "LOCATION_PROXIMITY"), false, false,
            QuestState.QUEST_ACTIVE));
        Map<String, Object> kill = config("objective_type", "KILL");
        assertFalse(DataDrivenQuest.isReachBeat(kill, false, false, QuestState.OBJECTIVE_FOUND), "not a place");
        assertTrue(DataDrivenQuest.isReachBeat(kill, true, false, QuestState.OBJECTIVE_FOUND), "a waypoint makes it one");
        assertFalse(DataDrivenQuest.isReachBeat(null, true, false, QuestState.OBJECTIVE_FOUND));
    }
}
