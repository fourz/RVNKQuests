package org.fourz.RVNKQuests.objective.generic;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.fourz.RVNKQuests.RVNKQuests;
import org.fourz.RVNKQuests.data.dto.ObjectiveType;
import org.fourz.RVNKQuests.npc.NpcTestSupport;
import org.fourz.RVNKQuests.objective.generic.GenericActionObjective.Kind;
import org.fourz.RVNKQuests.quest.DataDrivenQuest;
import org.fourz.RVNKQuests.quest.QuestState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;

import static org.fourz.RVNKQuests.npc.NpcTestSupport.config;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** CRAFT, MINE, PLACE and USE_ITEM build real objectives and count to their amount (#1655). */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("Action objectives (#1655)")
class ActionObjectiveTest {

    private static final Executor DIRECT = Runnable::run;

    @Mock private RVNKQuests plugin;

    private Player player;
    private AtomicReference<QuestState> state;
    private DataDrivenQuest quest;

    @BeforeEach
    void setUp() {
        player = NpcTestSupport.player("Tester");
        state = new AtomicReference<>(QuestState.QUEST_ACTIVE);
        quest = NpcTestSupport.quest("qa2701_actions", state, true);
    }

    private GenericActionObjective objective(Kind kind, Object... kv) {
        Map<String, Object> cfg = config("objective_type", kind.name(), kv);
        return new GenericActionObjective(plugin, quest, cfg, kind, DIRECT);
    }

    private void verifyAdvances(int times) {
        verify(quest, times(times)).tryAdvanceStateForPlayer(any(UUID.class), eq(QuestState.OBJECTIVE_FOUND), any());
    }

    @Test
    @DisplayName("every action kind is an ObjectiveType")
    void kindsAreObjectiveTypes() {
        for (Kind k : Kind.values()) {
            assertEquals(k.name(), ObjectiveType.valueOf(k.name()).name());
        }
        assertEquals("item", Kind.CRAFT.materialKey());
        assertEquals("block", Kind.MINE.materialKey());
        assertEquals("block", Kind.PLACE.materialKey());
        assertEquals("item", Kind.USE_ITEM.materialKey());
    }

    @Test
    @DisplayName("material: one name, a list, a comma string, or the 'material' alias; omitted = any")
    void parsesMaterials() {
        assertEquals(Set.of(Material.OAK_LOG), objective(Kind.MINE, "block", "oak_log").getMaterials());
        assertEquals(Set.of(Material.OAK_LOG, Material.BIRCH_LOG),
                objective(Kind.MINE, "block", List.of("OAK_LOG", "minecraft:birch_log")).getMaterials());
        assertEquals(Set.of(Material.STONE, Material.DIRT),
                objective(Kind.PLACE, "block", "STONE, DIRT").getMaterials());
        assertEquals(Set.of(Material.BREAD), objective(Kind.CRAFT, "material", "BREAD").getMaterials());
        assertTrue(objective(Kind.PLACE).getMaterials().isEmpty());
        assertEquals(1, objective(Kind.PLACE).getAmount());
        assertEquals(5, objective(Kind.PLACE, "required_amount", 5).getAmount());
    }

    @Test
    @DisplayName("an unknown material, a zero amount or a bad 'use' fails construction")
    void rejectsBadConfig() {
        assertThrows(IllegalArgumentException.class, () -> objective(Kind.MINE, "block", "NOT_A_BLOCK"));
        assertThrows(IllegalArgumentException.class, () -> objective(Kind.MINE, "block", "STONE", "amount", 0));
        assertThrows(IllegalArgumentException.class, () -> objective(Kind.USE_ITEM, "use", "wave"));
        assertEquals(GenericActionObjective.Use.CONSUME, objective(Kind.USE_ITEM, "use", "consume").getUse());
        assertEquals(GenericActionObjective.Use.CLICK, objective(Kind.USE_ITEM).getUse());
    }

    @Test
    @DisplayName("counts the matching material up to the amount, then advances once")
    void countsToAmount() {
        GenericActionObjective o = objective(Kind.MINE, "block", "STONE", "amount", 3);
        assertEquals(-1, o.credit(player, Material.DIRT, "world", 1));
        assertEquals(1, o.credit(player, Material.STONE, "world", 1));
        assertEquals(2, o.credit(player, Material.STONE, "world", 1));
        verifyAdvances(0);
        assertEquals(3, o.credit(player, Material.STONE, "world", 1));
        verifyAdvances(1);
        assertEquals(QuestState.OBJECTIVE_FOUND, state.get());
        assertEquals(-1, o.credit(player, Material.STONE, "world", 1), "no count outside the state");
        verifyAdvances(1);
    }

    @Test
    void worldFilter() {
        GenericActionObjective o = objective(Kind.PLACE, "block", "TORCH", "world", "shadowrealm");
        assertEquals(-1, o.credit(player, Material.TORCH, "world", 1));
        assertEquals(-1, o.credit(player, Material.TORCH, null, 1));
        assertEquals(1, o.credit(player, Material.TORCH, "ShadowRealm", 1));
        verifyAdvances(1);
    }

    @Test
    @DisplayName("an action while out of the required state drops the partial count")
    void stateLossResetsCount() {
        GenericActionObjective o = objective(Kind.PLACE, "block", "TORCH", "amount", 3);
        o.credit(player, Material.TORCH, "world", 2);
        state.set(QuestState.NOT_STARTED);
        assertEquals(-1, o.credit(player, Material.TORCH, "world", 1));
        state.set(QuestState.QUEST_ACTIVE);
        assertEquals(1, o.credit(player, Material.TORCH, "world", 1));
    }

    @Test
    void requiresPath() {
        when(quest.getPathChoiceCached(player)).thenReturn("left");
        assertEquals(-1, objective(Kind.USE_ITEM, "item", "BELL", "requires_path", "right")
                .credit(player, Material.BELL, "world", 1));
        assertEquals(1, objective(Kind.USE_ITEM, "item", "BELL", "requires_path", "left")
                .credit(player, Material.BELL, "world", 1));
    }

    @Test
    void setsPathOnCompletion() {
        objective(Kind.CRAFT, "item", "BREAD", "sets_path", "baker").credit(player, Material.BREAD, "world", 1);
        verify(quest).setPathChoice(player, "baker");
    }

    @Test
    @DisplayName("a craft counts its result; a shift-click counts the scarcest ingredient's crafts")
    void craftedCount() {
        assertEquals(4, GenericActionObjective.craftedCount(4, false, new int[] {1}));
        assertEquals(12, GenericActionObjective.craftedCount(4, true, new int[] {3, 0, 0, 0}));
        assertEquals(2, GenericActionObjective.craftedCount(1, true, new int[] {5, 2, 7, 0, 0}));
        assertEquals(1, GenericActionObjective.craftedCount(1, true, new int[] {0, 0}));
        assertEquals(0, GenericActionObjective.craftedCount(0, true, new int[] {3}));
    }

    @Test
    @DisplayName("a craft of 4 planks completes an amount-4 CRAFT objective in one click")
    void craftCreditsTheResultAmount() {
        GenericActionObjective o = objective(Kind.CRAFT, "item", "OAK_PLANKS", "amount", 4);
        o.credit(player, Material.OAK_PLANKS, "world", GenericActionObjective.craftedCount(4, false, null));
        verifyAdvances(1);
    }
}
