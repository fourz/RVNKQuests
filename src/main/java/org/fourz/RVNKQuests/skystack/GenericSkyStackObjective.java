package org.fourz.RVNKQuests.skystack;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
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
import java.util.concurrent.Executor;

/**
 * SKYSTACK_ASCEND / SKYSTACK_DESCEND objectives (#2704): advance when a player climbs up or falls
 * down a layer of an RVNKWorlds sky stack.
 *
 * <h3>Config keys</h3>
 * <ul>
 *   <li>{@code stack} — the sky-stack world group, e.g. {@code hallow} (required)</li>
 *   <li>{@code layer} — optional: the layer arrived in; a number (sky layer {@code _sky_<n>}),
 *       {@code ground}, {@code deep_<n>}, or a world name (see {@link SkyStackLayers})</li>
 *   <li>{@code required_state} — default {@code QUEST_ACTIVE}</li>
 *   <li>{@code advance_state} — default {@code OBJECTIVE_FOUND}</li>
 *   <li>{@code description}, {@code advance_message}, {@code on_advance}, {@code waypoint}</li>
 * </ul>
 *
 * <p>Listens to {@link SkyStackTraverseEvent}, which {@link SkyStackBridge} fires from RVNKWorlds'
 * events. Built only when the bridge is active; see the factory.</p>
 */
public class GenericSkyStackObjective implements Listener {

    private final DataDrivenQuest quest;
    private final LogManager logger;
    private final SkyStackTraverseEvent.Direction direction;
    private final String stack;
    private final String layer;
    private final QuestState requiredState;
    private final QuestState advanceState;
    private final AdvanceFeedback feedback;
    private final Executor mainThread;

    public GenericSkyStackObjective(RVNKQuests plugin, DataDrivenQuest quest, Map<String, Object> config,
                                    SkyStackTraverseEvent.Direction direction) {
        this(plugin, quest, config, direction, AdvanceFeedback.mainThread(plugin));
    }

    /** Test seam: the main-thread executor. */
    GenericSkyStackObjective(RVNKQuests plugin, DataDrivenQuest quest, Map<String, Object> config,
                             SkyStackTraverseEvent.Direction direction, Executor mainThread) {
        this.quest = quest;
        this.direction = Objects.requireNonNull(direction, "direction");
        this.logger = LogManager.getInstance(plugin, "GenericSkyStackObjective");
        String s = QuestComponentFactory.getStringConfig(config, "stack", null);
        this.stack = s == null || s.isBlank() ? null : s.trim();
        if (stack == null) {
            throw new IllegalArgumentException(typeName() + " needs 'stack' (the sky-stack world group)");
        }
        String l = QuestComponentFactory.getStringConfig(config, "layer", null);
        this.layer = l == null || l.isBlank() ? null : l.trim();
        this.requiredState = parse(QuestComponentFactory.getStringConfig(config, "required_state", "QUEST_ACTIVE"),
                QuestState.QUEST_ACTIVE);
        this.advanceState = parse(QuestComponentFactory.getStringConfig(config, "advance_state", "OBJECTIVE_FOUND"),
                QuestState.OBJECTIVE_FOUND);
        this.feedback = AdvanceFeedback.from(config);
        this.mainThread = mainThread;

        Set<String> known = new HashSet<>(Set.of("objective_type", "stack", "layer", "required_state",
                "advance_state", "description", org.fourz.RVNKQuests.reward.OnAdvanceRewards.CONFIG_KEY, "waypoint"));
        known.addAll(AdvanceFeedback.configKeys());
        for (String key : config.keySet()) {
            if (!known.contains(key)) {
                logger.warning("Quest '" + quest.getId() + "': " + typeName() + " ignores unknown config key '" + key + "'");
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onTraverse(SkyStackTraverseEvent e) {
        if (e.getDirection() != direction) return;
        if (e.getStack() == null || !stack.equalsIgnoreCase(e.getStack())) return;
        if (!SkyStackLayers.matches(layer, e.getToWorld())) return;
        Player p = e.getPlayer();
        if (p == null || quest.getStateForPlayer(p) != requiredState) return;
        feedback.notifyIfCommitted(p,
                org.fourz.RVNKQuests.quest.ComponentAdvance.tryAdvance(quest, this, p.getUniqueId(), advanceState,
                        org.fourz.RVNKQuests.party.PartyBeatContext.of(p.getLocation(), 0.0, requiredState)),
                mainThread);
        logger.debug(typeName() + " fired for " + p.getName() + " (" + stack + ": " + e.getFromWorld() + " -> "
                + e.getToWorld() + ", quest " + quest.getId() + ") -> " + advanceState);
    }

    public String typeName() {
        return direction == SkyStackTraverseEvent.Direction.ASCEND ? "SKYSTACK_ASCEND" : "SKYSTACK_DESCEND";
    }

    public String getStack() {
        return stack;
    }

    public String getLayer() {
        return layer;
    }

    private static QuestState parse(String s, QuestState fallback) {
        try {
            return QuestState.valueOf(s.toUpperCase(Locale.ROOT));
        } catch (RuntimeException e) {
            return fallback;
        }
    }
}
