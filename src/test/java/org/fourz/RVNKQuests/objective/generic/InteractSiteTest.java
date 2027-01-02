package org.fourz.RVNKQuests.objective.generic;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerInteractEvent;
import org.fourz.RVNKQuests.RVNKQuests;
import org.fourz.RVNKQuests.party.PartyBeatContext;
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

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * INTERACT honours x, y, z and radius (#2903). Before, the objective read block_type, item_type and
 * world only, so {@code twinkies_archea_mark} completed on a click on any sign in alphac.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("INTERACT place gate (#2903)")
class InteractSiteTest {

    /** The sign of twinkies_archea_mark. */
    private static final int X = 1503;
    private static final int Y = 89;
    private static final int Z = 2213;

    @Mock private RVNKQuests plugin;
    @Mock private DataDrivenQuest quest;
    @Mock private World alphac;

    private UUID playerId;
    private Player player;

    @BeforeEach
    void setUp() {
        playerId = UUID.randomUUID();
        player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(playerId);
        when(player.getName()).thenReturn("Tester");
        when(player.getWorld()).thenReturn(alphac);
        when(player.getLocation()).thenReturn(new Location(alphac, X, Y, Z));
        when(alphac.getName()).thenReturn("alphac");
        when(quest.getId()).thenReturn("twinkies_archea_mark");
        when(quest.getStateForPlayer(any(Player.class))).thenReturn(QuestState.QUEST_ACTIVE);
        when(quest.tryAdvanceStateForPlayer(any(UUID.class), any(QuestState.class), any(PartyBeatContext.class)))
            .thenReturn(CompletableFuture.completedFuture(true));
    }

    private static Map<String, Object> config(boolean sited) {
        Map<String, Object> c = new HashMap<>();
        c.put("objective_type", "INTERACT");
        c.put("block_type", "OAK_SIGN");
        c.put("world", "alphac");
        c.put("advance_state", "COMPLETED");
        if (sited) {
            c.put("x", X);
            c.put("y", Y);
            c.put("z", Z);
        }
        return c;
    }

    private PlayerInteractEvent click(int x, int y, int z) {
        Block block = mock(Block.class);
        when(block.getType()).thenReturn(Material.OAK_SIGN);
        when(block.getX()).thenReturn(x);
        when(block.getY()).thenReturn(y);
        when(block.getZ()).thenReturn(z);
        PlayerInteractEvent event = mock(PlayerInteractEvent.class);
        when(event.getPlayer()).thenReturn(player);
        when(event.getClickedBlock()).thenReturn(block);
        return event;
    }

    private void assertAdvanced() {
        verify(quest).tryAdvanceStateForPlayer(eq(playerId), eq(QuestState.COMPLETED), any(PartyBeatContext.class));
    }

    private void assertNotAdvanced() {
        verify(quest, never()).tryAdvanceStateForPlayer(any(UUID.class), any(QuestState.class),
            any(PartyBeatContext.class));
    }

    @Test
    void aClickAtThePlaceAdvances() {
        new GenericInteractObjective(plugin, quest, config(true)).onPlayerInteract(click(X, Y, Z));
        assertAdvanced();
    }

    @Test
    void aClickOnTheSameBlockTypeFiftyBlocksAwayDoesNothing() {
        new GenericInteractObjective(plugin, quest, config(true)).onPlayerInteract(click(X + 50, Y, Z));
        assertNotAdvanced();
    }

    @Test
    void theDefaultRadiusIsThreeBlocks() {
        GenericInteractObjective objective = new GenericInteractObjective(plugin, quest, config(true));
        objective.onPlayerInteract(click(X + 4, Y, Z));
        assertNotAdvanced();
        objective.onPlayerInteract(click(X + 3, Y, Z));
        assertAdvanced();
    }

    @Test
    void aSetRadiusIsUsed() {
        Map<String, Object> c = config(true);
        c.put("radius", 60);
        new GenericInteractObjective(plugin, quest, c).onPlayerInteract(click(X + 50, Y, Z));
        assertAdvanced();
    }

    @Test
    void withoutCoordinatesAnyMatchingBlockInTheWorldCounts() {
        new GenericInteractObjective(plugin, quest, config(false)).onPlayerInteract(click(X + 5000, Y, Z));
        assertAdvanced();
    }

    @Test
    void aPartialCoordinateIsNotAPlace() {
        Map<String, Object> c = config(false);
        c.put("x", X);
        new GenericInteractObjective(plugin, quest, c).onPlayerInteract(click(X + 5000, Y, Z));
        assertAdvanced();
    }
}
