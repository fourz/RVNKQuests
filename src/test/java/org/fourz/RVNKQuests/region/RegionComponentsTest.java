package org.fourz.RVNKQuests.region;

import org.bukkit.entity.Player;
import org.fourz.RVNKQuests.RVNKQuests;
import org.fourz.RVNKQuests.data.dto.ObjectiveType;
import org.fourz.RVNKQuests.data.dto.RewardDTO;
import org.fourz.RVNKQuests.data.dto.RewardType;
import org.fourz.RVNKQuests.data.dto.TriggerType;
import org.fourz.RVNKQuests.npc.NpcTestSupport;
import org.fourz.RVNKQuests.quest.DataDrivenQuest;
import org.fourz.RVNKQuests.quest.QuestState;
import org.fourz.RVNKQuests.service.IRewardService.RewardDeliveryResult;
import org.fourz.RVNKQuests.service.reward.RegionFlagRewardProcessor;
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
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.fourz.RVNKQuests.npc.NpcTestSupport.config;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** REGION_ENTER trigger/objective and REGION_FLAG reward (#2703). */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("Region components (#2703)")
class RegionComponentsTest {

    private static final Executor DIRECT = Runnable::run;
    private static final RegionBox GATE = new RegionBox(440, 60, 730, 460, 80, 750, false);

    @Mock private RVNKQuests plugin;

    private Player player;
    private AtomicReference<QuestState> state;
    private DataDrivenQuest quest;
    private AtomicLong now;
    private AtomicInteger lookups;

    @BeforeEach
    void setUp() {
        player = NpcTestSupport.player("Tester");
        state = new AtomicReference<>(QuestState.NOT_STARTED);
        quest = NpcTestSupport.quest("qa2701_region", state, true);
        now = new AtomicLong(1_000_000L);
        lookups = new AtomicInteger();
    }

    private RegionSource source(RegionBox box) {
        return (world, id) -> {
            lookups.incrementAndGet();
            return box == null ? RegionSource.Found.missing("region '" + id + "' is not defined in '" + world + "'")
                    : RegionSource.Found.of(box);
        };
    }

    private GenericRegionEnterComponent trigger(RegionSource source, Object... kv) {
        Map<String, Object> cfg = config("type", "REGION_ENTER", kv);
        cfg.putIfAbsent("region", "Lanternfall_Gate");
        cfg.putIfAbsent("world", "world");
        return new GenericRegionEnterComponent(plugin, quest, cfg, GenericRegionEnterComponent.Mode.TRIGGER,
                source, now::get, DIRECT);
    }

    private void verifyAdvances(int times, QuestState target) {
        verify(quest, times(times)).tryAdvanceStateForPlayer(any(UUID.class), eq(target), any());
    }

    @Test
    void typesExist() {
        assertEquals(TriggerType.REGION_ENTER, TriggerType.valueOf("REGION_ENTER"));
        assertEquals(ObjectiveType.REGION_ENTER, ObjectiveType.valueOf("REGION_ENTER"));
        assertEquals(RewardType.REGION_FLAG, RewardType.valueOf("REGION_FLAG"));
    }

    @Test
    void regionToolIsOnTheClasspath() {
        assertTrue(RegionApi.isPresent(), "built against RVNKCore 1.5.100-alpha+");
    }

    @Test
    @DisplayName("the box is inclusive on both corners and normalises swapped corners")
    void boxContains() {
        RegionBox b = new RegionBox(10, 70, 10, 0, 60, 0, false);
        assertEquals(0, b.minX());
        assertTrue(b.contains(0, 60, 0));
        assertTrue(b.contains(10, 70, 10));
        assertFalse(b.contains(11, 65, 5));
        assertFalse(b.contains(5, 59, 5));
    }

    @Test
    @DisplayName("the cache reads once per interval, and caches a missing region too")
    void cacheInterval() {
        RegionBoundsCache cache = new RegionBoundsCache(source(GATE), now::get, "world", "gate");
        assertEquals(GATE, cache.box());
        assertEquals(GATE, cache.box());
        assertEquals(1, lookups.get());
        now.addAndGet(RegionBoundsCache.TTL_MS);
        cache.box();
        assertEquals(2, lookups.get());

        RegionBoundsCache missing = new RegionBoundsCache(source(null), now::get, "world", "gate");
        assertNull(missing.box());
        assertNull(missing.box());
        assertEquals(3, lookups.get());
        assertTrue(missing.get().problem().contains("not defined"));
    }

    @Test
    void cacheTurnsAThrowingSourceIntoAProblem() {
        RegionBoundsCache cache = new RegionBoundsCache((w, id) -> { throw new IllegalStateException("x"); },
                now::get, "world", "gate");
        assertNull(cache.box());
        assertTrue(cache.get().problem().contains("IllegalStateException"));
    }

    @Test
    @DisplayName("region and world are required: construction fails, so component add rejects it")
    void requiresRegionAndWorld() {
        Map<String, Object> noRegion = config("type", "REGION_ENTER", "world", "world");
        assertThrows(IllegalArgumentException.class, () -> new GenericRegionEnterComponent(plugin, quest, noRegion,
                GenericRegionEnterComponent.Mode.TRIGGER, source(GATE), now::get, DIRECT));
        Map<String, Object> noWorld = config("type", "REGION_ENTER", "region", "gate");
        assertThrows(IllegalArgumentException.class, () -> new GenericRegionEnterComponent(plugin, quest, noWorld,
                GenericRegionEnterComponent.Mode.TRIGGER, source(GATE), now::get, DIRECT));
    }

    @Test
    void defaultsPerMode() {
        GenericRegionEnterComponent t = trigger(source(GATE));
        assertEquals("lanternfall_gate", t.getRegionId(), "WorldGuard ids are lower-case");
        assertEquals(QuestState.NOT_STARTED, t.getRequiredState());
        assertEquals(QuestState.TRIGGER_FOUND, t.getAdvanceState());

        Map<String, Object> cfg = config("objective_type", "REGION_ENTER", "region", "gate", "world", "world");
        GenericRegionEnterComponent o = new GenericRegionEnterComponent(plugin, quest, cfg,
                GenericRegionEnterComponent.Mode.OBJECTIVE, source(GATE), now::get, DIRECT);
        assertEquals(QuestState.QUEST_ACTIVE, o.getRequiredState());
        assertEquals(QuestState.OBJECTIVE_FOUND, o.getAdvanceState());
    }

    @Test
    @DisplayName("a step inside the region in the required state advances; outside does not")
    void insideAdvances() {
        GenericRegionEnterComponent t = trigger(source(GATE));
        assertFalse(t.onPosition(player, "world", 400, 68, 740, null));
        verifyAdvances(0, QuestState.TRIGGER_FOUND);
        assertTrue(t.onPosition(player, "world", 450, 68, 740, null));
        verifyAdvances(1, QuestState.TRIGGER_FOUND);
        assertEquals(QuestState.TRIGGER_FOUND, state.get());
    }

    @Test
    void wrongWorldOrStateDoesNotAdvance() {
        GenericRegionEnterComponent t = trigger(source(GATE));
        assertFalse(t.onPosition(player, "world_nether", 450, 68, 740, null));
        state.set(QuestState.QUEST_ACTIVE);
        assertFalse(t.onPosition(player, "world", 450, 68, 740, null));
        verifyAdvances(0, QuestState.TRIGGER_FOUND);
    }

    @Test
    @DisplayName("a refused advance re-arms after the interval, or at once after leaving the region")
    void refusedAdvanceRearms() {
        quest = NpcTestSupport.quest("qa2701_region", state, false);   // prerequisite gate refuses
        GenericRegionEnterComponent t = trigger(source(GATE));
        assertTrue(t.onPosition(player, "world", 450, 68, 740, null));
        assertFalse(t.onPosition(player, "world", 451, 68, 740, null), "no retry on every step");
        now.addAndGet(GenericRegionEnterComponent.REARM_MS);
        assertTrue(t.onPosition(player, "world", 452, 68, 740, null));
        assertFalse(t.onPosition(player, "world", 400, 68, 740, null));
        assertTrue(t.onPosition(player, "world", 450, 68, 740, null), "leaving re-arms at once");
    }

    @Test
    @DisplayName("a missing region leaves the component inert and warns once")
    void missingRegionWarnsOnce() {
        try (NpcTestSupport.WarningCapture warnings = new NpcTestSupport.WarningCapture()) {
            GenericRegionEnterComponent t = trigger(source(null));
            assertFalse(t.onPosition(player, "world", 450, 68, 740, null));
            now.addAndGet(RegionBoundsCache.TTL_MS);
            assertFalse(t.onPosition(player, "world", 450, 68, 740, null));
            long count = warnings.messages().stream().filter(m -> m.contains("is inert")).count();
            assertEquals(1, count, warnings.messages().toString());
        }
        verifyAdvances(0, QuestState.TRIGGER_FOUND);
    }

    // ── REGION_FLAG ──────────────────────────────────────────────────────────

    private static RewardDTO flag(String value, String... kv) {
        Map<String, String> meta = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) meta.put(kv[i], kv[i + 1]);
        return RewardDTO.builder().rewardId("r_flag").type(RewardType.REGION_FLAG).value(value).metadata(meta).build();
    }

    private static RewardDeliveryResult deliver(RewardDTO r) throws Exception {
        return new RegionFlagRewardProcessor().deliver(UUID.randomUUID(), r).get(2, TimeUnit.SECONDS);
    }

    @Test
    void flagRewardValidatesItsFields() throws Exception {
        assertEquals("EMPTY_REGION", deliver(flag(" ", "world", "world", "flag", "entry", "flag_value", "allow")).errorCode());
        assertEquals("NO_WORLD", deliver(flag("gate", "flag", "entry", "flag_value", "allow")).errorCode());
        assertEquals("NO_FLAG", deliver(flag("gate", "world", "world", "flag_value", "allow")).errorCode());
        assertEquals("NO_FLAG_VALUE", deliver(flag("gate", "world", "world", "flag", "entry")).errorCode());
    }

    @Test
    @DisplayName("without an RVNKCore region service the reward fails, it does not throw")
    void flagRewardWithoutProvider() throws Exception {
        RewardDeliveryResult r = deliver(flag("gate", "world", "world", "flag", "entry", "flag_value", "allow"));
        assertFalse(r.success());
        assertEquals("REGION_UNAVAILABLE", r.errorCode());
    }

    @Test
    void flagRewardDoesNotNeedThePlayerOnline() {
        RegionFlagRewardProcessor p = new RegionFlagRewardProcessor();
        assertFalse(p.requiresOnlinePlayer());
        assertTrue(p.isAvailable());
        assertEquals(RewardType.REGION_FLAG, p.getType());
    }
}
