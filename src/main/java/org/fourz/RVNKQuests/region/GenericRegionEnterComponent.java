package org.fourz.RVNKQuests.region;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.fourz.RVNKQuests.RVNKQuests;
import org.fourz.RVNKQuests.factory.QuestComponentFactory;
import org.fourz.RVNKQuests.quest.DataDrivenQuest;
import org.fourz.RVNKQuests.quest.QuestState;
import org.fourz.RVNKQuests.util.AdvanceFeedback;
import org.fourz.rvnkcore.util.log.LogManager;

import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;

/**
 * REGION_ENTER trigger and objective (#2703): advances a player whose move or teleport ends inside a
 * WorldGuard region, read through RVNKCore's {@code IRegionService}.
 *
 * <h3>Config keys</h3>
 * <ul>
 *   <li>{@code region} — the WorldGuard region id (required)</li>
 *   <li>{@code world} — the world the region is in (required)</li>
 *   <li>{@code required_state} — default {@code NOT_STARTED} (trigger) or {@code QUEST_ACTIVE} (objective);
 *       the state_mapping bucket overrides it</li>
 *   <li>{@code advance_state} — default {@code TRIGGER_FOUND} (trigger) or {@code OBJECTIVE_FOUND} (objective)</li>
 *   <li>{@code description}, {@code advance_message}, {@code on_advance}, {@code waypoint}</li>
 * </ul>
 *
 * <p><b>Inside, not crossing.</b> It fires on the first block step (or teleport) that ends inside the
 * region while the player is in {@code required_state}. A player already standing inside when the
 * state arrives fires on their next step, so no one has to walk out and back in. Like
 * {@code LOCATION_PROXIMITY} (#1938) a refused advance does not retry on every step: it re-arms after
 * {@link #REARM_MS}, or at once when the player leaves the region.</p>
 *
 * <p><b>Box.</b> The region's box comes from {@code IRegionService.info}, cached for
 * {@link RegionBoundsCache#TTL_MS}. For a polygon region that is its bounding box. RVNKCore's
 * {@code /rvnk region define} makes cuboids only.</p>
 *
 * <p>Built only when {@link RegionApi#isPresent()}; without WorldGuard it is built but inert, and
 * warns once naming the quest.</p>
 */
public class GenericRegionEnterComponent implements Listener {

    public enum Mode { TRIGGER, OBJECTIVE }

    public static final String TYPE_NAME = "REGION_ENTER";

    static final long REARM_MS = 10_000L;

    private final DataDrivenQuest quest;
    private final LogManager logger;
    private final Mode mode;
    private final String regionId;
    private final String worldName;
    private final QuestState requiredState;
    private final QuestState advanceState;
    private final AdvanceFeedback feedback;
    private final Executor mainThread;
    private final RegionBoundsCache bounds;
    private final LongSupplier clock;

    private final Map<UUID, Long> lastFired = new ConcurrentHashMap<>();
    private String warnedProblem;

    public GenericRegionEnterComponent(RVNKQuests plugin, DataDrivenQuest quest, Map<String, Object> config, Mode mode) {
        this(plugin, quest, config, mode, RegionLookup.LIVE, System::currentTimeMillis,
                AdvanceFeedback.mainThread(plugin));
    }

