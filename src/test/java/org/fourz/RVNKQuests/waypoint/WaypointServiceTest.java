package org.fourz.RVNKQuests.waypoint;

import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Player;
import org.fourz.RVNKQuests.RVNKQuests;
import org.fourz.RVNKQuests.data.repository.IPreferenceRepository;
import org.fourz.RVNKQuests.quest.DataDrivenQuest;
import org.fourz.RVNKQuests.quest.QuestState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * The waypoint service without a server (#2264): prefs load and save, the toggle, track/untrack,
 * auto-track on start, and the bar the tick task draws.
 */
@DisplayName("Waypoint service (#2264)")
class WaypointServiceTest {

    private RVNKQuests plugin;
    private Server server;
    private IPreferenceRepository prefs;
    private Player player;
    private World world;
    private BossBar bar;
    private DataDrivenQuest quest;
    private UUID id;
    private boolean storage;
    private final Map<String, DataDrivenQuest> quests = new HashMap<>();
    private WaypointService svc;

    private static final Waypoint DOOR = new Waypoint("obj_door", "sotw_sky_0", -421, 98, 19,
        "The gold door", WaypointStyle.BOSSBAR, false);

    @BeforeEach
    void setUp() {
        plugin = mock(RVNKQuests.class);
        server = mock(Server.class);
        prefs = mock(IPreferenceRepository.class);
        player = mock(Player.class);
        world = mock(World.class);
        bar = mock(BossBar.class);
        quest = mock(DataDrivenQuest.class);
        id = UUID.randomUUID();
        storage = true;

        when(plugin.getServer()).thenReturn(server);
        when(server.getPlayer(id)).thenReturn(player);
        when(server.createBossBar(anyString(), any(BarColor.class), any(BarStyle.class))).thenReturn(bar);
        when(player.getUniqueId()).thenReturn(id);
        when(player.getName()).thenReturn("Shad0melt");
        when(player.getWorld()).thenReturn(world);
        when(player.isOnline()).thenReturn(true);
        when(world.getName()).thenReturn("sotw_sky_0");
        standAt(-421, 98, 419, 180f); // 400 blocks south of the door, facing north (toward it)

        when(prefs.savePreference(any(), anyString(), anyString())).thenReturn(CompletableFuture.completedFuture(null));
        when(prefs.deletePreference(any(), anyString())).thenReturn(CompletableFuture.completedFuture(null));
        when(prefs.getAllPreferences(any())).thenReturn(CompletableFuture.completedFuture(Map.of()));

        when(quest.getId()).thenReturn("tfah_worldforge_aether");
        when(quest.getName()).thenReturn("The Lodestone Key");
        when(quest.hasWaypoints()).thenReturn(true);
        when(quest.isStateCached(player)).thenReturn(true);
        when(quest.getStateForPlayer(player)).thenReturn(QuestState.QUEST_ACTIVE);
        when(quest.getActiveWaypoints(QuestState.QUEST_ACTIVE)).thenReturn(List.of(DOOR));
        quests.clear();
        quests.put("tfah_worldforge_aether", quest);

        svc = new WaypointService(plugin, prefs, () -> storage, quests::get, Runnable::run);
    }

    private void standAt(double x, double y, double z, float yaw) {
        when(player.getLocation(any(Location.class))).thenAnswer(inv -> {
            Location l = inv.getArgument(0);
            l.setWorld(world);
            l.setX(x);
            l.setY(y);
            l.setZ(z);
            l.setYaw(yaw);
            return l;
        });
    }

    @Test
    @DisplayName("join loads the toggle and the tracked quest from the preference table")
    void loadsStoredPrefs() {
        when(prefs.getAllPreferences(id)).thenReturn(CompletableFuture.completedFuture(Map.of(
            WaypointPrefs.KEY_ENABLED, "false", WaypointPrefs.KEY_TRACKED, "tfah_worldforge_aether")));
        svc.load(id);
        assertFalse(svc.isEnabled(id));
        assertEquals("tfah_worldforge_aether", svc.getTracked(id));
        assertTrue(svc.tracker(id).loaded);
    }

    @Test
    @DisplayName("YAML fallback: defaults, no database call, nothing saved")
    void noStorage() {
        storage = false;
        svc.load(id);
        assertTrue(svc.isEnabled(id));
        assertNull(svc.getTracked(id));
        svc.setEnabled(id, false);
        svc.track(player, "tfah_worldforge_aether", false);
        verifyNoInteractions(prefs);
        assertFalse(svc.isPersistent());
    }

    @Test
    @DisplayName("prefs toggle: off saves false and removes the bar; tracking is kept")
    void toggle() {
        svc.load(id);
        svc.track(player, "tfah_worldforge_aether", false);
        svc.tick();
        verify(bar).addPlayer(player);

        svc.setEnabled(id, false);
        verify(prefs).savePreference(id, WaypointPrefs.KEY_ENABLED, "false");
        verify(bar).removeAll();
        assertEquals("tfah_worldforge_aether", svc.getTracked(id));
        assertFalse(svc.isEnabled(id));

        // While off, the tick draws nothing.
        clearInvocations(server);
        svc.tick();
        verify(server, never()).createBossBar(anyString(), any(BarColor.class), any(BarStyle.class));

        svc.setEnabled(id, true);
        verify(prefs).savePreference(id, WaypointPrefs.KEY_ENABLED, "true");
        svc.tick();
        verify(server).createBossBar(anyString(), any(BarColor.class), any(BarStyle.class));
    }

    @Test
    @DisplayName("track saves the quest; off deletes it and removes the bar")
    void trackAndUntrack() {
        svc.load(id);
        assertTrue(svc.track(player, "tfah_worldforge_aether", false));
        verify(prefs).savePreference(id, WaypointPrefs.KEY_TRACKED, "tfah_worldforge_aether");
        svc.tick();
        svc.untrack(id);
        verify(prefs).deletePreference(id, WaypointPrefs.KEY_TRACKED);
        verify(bar).removeAll();
        assertNull(svc.getTracked(id));
    }

    @Test
    @DisplayName("the bar: label, distance and arrow; progress from the start distance")
    void barTitleAndProgress() {
        svc.load(id);
        svc.track(player, "tfah_worldforge_aether", false);
        svc.tick();
        verify(server).createBossBar(eq(WaypointService.title("The gold door", 400, "↑")),
            eq(BarColor.YELLOW), eq(BarStyle.SOLID));
        verify(bar).setProgress(0.0);

        // Walk halfway, still facing north.
        standAt(-421, 98, 219, 180f);
        svc.tick();
        verify(bar).setTitle(WaypointService.title("The gold door", 200, "↑"));
        verify(bar).setProgress(0.5);

        // Turn to face east: the door (north) is now on the left.
        standAt(-421, 98, 219, -90f);
        svc.tick();
        verify(bar).setTitle(WaypointService.title("The gold door", 200, "←"));
    }

    @Test
    @DisplayName("another world: the bar names the target's world")
    void crossWorld() {
        when(world.getName()).thenReturn("sotw_city");
        svc.load(id);
        svc.track(player, "tfah_worldforge_aether", false);
        svc.tick();
        // No RVNKWorlds in a unit test: the world name is the display name.
        verify(server).createBossBar(eq(WaypointService.crossWorldTitle("The gold door", "sotw_sky_0")),
            eq(BarColor.YELLOW), eq(BarStyle.SOLID));
    }

    @Test
    @DisplayName("tracked quest completes: untracked and the bar removed")
    void completeUntracks() {
        svc.load(id);
        svc.track(player, "tfah_worldforge_aether", false);
        svc.tick();
        svc.onStateCommitted(id, "tfah_worldforge_aether", QuestState.OBJECTIVE_FOUND, QuestState.COMPLETED);
        assertNull(svc.getTracked(id));
        verify(bar).removeAll();
        verify(prefs).deletePreference(id, WaypointPrefs.KEY_TRACKED);
    }

    @Test
    @DisplayName("the tick sees a completed state even without the commit hook")
    void tickSeesCompletion() {
        svc.load(id);
        svc.track(player, "tfah_worldforge_aether", false);
        svc.tick();
        when(quest.getStateForPlayer(player)).thenReturn(QuestState.COMPLETED);
        svc.tick();
        assertNull(svc.getTracked(id));
        verify(bar).removeAll();
    }

    @Test
    @DisplayName("a state with no waypoint hides the bar but keeps tracking")
    void stateWithoutWaypoint() {
        svc.load(id);
        svc.track(player, "tfah_worldforge_aether", false);
        svc.tick();
        when(quest.getStateForPlayer(player)).thenReturn(QuestState.OBJECTIVE_FOUND);
        when(quest.getActiveWaypoints(QuestState.OBJECTIVE_FOUND)).thenReturn(List.of());
        svc.tick();
        verify(bar).removeAll();
        assertEquals("tfah_worldforge_aether", svc.getTracked(id));
    }

    @Test
    @DisplayName("an uncached state: the tick asks for a load and draws nothing")
    void uncachedState() {
        when(quest.isStateCached(player)).thenReturn(false);
        svc.load(id);
        svc.track(player, "tfah_worldforge_aether", false);
        svc.tick();
        svc.tick(); // throttled: one request
        verify(quest, times(1)).getStateForPlayer(player);
        verify(server, never()).createBossBar(anyString(), any(BarColor.class), any(BarStyle.class));
    }

    @Test
    @DisplayName("starting a quest with waypoints auto-tracks it only when nothing is tracked")
    void autoTrack() {
        svc.load(id);
        svc.onStateCommitted(id, "tfah_worldforge_aether", QuestState.NOT_STARTED, QuestState.QUEST_ACTIVE);
        assertEquals("tfah_worldforge_aether", svc.getTracked(id));
        verify(player).sendMessage(contains("Tracking"));

        DataDrivenQuest other = mock(DataDrivenQuest.class);
        when(other.hasWaypoints()).thenReturn(true);
        quests.put("other", other);
        svc.onStateCommitted(id, "other", QuestState.NOT_STARTED, QuestState.TRIGGER_FOUND);
        assertEquals("tfah_worldforge_aether", svc.getTracked(id));
    }

    @Test
    @DisplayName("no auto-track for a quest without waypoints, or for a mid-quest beat")
    void noAutoTrack() {
        svc.load(id);
        when(quest.hasWaypoints()).thenReturn(false);
        svc.onStateCommitted(id, "tfah_worldforge_aether", QuestState.NOT_STARTED, QuestState.QUEST_ACTIVE);
        assertNull(svc.getTracked(id));
        when(quest.hasWaypoints()).thenReturn(true);
        svc.onStateCommitted(id, "tfah_worldforge_aether", QuestState.TRIGGER_FOUND, QuestState.QUEST_ACTIVE);
        assertNull(svc.getTracked(id));
        verifyNoInteractions(bar);
    }

    @Test
    @DisplayName("a quest without waypoints is never drawn, even if tracked")
    void questWithoutWaypointsDrawsNothing() {
        when(quest.getActiveWaypoints(any())).thenReturn(List.of());
        svc.load(id);
        svc.track(player, "tfah_worldforge_aether", false);
        svc.tick();
        verify(server, never()).createBossBar(anyString(), any(BarColor.class), any(BarStyle.class));
    }

    @Test
    @DisplayName("compass style: holding a compass in the target's world points it there, no bar")
    void compassStyle() {
        Waypoint compassDoor = new Waypoint("obj_door", "sotw_sky_0", -421, 98, 19,
            "The gold door", WaypointStyle.COMPASS, false);
        when(quest.getActiveWaypoints(QuestState.QUEST_ACTIVE)).thenReturn(List.of(compassDoor));
        org.bukkit.inventory.PlayerInventory inv = mock(org.bukkit.inventory.PlayerInventory.class);
        org.bukkit.inventory.ItemStack compass = mock(org.bukkit.inventory.ItemStack.class);
        org.bukkit.inventory.ItemStack air = mock(org.bukkit.inventory.ItemStack.class);
        when(compass.getType()).thenReturn(org.bukkit.Material.COMPASS);
        when(air.getType()).thenReturn(org.bukkit.Material.AIR);
        when(player.getInventory()).thenReturn(inv);
        when(inv.getItemInMainHand()).thenReturn(compass);
        when(inv.getItemInOffHand()).thenReturn(air);
        Location spawn = new Location(world, 0, 64, 0);
        when(world.getSpawnLocation()).thenReturn(spawn);

        svc.load(id);
        svc.track(player, "tfah_worldforge_aether", false);
        svc.tick();
        verify(player).setCompassTarget(argThat(l -> l.getX() == -421 && l.getZ() == 19));
        verify(server, never()).createBossBar(anyString(), any(BarColor.class), any(BarStyle.class));

        // Put the compass away: the bar comes back.
        when(inv.getItemInMainHand()).thenReturn(air);
        svc.tick();
        verify(server).createBossBar(anyString(), any(BarColor.class), any(BarStyle.class));

        // Off: the compass gets its normal target back.
        svc.untrack(id);
        verify(player).setCompassTarget(spawn);
    }

    @Test
    @DisplayName("--trail: dust only for that player, along at most 9 blocks, stops after 5 seconds")
    void trail() {
        svc.load(id);
        svc.track(player, "tfah_worldforge_aether", true);
        svc.tick();
        verify(player, times(WaypointService.TRAIL_BLOCKS)).spawnParticle(eq(org.bukkit.Particle.DUST),
            anyDouble(), anyDouble(), anyDouble(), eq(1), anyDouble(), anyDouble(), anyDouble(), anyDouble(), any());
        svc.tracker(id).trailUntil = System.currentTimeMillis() - 1;
        clearInvocations(player);
        svc.tick();
        verify(player, never()).spawnParticle(any(org.bukkit.Particle.class),
            anyDouble(), anyDouble(), anyDouble(), anyInt(), anyDouble(), anyDouble(), anyDouble(), anyDouble(), any());
        assertEquals(0L, svc.tracker(id).trailUntil);
    }

    @Test
    @DisplayName("shutdown removes every bar")
    void shutdownRemovesBars() {
        svc.load(id);
        svc.track(player, "tfah_worldforge_aether", false);
        svc.tick();
        svc.shutdown();
        verify(bar).removeAll();
        assertNull(svc.getTracked(id));
    }

    // ==================== #2440: height tag, track keeps progress, join race ====================

    @Test
    @DisplayName("height tag: none within 4 blocks, ▲/▼ with the rounded gap beyond")
    void heightTagThresholds() {
        assertEquals("", WaypointService.heightTag(0));
        assertEquals("", WaypointService.heightTag(4));
        assertEquals("", WaypointService.heightTag(-4));
        assertEquals("", WaypointService.heightTag(4.4), "rounds to 4: within");
        assertEquals("▲5", WaypointService.heightTag(4.6), "rounds to 5: tagged");
        assertEquals("▲5", WaypointService.heightTag(5));
        assertEquals("▼5", WaypointService.heightTag(-5));
        assertEquals("▼120", WaypointService.heightTag(-120));
        assertEquals("▲31", WaypointService.heightTag(30.5));
        assertEquals(0, WaypointService.heightGap(-4.49));
        assertEquals(-42, WaypointService.heightGap(-42.2));
    }

    @Test
    @DisplayName("title with a tag appends it after the arrow; no tag is the old title")
    void titleWithTag() {
        assertEquals("§eThe boss chamber §7- §f31m §e↗ §b▼120",
            WaypointService.title("The boss chamber", 31, "↗", "▼120"));
        assertEquals(WaypointService.title("The gold door", 400, "↑"),
            WaypointService.title("The gold door", 400, "↑", ""));
        assertEquals(WaypointService.title("The gold door", 400, "↑"),
            WaypointService.title("The gold door", 400, "↑", null));
    }

    @Test
    @DisplayName("the bar shows the tag when the target is far below, and re-renders when only the tag changes")
    void barRerendersOnTagChange() {
        svc.load(id);
        svc.track(player, "tfah_worldforge_aether", false);
        svc.tick();
        verify(server).createBossBar(eq(WaypointService.title("The gold door", 400, "↑")),
            eq(BarColor.YELLOW), eq(BarStyle.SOLID));

        // 5 blocks lower, with the straight-line distance still rounding to 400 and the same arrow.
        double h = Math.sqrt(400.0 * 400.0 - 25.0);
        standAt(-421, 93, 19 + h, 180f);
        svc.tick();
        verify(bar).setTitle(WaypointService.title("The gold door", 400, "↑", "▲5"));

        // 120 below the target.
        standAt(-421, 218, 19 + 300, 180f);
        svc.tick();
        verify(bar).setTitle(argThat((String t) -> t.endsWith("§b▼120")));
    }

    @Test
    @DisplayName("/quest track on the quest already tracked keeps the start distance")
    void trackSameKeepsProgress() {
        svc.load(id);
        svc.track(player, "tfah_worldforge_aether", false);
        svc.tick();
        standAt(-421, 98, 219, 180f);
        svc.tick();
        verify(bar).setProgress(0.5);
        assertEquals(400.0, svc.tracker(id).startDist, 0.01);

        clearInvocations(prefs);
        assertTrue(svc.track(player, "tfah_worldforge_aether", true));
        assertEquals(400.0, svc.tracker(id).startDist, 0.01, "same objective: start kept");
        assertTrue(svc.tracker(id).trailUntil > 0, "--trail still runs");
        verify(prefs, never()).savePreference(any(), anyString(), anyString());
        svc.tick();
        assertEquals(400.0, svc.tracker(id).startDist, 0.01);
        assertEquals(0.5, svc.tracker(id).lastProgress, 0.001, "progress did not drop to 0");
    }

    @Test
    @DisplayName("/quest track on another quest resets progress, as before")
    void trackDifferentResets() {
        DataDrivenQuest other = mock(DataDrivenQuest.class);
        when(other.isStateCached(player)).thenReturn(true);
        when(other.getStateForPlayer(player)).thenReturn(QuestState.QUEST_ACTIVE);
        when(other.getActiveWaypoints(QuestState.QUEST_ACTIVE)).thenReturn(List.of(DOOR));
        quests.put("other", other);

        svc.load(id);
        svc.track(player, "tfah_worldforge_aether", false);
        svc.tick();
        standAt(-421, 98, 219, 180f);
        svc.tick();
        assertEquals(400.0, svc.tracker(id).startDist, 0.01);

        svc.track(player, "other", false);
        assertEquals(-1.0, svc.tracker(id).startDist, 0.0);
        svc.tick();
        assertEquals(200.0, svc.tracker(id).startDist, 0.01, "new start from where the player stands");
    }

    @Test
    @DisplayName("the tracked quest moves to a new objective: progress resets")
    void newObjectiveResets() {
        Waypoint chamber = new Waypoint("obj_chamber", "sotw_sky_0", -421, 98, 119,
            "The chamber", WaypointStyle.BOSSBAR, false);
        svc.load(id);
        svc.track(player, "tfah_worldforge_aether", false);
        svc.tick();
        when(quest.getStateForPlayer(player)).thenReturn(QuestState.OBJECTIVE_FOUND);
        when(quest.getActiveWaypoints(QuestState.OBJECTIVE_FOUND)).thenReturn(List.of(chamber));
        svc.track(player, "tfah_worldforge_aether", false); // same quest, but the objective moved on
        svc.tick();
        assertEquals(300.0, svc.tracker(id).startDist, 0.01);
    }

    @Test
    @DisplayName("join race: nothing shows until the prefs load lands")
    void nothingBeforePrefsLoad() {
        CompletableFuture<Map<String, String>> pending = new CompletableFuture<>();
        when(prefs.getAllPreferences(id)).thenReturn(pending);
        svc.load(id);
        svc.onStateCommitted(id, "tfah_worldforge_aether", QuestState.NOT_STARTED, QuestState.QUEST_ACTIVE);
        assertEquals("tfah_worldforge_aether", svc.getTracked(id), "the auto-track is kept");
        svc.tick();
        verify(server, never()).createBossBar(anyString(), any(BarColor.class), any(BarStyle.class));
        verify(player, never()).sendMessage(contains("Tracking"));

        // The stored pref says off: still nothing once loaded.
        pending.complete(Map.of(WaypointPrefs.KEY_ENABLED, "false"));
        svc.tick();
        verify(server, never()).createBossBar(anyString(), any(BarColor.class), any(BarStyle.class));
        assertTrue(svc.tracker(id).loaded);
    }

    @Test
    @DisplayName("join race: prefs say on, the bar appears after the load")
    void barAfterPrefsLoad() {
        CompletableFuture<Map<String, String>> pending = new CompletableFuture<>();
        when(prefs.getAllPreferences(id)).thenReturn(pending);
        svc.load(id);
        svc.track(player, "tfah_worldforge_aether", false);
        svc.tick();
        verify(server, never()).createBossBar(anyString(), any(BarColor.class), any(BarStyle.class));
        pending.complete(Map.of());
        svc.tick();
        verify(server).createBossBar(anyString(), any(BarColor.class), any(BarStyle.class));
    }

    @Test
    @DisplayName("/quest debug waypoint shows the height difference and the tag")
    void describeShowsHeight() {
        when(player.getLocation()).thenReturn(new Location(world, -421, 218, 319, 180f, 0f));
        svc.load(id);
        svc.track(player, "tfah_worldforge_aether", false);
        List<String> lines = svc.describe(player);
        assertTrue(lines.stream().anyMatch(l -> l.contains("dy -120") && l.contains("▼120")), lines.toString());
    }

    // ==================== Guide bar (#2591) ====================

    private static Guide hall() {
        return new Guide(GuideMode.QA, "The gold door", "2591", "sotw_sky_0", -421, 98, 19, 1, 2, Guide.Status.GO);
    }

    @Test
    @DisplayName("guide: overrides the quest bar, yellow on arrival, green on pass, quest bar back on clear")
    void guideWalk() {
        BossBar guideBar = mock(BossBar.class);
        when(server.createBossBar(anyString(), eq(BarColor.BLUE), any(BarStyle.class))).thenReturn(guideBar);
        svc.load(id);
        svc.track(player, "tfah_worldforge_aether", false);
        svc.tick();
        verify(bar).addPlayer(player);                       // the quest bar

        assertTrue(svc.setGuide(id, hall()));
        svc.tick();
        verify(bar).removeAll();                             // the quest bar gives way
        verify(guideBar).addPlayer(player);
        assertEquals(Guide.Status.GO, svc.getGuide(id).status());

        standAt(-421, 98, 21, 180f);                         // 2 blocks off: arrived
        svc.tick();
        assertEquals(Guide.Status.WAITING, svc.getGuide(id).status());
        verify(guideBar).setColor(BarColor.YELLOW);

        assertTrue(svc.passGuide(id));
        svc.tick();
        verify(guideBar).setColor(BarColor.GREEN);
        standAt(-421, 98, 419, 180f);                        // walking off does not undo the verdict
        svc.tick();
        assertEquals(Guide.Status.PASSED, svc.getGuide(id).status());

        assertTrue(svc.clearGuide(id));
        verify(guideBar).removeAll();
        clearInvocations(server);
        svc.tick();
        verify(server).createBossBar(anyString(), eq(BarColor.YELLOW), any(BarStyle.class));   // the quest bar again
        assertNull(svc.getGuide(id));
        assertFalse(svc.clearGuide(id));
    }

    @Test
    @DisplayName("guide: a player with that mode off sees nothing; other modes still show")
    void guideOptOut() {
        when(prefs.getAllPreferences(id)).thenReturn(CompletableFuture.completedFuture(Map.of(GuideMode.QA.prefKey(), "false")));
        svc.load(id);
        assertFalse(svc.isGuideEnabled(id, GuideMode.QA));
        assertFalse(svc.setGuide(id, hall()), "set reports that the player will not see it");
        clearInvocations(server);
        svc.tick();
        verify(server, never()).createBossBar(anyString(), any(BarColor.class), any(BarStyle.class));

        Guide event = new Guide(GuideMode.EVENT, "Start line", null, "sotw_sky_0", 0, 64, 0, 0, 0, Guide.Status.GO);
        assertTrue(svc.setGuide(id, event));
        svc.tick();
        verify(server).createBossBar(anyString(), eq(BarColor.BLUE), any(BarStyle.class));
    }

    @Test
    @DisplayName("guide prefs: off saves false and removes a bar of that mode")
    void guidePrefSaved() {
        BossBar guideBar = mock(BossBar.class);
        when(server.createBossBar(anyString(), eq(BarColor.BLUE), any(BarStyle.class))).thenReturn(guideBar);
        svc.load(id);
        svc.setGuide(id, hall());
        svc.tick();
        svc.setGuideEnabled(id, GuideMode.QA, false);
        verify(prefs).savePreference(id, "guide_qa_enabled", "false");
        verify(guideBar).removeAll();
        assertNotNull(svc.getGuide(id), "the guide is kept; only the bar goes");
    }
}
