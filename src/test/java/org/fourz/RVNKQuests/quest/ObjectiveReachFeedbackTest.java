package org.fourz.RVNKQuests.quest;

import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginManager;
import org.fourz.RVNKQuests.RVNKQuests;
import org.fourz.RVNKQuests.config.ConfigManager;
import org.fourz.RVNKQuests.data.QuestYamlRepository;
import org.fourz.RVNKQuests.data.dto.QuestDTO;
import org.fourz.RVNKQuests.data.dto.QuestProgressDTO;
import org.fourz.RVNKQuests.data.dto.RewardDTO;
import org.fourz.RVNKQuests.factory.QuestComponentFactory;
import org.fourz.RVNKQuests.service.IJournalService;
import org.fourz.RVNKQuests.service.INotificationService;
import org.fourz.RVNKQuests.service.IQuestProgressService;
import org.fourz.RVNKQuests.service.IRewardService;
import org.fourz.RVNKQuests.waypoint.Waypoint;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * The actionbar beat lines (#2440) on a real {@link DataDrivenQuest} and the real write chain, driven
 * by the shipped Dev QA quest {@code quests/qa_undercroft.yml}.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("Objective reach and on_advance actionbar lines (#2440)")
class ObjectiveReachFeedbackTest {

    private static final String QUEST_ID = "qa_undercroft";

    @Mock private RVNKQuests plugin;
    @Mock private IQuestProgressService progressService;
    @Mock private IJournalService journalService;
    @Mock private INotificationService notifService;
    @Mock private QuestManager questManager;
    @Mock private ConfigManager configManager;
    @Mock private IRewardService rewardService;
    @Mock private Server server;
    @Mock private Player player;
    @Mock private PluginManager pluginManager;
    @Mock private org.bukkit.configuration.file.FileConfiguration config;
    @Mock private org.bukkit.scheduler.BukkitScheduler scheduler;

    @TempDir Path dataFolder;

    private UUID playerId;
    private final Map<String, QuestState> store = new ConcurrentHashMap<>();
    private final List<String> sent = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        playerId = UUID.randomUUID();
        store.clear();
        sent.clear();

        when(plugin.getQuestProgressService()).thenReturn(progressService);
        when(plugin.getJournalService()).thenReturn(journalService);
        when(plugin.getNotificationService()).thenReturn(notifService);
        when(plugin.getQuestManager()).thenReturn(questManager);
        when(plugin.getConfigManager()).thenReturn(configManager);
        when(plugin.getRewardService()).thenReturn(rewardService);
        when(plugin.getOnceRewardStore()).thenReturn(null);
        when(plugin.getServer()).thenReturn(server);
        when(plugin.getDataFolder()).thenReturn(dataFolder.toFile());
        when(plugin.getAdvanceActionbar()).thenReturn(
            new AdvanceActionbar((p, text) -> sent.add(text), System::currentTimeMillis));
        when(configManager.getConfig()).thenReturn(config);
        when(journalService.isAvailable()).thenReturn(false);
        when(server.getPlayer(playerId)).thenReturn(player);
        when(server.getPluginManager()).thenReturn(pluginManager);
        when(server.getScheduler()).thenReturn(scheduler);
        when(scheduler.runTask(any(org.bukkit.plugin.Plugin.class), any(Runnable.class)))
            .thenAnswer(inv -> { inv.getArgument(1, Runnable.class).run(); return null; });
        when(player.getUniqueId()).thenReturn(playerId);
        when(player.getName()).thenReturn("Shad0melt");

        Field serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        serverField.set(null, server);

        when(progressService.getQuestState(eq(playerId), anyString()))
            .thenAnswer(inv -> CompletableFuture.completedFuture(
                store.getOrDefault(inv.getArgument(1, String.class), QuestState.NOT_STARTED)));
        when(progressService.updateQuestState(eq(playerId), anyString(), any(QuestState.class)))
            .thenAnswer(inv -> {
                String id = inv.getArgument(1, String.class);
                QuestState s = inv.getArgument(2, QuestState.class);
                store.put(id, s);
                return CompletableFuture.completedFuture(new QuestProgressDTO(playerId, id, s, null, null, null, null));
            });
        when(rewardService.deliverRewards(eq(playerId), eq(QUEST_ID), anyList(), anyBoolean()))
            .thenAnswer(inv -> {
                List<RewardDTO> list = inv.getArgument(2);
                return CompletableFuture.completedFuture(new IRewardService.BatchRewardResult(list.size(), list.size(), 0,
                    list.stream().map(r -> IRewardService.RewardDeliveryResult.success(r, "ok")).toList(), false));
            });
    }

    private QuestDTO shipped() throws Exception {
        Path questsDir = Files.createDirectories(dataFolder.resolve("quests"));
        Files.copy(Path.of("quests", QUEST_ID + ".yml"), questsDir.resolve(QUEST_ID + ".yml"));
        return new QuestYamlRepository(plugin).findById(QUEST_ID).join().orElseThrow();
    }

    /** The shipped quest with its metadata.notify replaced. */
    @SuppressWarnings("unchecked")
    private DataDrivenQuest withNotify(Map<String, Object> notify) throws Exception {
        QuestDTO def = shipped();
        Map<String, Object> metadata = new HashMap<>(def.metadata());
        metadata.put("notify", notify);
        return new DataDrivenQuest(plugin, new QuestDTO(def.questId(), def.name(), def.description(), null,
            false, 0, null, def.rewards(), null, null, metadata));
    }

    private boolean fire(DataDrivenQuest quest, String componentId, QuestState target) throws Exception {
        Consumer<UUID> hook = ComponentAdvance.both(quest.onAdvanceHook(componentId),
            quest.objectiveReachHook(componentId, target));
        return quest.tryAdvanceStateForPlayer(playerId, target, null, hook).get(5, TimeUnit.SECONDS);
    }

    private void awaitSent(int n) throws InterruptedException {
        long until = System.currentTimeMillis() + 2000;
        while (sent.size() < n && System.currentTimeMillis() < until) Thread.sleep(10);
    }

    // ==================== the shipped QA quest ====================

    @Test
    @DisplayName("qa_undercroft loads cleanly: valid components, states, waypoints on every step")
    void qaQuestLoads() throws Exception {
        QuestDTO def = shipped();
        DataDrivenQuest quest = new DataDrivenQuest(plugin, def);
        assertTrue(quest.getEngineKeyProblems().isEmpty(), quest.getEngineKeyProblems().toString());
        assertTrue(quest.validateStateNames().isEmpty(), quest.validateStateNames().toString());

        QuestComponentFactory factory = new QuestComponentFactory(plugin, quest);
        Map<?, ?> components = (Map<?, ?>) def.metadata().get("components");
        assertEquals(4, components.size());
        for (Map.Entry<?, ?> e : components.entrySet()) {
            @SuppressWarnings("unchecked")
            Map<String, Object> c = (Map<String, Object>) e.getValue();
            assertNull(factory.validateComponentConfig(String.valueOf(e.getKey()), c), "component " + e.getKey());
        }
        for (QuestState s : List.of(QuestState.NOT_STARTED, QuestState.TRIGGER_FOUND, QuestState.QUEST_ACTIVE,
                QuestState.OBJECTIVE_FOUND)) {
            assertEquals(1, factory.createListenersForState(s, def).size(), "one listener in " + s);
            assertEquals(1, quest.getActiveWaypoints(s).size(), "a waypoint in " + s);
        }
        Waypoint chamber = quest.getActiveWaypoints(QuestState.QUEST_ACTIVE).get(0);
        assertEquals("The boss chamber", chamber.label());
        assertEquals("wasteland_qi", chamber.world());
        assertEquals(-52, chamber.y());
        assertEquals("The undercroft well", quest.getActiveWaypoints(QuestState.TRIGGER_FOUND).get(0).label());
        assertTrue(def.description().contains("Dev QA only"));
    }

    // ==================== reach line ====================

    @Test
    @DisplayName("a committed REACH beat sends '✓ Reached: <waypoint label>'")
    void reachLine() throws Exception {
        DataDrivenQuest quest = new DataDrivenQuest(plugin, shipped());
        store.put(QUEST_ID, QuestState.TRIGGER_FOUND);
        assertTrue(fire(quest, "obj_well_head", QuestState.QUEST_ACTIVE));
        awaitSent(1);
        assertEquals(List.of("§a✓ Reached: §fThe undercroft well"), sent);
    }

    @Test
    @DisplayName("a refused advance sends nothing")
    void refusedSendsNothing() throws Exception {
        DataDrivenQuest quest = new DataDrivenQuest(plugin, shipped());
        store.put(QUEST_ID, QuestState.OBJECTIVE_FOUND); // already past this beat: the monotonic guard refuses
        assertFalse(fire(quest, "obj_well_head", QuestState.QUEST_ACTIVE));
        Thread.sleep(200);
        assertTrue(sent.isEmpty(), sent.toString());
    }

    @Test
    @DisplayName("start and completion beats have no reach line (their popups cover them)")
    void startAndEndAreSilent() throws Exception {
        DataDrivenQuest quest = new DataDrivenQuest(plugin, shipped());
        assertNull(quest.objectiveReachHook("trig_spawn", QuestState.TRIGGER_FOUND));
        assertNull(quest.objectiveReachHook("kill_cinder", QuestState.COMPLETED));
        assertNotNull(quest.objectiveReachHook("OBJ_BOSS_ROOM", QuestState.OBJECTIVE_FOUND), "ids match in any case");
        assertNull(quest.objectiveReachHook("no_such", QuestState.OBJECTIVE_FOUND));
    }

    @Test
    @DisplayName("notify.objective_reach false: no reach line")
    void reachOff() throws Exception {
        DataDrivenQuest quest = withNotify(Map.of("objective_reach", false));
        assertNull(quest.objectiveReachHook("obj_well_head", QuestState.QUEST_ACTIVE));
    }

    // ==================== reward line, and both on one advance ====================

    @Test
    @DisplayName("reach + on_advance on one beat: the reward line carries the reach text too")
    void reachAndRewardsCombine() throws Exception {
        DataDrivenQuest quest = new DataDrivenQuest(plugin, shipped());
        store.put(QUEST_ID, QuestState.QUEST_ACTIVE);
        assertTrue(fire(quest, "obj_boss_room", QuestState.OBJECTIVE_FOUND));
        awaitSent(2);
        assertEquals(2, sent.size(), sent.toString());
        assertEquals("§a✓ Reached: §fThe boss chamber §8· §6+10 XP", sent.get(sent.size() - 1),
            "the last line on screen shows both");
    }

    @Test
    @DisplayName("notify.advance_rewards false: rewards still delivered, no reward line")
    void rewardsOff() throws Exception {
        DataDrivenQuest quest = withNotify(Map.of("advance_rewards", false));
        store.put(QUEST_ID, QuestState.QUEST_ACTIVE);
        assertTrue(fire(quest, "obj_boss_room", QuestState.OBJECTIVE_FOUND));
        verify(rewardService, timeout(2000)).deliverRewards(eq(playerId), eq(QUEST_ID), anyList(), eq(true));
        Thread.sleep(200);
        assertEquals(List.of("§a✓ Reached: §fThe boss chamber"), sent);
    }

    @Test
    @DisplayName("both keys false (the Worldforge setting): silent beat, rewards still delivered")
    void bothOff() throws Exception {
        DataDrivenQuest quest = withNotify(Map.of("objective_reach", false, "advance_rewards", false));
        store.put(QUEST_ID, QuestState.QUEST_ACTIVE);
        assertTrue(fire(quest, "obj_boss_room", QuestState.OBJECTIVE_FOUND));
        verify(rewardService, timeout(2000)).deliverRewards(eq(playerId), eq(QUEST_ID), anyList(), eq(true));
        Thread.sleep(200);
        assertTrue(sent.isEmpty(), sent.toString());
    }

    @Test
    @DisplayName("the shipped Worldforge quests set both new keys false")
    void worldforgeQuestsSilent() throws Exception {
        for (String id : List.of("tfah_worldforge_aether", "tfah_worldforge_cavern", "tfah_worldforge_ledger",
                "tfah_worldforge_ruins")) {
            Path questsDir = Files.createDirectories(dataFolder.resolve("quests"));
            Files.copy(Path.of("quests", id + ".yml"), questsDir.resolve(id + ".yml"));
            QuestDTO def = new QuestYamlRepository(plugin).findById(id).join().orElseThrow();
            QuestNotifyPolicy policy = QuestNotifyPolicy.fromMetadata(def.metadata());
            assertFalse(policy.objectiveReach(), id);
            assertFalse(policy.advanceRewards(), id);
            assertTrue(QuestNotifyPolicy.problems(def.metadata()).isEmpty(), id);
        }
    }
}
