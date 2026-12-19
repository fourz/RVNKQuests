package org.fourz.RVNKQuests.skystack;

import org.bukkit.entity.Player;
import org.fourz.RVNKQuests.RVNKQuests;
import org.fourz.RVNKQuests.data.dto.ObjectiveType;
import org.fourz.RVNKQuests.npc.NpcTestSupport;
import org.fourz.RVNKQuests.quest.DataDrivenQuest;
import org.fourz.RVNKQuests.quest.QuestState;
import org.fourz.RVNKQuests.skystack.SkyStackTraverseEvent.Direction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;

import static org.fourz.RVNKQuests.npc.NpcTestSupport.config;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** SKYSTACK_ASCEND / SKYSTACK_DESCEND objectives and the RVNKWorlds relay (#2704). */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("Sky-stack objectives (#2704)")
class SkyStackComponentsTest {

    private static final Executor DIRECT = Runnable::run;

    @Mock private RVNKQuests plugin;

    private Player player;
    private AtomicReference<QuestState> state;
    private DataDrivenQuest quest;

    @BeforeEach
    void setUp() {
        player = NpcTestSupport.player("Tester");
        state = new AtomicReference<>(QuestState.QUEST_ACTIVE);
        quest = NpcTestSupport.quest("qa2701_skystack", state, true);
    }

    private GenericSkyStackObjective objective(Direction d, Object... kv) {
        Map<String, Object> cfg = config("objective_type", d == Direction.ASCEND ? "SKYSTACK_ASCEND" : "SKYSTACK_DESCEND", kv);
        return new GenericSkyStackObjective(plugin, quest, cfg, d, DIRECT);
    }

    private SkyStackTraverseEvent move(Direction d, String stack, String from, String to) {
        return new SkyStackTraverseEvent(player, stack, from, to, d);
    }

    private void verifyAdvances(int times) {
        verify(quest, times(times)).tryAdvanceStateForPlayer(any(UUID.class), eq(QuestState.OBJECTIVE_FOUND), any());
    }

    @Test
    void typesExist() {
        assertEquals(ObjectiveType.SKYSTACK_ASCEND, ObjectiveType.valueOf("SKYSTACK_ASCEND"));
        assertEquals(ObjectiveType.SKYSTACK_DESCEND, ObjectiveType.valueOf("SKYSTACK_DESCEND"));
    }

    @Test
    @DisplayName("layer: a number is _sky_<n>, ground has no suffix, deep_<n> is _deep_<n>, else a world name")
    void layerMatching() {
        assertTrue(SkyStackLayers.matches(null, "hallow_sky_1"));
        assertTrue(SkyStackLayers.matches("1", "hallow_sky_1"));
        assertTrue(SkyStackLayers.matches("01", "hallow_sky_1"));
        assertFalse(SkyStackLayers.matches("1", "hallow_sky_11"));
        assertFalse(SkyStackLayers.matches("1", "hallow"));
        assertTrue(SkyStackLayers.matches("ground", "hallow"));
        assertFalse(SkyStackLayers.matches("ground", "hallow_sky_0"));
        assertFalse(SkyStackLayers.matches("ground", "hallow_deep_0"));
        assertTrue(SkyStackLayers.matches("deep_0", "hallow_deep_0"));
        assertTrue(SkyStackLayers.matches("deep1", "hallow_deep_1"));
        assertTrue(SkyStackLayers.matches("Hallow_Sky_2", "hallow_sky_2"));
        assertFalse(SkyStackLayers.matches("2", null));
        assertEquals("sky layer 2", SkyStackLayers.describe("2"));
        assertEquals("any layer", SkyStackLayers.describe(null));
        // A layer stored as quest metadata comes back from JSON as a double (Dev 2026-12-19, #2704)
        assertTrue(SkyStackLayers.matches("0.0", "shadowmere_sky_0"));
        assertTrue(SkyStackLayers.matches("2.0", "hallow_sky_2"));
        assertFalse(SkyStackLayers.matches("0.0", "shadowmere"));
        assertFalse(SkyStackLayers.matches("0.5", "shadowmere_sky_0"));
        assertEquals("sky layer 0", SkyStackLayers.describe("0.0"));
    }

    @Test
    void stackIsRequired() {
        assertThrows(IllegalArgumentException.class, () -> objective(Direction.ASCEND));
        assertThrows(IllegalArgumentException.class, () -> objective(Direction.ASCEND, "stack", " "));
    }

    @Test
    @DisplayName("an ascent in the stack advances; a descent, another stack or the wrong state does not")
    void ascendAdvances() {
        GenericSkyStackObjective o = objective(Direction.ASCEND, "stack", "Hallow");
        o.onTraverse(move(Direction.DESCEND, "hallow", "hallow_sky_1", "hallow_sky_0"));
        o.onTraverse(move(Direction.ASCEND, "journey", "journey", "journey_sky_0"));
        verifyAdvances(0);
        o.onTraverse(move(Direction.ASCEND, "hallow", "hallow", "hallow_sky_0"));
        verifyAdvances(1);
        assertEquals(QuestState.OBJECTIVE_FOUND, state.get());
        o.onTraverse(move(Direction.ASCEND, "hallow", "hallow_sky_0", "hallow_sky_1"));
        verifyAdvances(1);
    }

    @Test
    @DisplayName("layer limits the objective to the layer arrived in")
    void layerFilter() {
        GenericSkyStackObjective o = objective(Direction.ASCEND, "stack", "hallow", "layer", 1);
        o.onTraverse(move(Direction.ASCEND, "hallow", "hallow", "hallow_sky_0"));
        verifyAdvances(0);
        o.onTraverse(move(Direction.ASCEND, "hallow", "hallow_sky_0", "hallow_sky_1"));
        verifyAdvances(1);
    }

    @Test
    void descendToGround() {
        GenericSkyStackObjective o = objective(Direction.DESCEND, "stack", "hallow", "layer", "ground");
        o.onTraverse(move(Direction.DESCEND, "hallow", "hallow_sky_1", "hallow_sky_0"));
        verifyAdvances(0);
        o.onTraverse(move(Direction.DESCEND, "hallow", "hallow_sky_0", "hallow"));
        verifyAdvances(1);
    }

    // ── relay ────────────────────────────────────────────────────────────────

    /** Stand-ins for RVNKWorlds' WorldGroup and sky-stack events: same getter names. */
    public static final class FakeGroup {
        public String getName() { return "hallow"; }
    }

    public static final class FakeAscend {
        private final Player player;
        public FakeAscend(Player player) { this.player = player; }
        public Player getPlayer() { return player; }
        public FakeGroup getGroup() { return new FakeGroup(); }
        public String getFromWorld() { return "hallow"; }
        public String getToWorld() { return "hallow_sky_0"; }
    }

    @Test
    @DisplayName("the relay reads player, group name and worlds by getter name")
    void translateByGetters() throws Exception {
        SkyStackTraverseEvent e = SkyStackBridge.translate(new FakeAscend(player), Direction.ASCEND);
        assertNotNull(e);
        assertSame(player, e.getPlayer());
        assertEquals("hallow", e.getStack());
        assertEquals("hallow", e.getFromWorld());
        assertEquals("hallow_sky_0", e.getToWorld());
        assertEquals(Direction.ASCEND, e.getDirection());
        assertNull(SkyStackBridge.translate(new FakeAscend(null), Direction.ASCEND));
    }

    @Test
    void relayNamesTheRvnkWorldsEvents() {
        assertEquals("org.fourz.RVNKWorlds.event.skystack.PlayerSkyStackAscendEvent", SkyStackBridge.ASCEND_EVENT);
        assertEquals("org.fourz.RVNKWorlds.event.skystack.PlayerSkyStackDescentEvent", SkyStackBridge.DESCENT_EVENT);
    }
}
