package org.fourz.RVNKQuests.objective.generic;

import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEvent;
import org.fourz.RVNKQuests.RVNKQuests;
import org.fourz.RVNKQuests.factory.QuestComponentFactory;
import org.fourz.RVNKQuests.quest.DataDrivenQuest;
import org.fourz.RVNKQuests.quest.QuestState;
import org.fourz.rvnkcore.util.log.LogManager;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Generic interact objective — interact with a block or item type N times.
 *
 * <h3>Config keys:</h3>
 * <ul>
 *   <li>{@code block_type} — Material name for block interaction</li>
 *   <li>{@code item_type} — Material name for item interaction</li>
 *   <li>{@code required_count} — Number of interactions required (default: 1)</li>
 *   <li>{@code world} — World restriction (optional)</li>
 *   <li>{@code x}, {@code y}, {@code z} — the place (optional, all three or none). With them only a
 *       click there counts; without them any matching block or item in the world counts (#2903)</li>
 *   <li>{@code radius} — how far from x/y/z still counts, in blocks (default {@value #DEFAULT_RADIUS})</li>
 *   <li>{@code required_state} — QuestState player must be in (default: "QUEST_ACTIVE")</li>
 *   <li>{@code advance_state} — State to advance to (default: "OBJECTIVE_FOUND")</li>
 *   <li>{@code requires_path} — Only active when player's pathChoice matches (optional)</li>
 *   <li>{@code sets_path} — Sets pathChoice on completion (optional)</li>
 * </ul>
 */
public class GenericInteractObjective implements Listener {

    private final DataDrivenQuest quest;
    private final LogManager logger;

    /** Optional per-beat line + cue sent when this component advances the quest (#2025). */
    private final org.fourz.RVNKQuests.util.AdvanceFeedback advanceFeedback;

    /** Runs the advance line on the server thread once the advance commits (#2249). */
    private final java.util.concurrent.Executor mainThread;

    /** Match radius when coordinates are given without one; the same as STRUCTURE_INTERACT. */
    static final double DEFAULT_RADIUS = 3.0;

    /** The place; null when the objective has no coordinates and matches anywhere (#2903). */
    private final Double x;
    private final Double y;
    private final Double z;
    private final double radius;

    private final Material blockType;
    private final Material itemType;
    private final int requiredCount;
    private final String worldName;
    private final QuestState requiredState;
    private final QuestState advanceState;
    private final String requiresPath;
    private final String setsPath;

    private final Map<UUID, Integer> interactCounts = new ConcurrentHashMap<>();

    /** Explains an interaction with the right target at the wrong beat. */
    private final org.fourz.RVNKQuests.util.OutOfOrderFeedback feedback;

    public GenericInteractObjective(RVNKQuests plugin, DataDrivenQuest quest, Map<String, Object> config) {
        this.quest = quest;
        this.logger = LogManager.getInstance(plugin, "GenericInteractObjective");

        this.blockType = parseMaterial(QuestComponentFactory.getStringConfig(config, "block_type", null));
        this.itemType = parseMaterial(QuestComponentFactory.getStringConfig(config, "item_type", null));
        this.requiredCount = QuestComponentFactory.getIntConfig(config, "required_count", 1);
        this.worldName = QuestComponentFactory.getStringConfig(config, "world", null);
        this.requiredState = parseState(QuestComponentFactory.getStringConfig(config, "required_state", "QUEST_ACTIVE"));
        this.advanceState = parseState(QuestComponentFactory.getStringConfig(config, "advance_state", "OBJECTIVE_FOUND"));
        this.requiresPath = QuestComponentFactory.getStringConfig(config, "requires_path", null);
        this.setsPath = QuestComponentFactory.getStringConfig(config, "sets_path", null);
        // All three or none, as STRUCTURE_INTERACT: a partial coordinate is a mistake, not a place.
        boolean sited = config.containsKey("x") && config.containsKey("y") && config.containsKey("z");
        if (!sited && (config.containsKey("x") || config.containsKey("y") || config.containsKey("z"))) {
            logger.warning("Quest '" + quest.getId() + "': INTERACT has a partial coordinate"
                + " (needs x, y AND z) - falling back to world-wide matching");
        }
        this.x = sited ? QuestComponentFactory.getDoubleConfig(config, "x", 0.0) : null;
        this.y = sited ? QuestComponentFactory.getDoubleConfig(config, "y", 0.0) : null;
        this.z = sited ? QuestComponentFactory.getDoubleConfig(config, "z", 0.0) : null;
        this.radius = QuestComponentFactory.getDoubleConfig(config, "radius", DEFAULT_RADIUS);
        this.feedback = org.fourz.RVNKQuests.util.OutOfOrderFeedback.from(config);
        this.advanceFeedback = org.fourz.RVNKQuests.util.AdvanceFeedback.from(config);
        this.mainThread = org.fourz.RVNKQuests.util.AdvanceFeedback.mainThread(plugin);
    }

    @EventHandler
    public void onPlayerInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();

        // Path restriction stays ahead of the state gate: a player on the other branch of the quest
        // is not out of order, they are somewhere else entirely, and telling them otherwise would
        // leak the existence of the branch they did not take.
        // Check path restriction
        if (requiresPath != null) {
            String playerPath = quest.getPathChoiceCached(player);
            if (!requiresPath.equals(playerPath)) return;
        }

        if (worldName != null && !player.getWorld().getName().equalsIgnoreCase(worldName)) return;

        boolean matched = false;

        // Check block interaction
        if (blockType != null) {
            Block block = event.getClickedBlock();
            if (block != null && block.getType() == blockType
                    && onSite(block.getX(), block.getY(), block.getZ())) {
                matched = true;
            }
        }

        // Check item interaction
        if (!matched && itemType != null && event.getItem() != null) {
            // An item use has no block of its own: the place is the clicked block, or the player.
            Block clicked = event.getClickedBlock();
            boolean here = clicked != null
                ? onSite(clicked.getX(), clicked.getY(), clicked.getZ())
                : onSite(player.getLocation().getX(), player.getLocation().getY(), player.getLocation().getZ());
            if (event.getItem().getType() == itemType && here) {
                matched = true;
            }
        }

        if (!matched) return;

        QuestState currentState = quest.getStateForPlayer(player);
        if (currentState != requiredState) {
            // #1930: the message is player-only, so log the decision to make the gate observable.
            var outcome = feedback.notifyWrongBeat(player, currentState, requiredState);
            logger.debug("Out-of-order interact objective: " + player.getName()
                + " quest=" + quest.getId() + " current=" + currentState
                + " required=" + requiredState + " -> " + outcome);
            return;
        }

        UUID playerId = player.getUniqueId();
        int count = interactCounts.merge(playerId, 1, Integer::sum);

        if (count >= requiredCount) {
            interactCounts.remove(playerId);
            if (setsPath != null) {
                quest.setPathChoice(player, setsPath);
            }
            // Party fan-out (#1986): checkpoint is the player. Without coordinates the objective
            // matches anywhere, so radius 0 lets the service's min_share_radius floor govern, same
            // as a kill; with coordinates the objective's own radius is the share radius (#2903).
            // Notify only after the advance commits (#2249).
            advanceFeedback.notifyIfCommitted(player,
                    org.fourz.RVNKQuests.quest.ComponentAdvance.tryAdvance(quest, this, playerId, advanceState,
                org.fourz.RVNKQuests.party.PartyBeatContext.of(
                    player.getLocation(), x == null ? 0.0 : radius, requiredState)),
                    mainThread);
            logger.debug(player.getName() + " completed interact objective for quest " + quest.getId());
        }
    }

    /** @return true when the point is within {@code radius} of the place, or there is no place. */
    private boolean onSite(double px, double py, double pz) {
        if (x == null) return true;
        double dx = px - x;
        double dy = py - y;
        double dz = pz - z;
        return (dx * dx + dy * dy + dz * dz) <= radius * radius;
    }

    private Material parseMaterial(String name) {
        if (name == null) return null;
        try {
            return Material.valueOf(name.toUpperCase());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private QuestState parseState(String name) {
        try {
            return QuestState.valueOf(name);
        } catch (IllegalArgumentException e) {
            return QuestState.QUEST_ACTIVE;
        }
    }
}