    /** Test seam: the region source, the clock and the main-thread executor. */
    GenericRegionEnterComponent(RVNKQuests plugin, DataDrivenQuest quest, Map<String, Object> config, Mode mode,
                                RegionSource source, LongSupplier clock, Executor mainThread) {
        this.quest = quest;
        this.mode = Objects.requireNonNull(mode, "mode");
        this.logger = LogManager.getInstance(plugin, "GenericRegionEnterComponent");
        this.regionId = lower(QuestComponentFactory.getStringConfig(config, "region", null));
        this.worldName = trim(QuestComponentFactory.getStringConfig(config, "world", null));
        if (regionId == null || worldName == null) {
            throw new IllegalArgumentException(TYPE_NAME + " needs both 'region' and 'world'");
        }
        boolean trigger = mode == Mode.TRIGGER;
        this.requiredState = parse(QuestComponentFactory.getStringConfig(config, "required_state",
                trigger ? "NOT_STARTED" : "QUEST_ACTIVE"), trigger ? QuestState.NOT_STARTED : QuestState.QUEST_ACTIVE);
        this.advanceState = parse(QuestComponentFactory.getStringConfig(config, "advance_state",
                trigger ? "TRIGGER_FOUND" : "OBJECTIVE_FOUND"),
                trigger ? QuestState.TRIGGER_FOUND : QuestState.OBJECTIVE_FOUND);
        this.feedback = AdvanceFeedback.from(config);
        this.mainThread = mainThread;
        this.clock = clock;
        this.bounds = new RegionBoundsCache(source, clock, worldName, regionId);

        Set<String> known = new HashSet<>(Set.of("type", "objective_type", "region", "world", "required_state",
                "advance_state", "description", org.fourz.RVNKQuests.reward.OnAdvanceRewards.CONFIG_KEY, "waypoint"));
        known.addAll(AdvanceFeedback.configKeys());
        for (String key : config.keySet()) {
            if (!known.contains(key)) {
                logger.warning("Quest '" + quest.getId() + "': " + TYPE_NAME + " ignores unknown config key '" + key + "'");
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Location to = event.getTo();
        if (to == null) return;
        Location from = event.getFrom();
        if (from.getBlockX() == to.getBlockX() && from.getBlockY() == to.getBlockY()
                && from.getBlockZ() == to.getBlockZ() && Objects.equals(from.getWorld(), to.getWorld())) {
            return;
        }
        check(event.getPlayer(), to);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        if (event.getTo() != null) check(event.getPlayer(), event.getTo());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        lastFired.remove(event.getPlayer().getUniqueId());
    }

    private void check(Player player, Location to) {
        World w = to.getWorld();
        onPosition(player, w == null ? null : w.getName(), to.getBlockX(), to.getBlockY(), to.getBlockZ(), to);
    }

    /**
     * The whole decision, for one position. Package-private for tests.
     *
     * @return true when this call tried to advance the player
     */
    boolean onPosition(Player player, String world, int x, int y, int z, Location at) {
        UUID id = player.getUniqueId();
        if (world == null || !world.equalsIgnoreCase(worldName)) {
            lastFired.remove(id);
            return false;
        }
        if (quest.getStateForPlayer(player) != requiredState) {
            lastFired.remove(id);
            return false;
        }
        RegionSource.Found found = bounds.get();
        if (found.box() == null) {
            warnOnce(found.problem());
            return false;
        }
        warnedProblem = null;
        if (!found.box().contains(x, y, z)) {
            lastFired.remove(id);                       // outside: the next step in fires at once
            return false;
        }
        long now = clock.getAsLong();
        Long last = lastFired.get(id);
        if (last != null && now - last < REARM_MS) return false;
        lastFired.put(id, now);
        feedback.notifyIfCommitted(player,
                org.fourz.RVNKQuests.quest.ComponentAdvance.tryAdvance(quest, this, id, advanceState,
                        org.fourz.RVNKQuests.party.PartyBeatContext.of(at != null ? at : player.getLocation(),
                                0.0, requiredState)),
                mainThread);
        logger.debug(TYPE_NAME + " fired for " + player.getName() + " (" + regionId + " in " + worldName
                + ", quest " + quest.getId() + ") -> " + advanceState);
        return true;
    }

    private void warnOnce(String problem) {
        if (problem == null || problem.equals(warnedProblem)) return;
        warnedProblem = problem;
        logger.warning("Quest '" + quest.getId() + "': " + TYPE_NAME + " " + regionId + " is inert - " + problem);
    }

    public String getRegionId() {
        return regionId;
    }

    public String getWorldName() {
        return worldName;
    }

    public Mode getMode() {
        return mode;
    }

    QuestState getRequiredState() {
        return requiredState;
    }

    QuestState getAdvanceState() {
        return advanceState;
    }

    private static String trim(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    /** WorldGuard stores region ids lower-case. */
    private static String lower(String s) {
        String t = trim(s);
        return t == null ? null : t.toLowerCase(Locale.ROOT);
    }

    private static QuestState parse(String s, QuestState fallback) {
        try {
            return QuestState.valueOf(s.toUpperCase(Locale.ROOT));
        } catch (RuntimeException e) {
            return fallback;
        }
    }
}
