package org.fourz.RVNKQuests.factory;

import org.bukkit.event.Listener;
import org.fourz.RVNKQuests.RVNKQuests;
import org.fourz.RVNKQuests.data.dto.ObjectiveDTO;
import org.fourz.RVNKQuests.data.dto.ObjectiveType;
import org.fourz.RVNKQuests.data.dto.QuestDTO;
import org.fourz.RVNKQuests.data.dto.TriggerType;
import org.fourz.RVNKQuests.quest.DataDrivenQuest;
import org.fourz.RVNKQuests.quest.QuestState;
import org.fourz.RVNKQuests.schema.ComponentSpec;
import org.fourz.RVNKQuests.schema.QuestSchemaRegistry;
import org.fourz.rvnkcore.util.log.LogManager;

import java.util.*;

/**
 * Factory that creates trigger and objective listeners from quest metadata.
 * Reads state_mapping from QuestDTO metadata to determine which components
 * are active in each quest state.
 *
 * <h3>State mapping format (in QuestDTO.metadata):</h3>
 * <pre>
 * {
 *   "state_mapping": {
 *     "NOT_STARTED": ["trigger_mob_spawn"],
 *     "TRIGGER_FOUND": ["obj_escort", "obj_kill_mob"],
 *     "QUEST_ACTIVE": ["obj_reach_portal"],
 *     "OBJECTIVE_FOUND": ["obj_defeat_encounter"]
 *   },
 *   "components": {
 *     "trigger_mob_spawn": {
 *       "type": "PROXIMITY_MOB_SPAWN",
 *       "entity_type": "PIGLIN",
 *       "custom_name": "Lost Piglin",
 *       "world": "event",
 *       "radius": 50
 *     },
 *     "obj_escort": {
 *       "objective_type": "REACH",
 *       "entity_type": "PIGLIN",
 *       "destination": {"x": 100, "y": 64, "z": 200},
 *       "follow_distance": 3.0
 *     }
 *   }
 * }
 * </pre>
 */
public class QuestComponentFactory {

    private final RVNKQuests plugin;
    private final DataDrivenQuest quest;
    private final LogManager logger;

    /** Cached component listeners by component ID. */
    private final Map<String, Listener> componentCache = new HashMap<>();

    /** Components whose constructors threw during listener creation: component ID → error message. */
    private final Map<String, String> componentFailures = new LinkedHashMap<>();

    public QuestComponentFactory(RVNKQuests plugin, DataDrivenQuest quest) {
        this.plugin = plugin;
        this.quest = quest;
        this.logger = LogManager.getInstance(plugin, "QuestComponentFactory");
    }

    /**
     * Creates listeners for a given quest state based on the state_mapping metadata.
     *
     * @param state The quest state
     * @param definition The quest definition containing metadata
     * @return List of listeners for this state
     */
    @SuppressWarnings("unchecked")
    public List<Listener> createListenersForState(QuestState state, QuestDTO definition) {
        Map<String, Object> metadata = definition.metadata();
        if (metadata == null || metadata.isEmpty()) {
            return List.of();
        }

        // Get state_mapping
        Object stateMappingObj = metadata.get("state_mapping");
        if (!(stateMappingObj instanceof Map)) {
            return List.of();
        }

        Map<String, Object> stateMapping = (Map<String, Object>) stateMappingObj;
        Object componentIdsObj = stateMapping.get(state.name());
        if (!(componentIdsObj instanceof List)) {
            return List.of();
        }

        List<String> componentIds = (List<String>) componentIdsObj;

        // Get components config
        Object componentsObj = metadata.get("components");
        if (!(componentsObj instanceof Map)) {
            logger.warning("Quest " + definition.questId() + " has state_mapping but no components config");
            return List.of();
        }

        Map<String, Object> components = (Map<String, Object>) componentsObj;

        List<Listener> listeners = new ArrayList<>();
        for (String componentId : componentIds) {
            try {
                Listener listener = getOrCreateComponent(componentId, components, definition, state);
                if (listener != null) {
                    listeners.add(listener);
                }
            } catch (Exception e) {
                // One bad component must not take out the state's other listeners (#1424)
                String message = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                componentFailures.put(componentId, message);
                logger.error("Component '" + componentId + "' failed construction for quest "
                    + definition.questId() + " state " + state.name()
                    + " - skipping it, keeping the state's other listeners", e);
            }
        }

        return listeners;
    }

    /**
     * The component id a live listener was built for, or null when this factory did not build it
     * (#2267). Identity comparison: two components with equal configs are still two components.
     *
     * @param listener a listener returned by {@link #createListenersForState}
     * @return the component id, or null
     */
    public String componentIdOf(Listener listener) {
        if (listener == null) return null;
        for (Map.Entry<String, Listener> e : componentCache.entrySet()) {
            if (e.getValue() == listener) return e.getKey();
        }
        return null;
    }

    /**
     * Components that threw during listener construction, keyed by component ID.
     * Populated as {@link #createListenersForState} runs; surfaced by {@code quest validate}.
     */
    public Map<String, String> getComponentFailures() {
        return Collections.unmodifiableMap(componentFailures);
    }

    /**
     * Dry-constructs a component config without caching or registering it, so bad
     * configs can be rejected at {@code quest component add} time instead of silently
     * degrading the quest on reload (#1424).
     *
     * @return null if the config constructs cleanly; otherwise a human-readable error
     */
    public String validateComponentConfig(String componentId, Map<String, Object> config) {
        String typeStr = getStringConfig(config, "type", null);
        String objectiveTypeStr = getStringConfig(config, "objective_type", null);

        if (typeStr == null && objectiveTypeStr == null) {
            return "Component " + componentId + " has neither 'type' (trigger) nor 'objective_type' (objective)";
        }

        try {
            if (typeStr != null) {
                TriggerType type;
                try {
                    type = TriggerType.valueOf(typeStr);
                } catch (IllegalArgumentException e) {
                    return "Unknown trigger type: " + typeStr;
                }
                return npcKeyProblem(newTriggerListener(type, config));
            } else {
                ObjectiveType type;
                try {
                    type = ObjectiveType.valueOf(objectiveTypeStr);
                } catch (IllegalArgumentException e) {
                    return "Unknown objective type: " + objectiveTypeStr;
                }
                return npcKeyProblem(newObjectiveListener(componentId, type, config));
            }
        } catch (Exception e) {
            return e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
        }
    }

    /**
     * An NPC component with a bad {@code npc_key} constructs cleanly (it goes inert and warns, so a
     * quest load never fails on it), which would let {@code quest component add} accept it. Reject
     * it here instead, at author time (#2214).
     */
    private static String npcKeyProblem(Listener listener) {
        if (listener instanceof org.fourz.RVNKQuests.npc.NpcQuestComponent npc && !npc.hasValidKey()) {
            return npc.getTypeName() + " needs npc_key matching "
                + org.fourz.RVNKQuests.npc.NpcKeyRules.KEY_FORMAT;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private Listener getOrCreateComponent(String componentId, Map<String, Object> components,
                                          QuestDTO definition, QuestState bucketState) {
        // Return cached component if already created
        if (componentCache.containsKey(componentId)) {
            return componentCache.get(componentId);
        }

        Object configObj = components.get(componentId);
        if (!(configObj instanceof Map)) {
            logger.warning("Component config not found for: " + componentId + " in quest " + definition.questId());
            return null;
        }

        // #1764: the state_mapping bucket is the authoritative gate. Inject required_state = the bucket
        // state into a defensive copy of the config so a component only fires when the player is in that
        // state — regardless of (or absent) the component's own required_state. Without this, a terminal
        // REACH (advance_state: COMPLETED) placed under state_mapping.OBJECTIVE_FOUND would keep its
        // config default (QUEST_ACTIVE) and could fire at a high-traffic location from the wrong state.
        Map<String, Object> rawConfig = (Map<String, Object>) configObj;
        Object explicit = rawConfig.get("required_state");
        if (explicit != null && !bucketState.name().equalsIgnoreCase(String.valueOf(explicit))) {
            logger.debug("Component " + componentId + " in quest " + definition.questId()
                    + ": required_state '" + explicit + "' overridden by state_mapping bucket '"
                    + bucketState.name() + "'");
        }
        Map<String, Object> config = new java.util.HashMap<>(rawConfig);
        config.put("required_state", bucketState.name());

        Listener listener = null;

        // Determine if this is a trigger or objective component
        String typeStr = getStringConfig(config, "type", null);
        String objectiveTypeStr = getStringConfig(config, "objective_type", null);

        if (typeStr != null) {
            // This is a trigger component
            listener = createTriggerComponent(componentId, typeStr, config);
        } else if (objectiveTypeStr != null) {
            // This is an objective component
            listener = createObjectiveComponent(componentId, objectiveTypeStr, config);
        } else {
            logger.warning("Component " + componentId + " has neither 'type' (trigger) nor 'objective_type' (objective)");
        }

        if (listener != null) {
            componentCache.put(componentId, listener);
        }

        return listener;
    }

    private Listener createTriggerComponent(String componentId, String typeStr, Map<String, Object> config) {
        TriggerType type;
        try {
            type = TriggerType.valueOf(typeStr);
        } catch (IllegalArgumentException e) {
            logger.warning("Unknown trigger type: " + typeStr + " for component " + componentId);
            return null;
        }

        Listener listener = newTriggerListener(type, config);
        if (listener == null) {
            logger.debug("Trigger type " + type + " not yet implemented for component " + componentId);
        }
        return listener;
    }

    /**
     * Builds a trigger through {@link QuestSchemaRegistry}, the one list of types (#2887). A type that
     * is not built (CUSTOM), or whose requirement this server does not meet, gives null.
     */
    private Listener newTriggerListener(TriggerType type, Map<String, Object> config) {
        return buildFromSpec(QuestSchemaRegistry.trigger(type), type.name(), null, config);
    }

    private Listener createObjectiveComponent(String componentId, String objectiveTypeStr, Map<String, Object> config) {
        ObjectiveType type;
        try {
            type = ObjectiveType.valueOf(objectiveTypeStr);
        } catch (IllegalArgumentException e) {
            logger.warning("Unknown objective type: " + objectiveTypeStr + " for component " + componentId);
            return null;
        }

        Listener listener = newObjectiveListener(componentId, type, config);
        if (listener == null) {
            logger.debug("Objective type " + type + " not yet implemented for component " + componentId);
        }
        return listener;
    }

    private Listener newObjectiveListener(String componentId, ObjectiveType type, Map<String, Object> config) {
        return buildFromSpec(QuestSchemaRegistry.objective(type), type.name(), componentId, config);
    }

    /**
     * The requirement guards stay here because they log with the quest id. Each guards a class that an
     * older RVNKCore or a missing RVNKWorlds does not have; building the listener without the guard
     * would throw NoClassDefFoundError.
     */
    private Listener buildFromSpec(ComponentSpec spec, String typeName, String componentId,
                                   Map<String, Object> config) {
        if (spec == null) {
            logger.warning("Quest '" + quest.getId() + "': " + typeName
                + " has no entry in QuestSchemaRegistry - component skipped");
            return null;
        }
        if (!spec.isBuilt()) {
            return null;
        }
        boolean present = switch (spec.requirement()) {
            case NONE -> true;
            case NPC -> npcApiPresent(typeName);
            case DUNGEON -> dungeonApiPresent(typeName);
            case REGION -> regionApiPresent(typeName);
            case SKYSTACK -> skyStackActive(typeName);
        };
        return present ? spec.build(plugin, quest, componentId, config) : null;
    }

    /**
     * The cached live component with this id, or null when it was not built (#2702: a dialogue
     * session holds the component id and looks the component up again on each say).
     */
    public Listener getCachedComponent(String componentId) {
        if (componentId == null) return null;
        Listener exact = componentCache.get(componentId);
        if (exact != null) return exact;
        for (Map.Entry<String, Listener> e : componentCache.entrySet()) {
            if (e.getKey().equalsIgnoreCase(componentId)) return e.getValue();
        }
        return null;
    }

    /** False, with a warning naming the quest, when RVNKCore has no dungeon contract (pre-1.5.112). */
    private boolean dungeonApiPresent(String typeName) {
        if (org.fourz.RVNKQuests.dungeon.DungeonApi.isPresent()) {
            return true;
        }
        logger.warning("Quest '" + quest.getId() + "': " + typeName + " needs RVNKCore 1.5.112-alpha or newer"
            + " (dungeon contract) - component skipped");
        return false;
    }

    /**
     * False, with a warning naming the quest, when RVNKCore has no region tool (pre-1.5.100) or the
     * tool has no WorldGuard behind it. RVNKCore picks its region provider once, at its own enable,
     * so a service that is unavailable now stays unavailable until a restart.
     */
    private boolean regionApiPresent(String typeName) {
        if (!org.fourz.RVNKQuests.region.RegionApi.isPresent()) {
            logger.warning("Quest '" + quest.getId() + "': " + typeName + " needs RVNKCore 1.5.100-alpha or newer"
                + " (region tool) - component skipped");
            return false;
        }
        String reason = org.fourz.RVNKQuests.region.RegionLookup.reason();
        if (!reason.isEmpty()) {
            logger.warning("Quest '" + quest.getId() + "': " + typeName + " disabled - " + reason
                + " - component skipped");
            return false;
        }
        return true;
    }

    /** False, with a warning naming the quest, when RVNKWorlds' sky-stack events are not relayed. */
    private boolean skyStackActive(String typeName) {
        if (org.fourz.RVNKQuests.skystack.SkyStackBridge.isActive()) {
            return true;
        }
        logger.warning("Quest '" + quest.getId() + "': " + typeName + " needs RVNKWorlds with sky-stack events"
            + " - component skipped");
        return false;
    }

    /** False, with a warning naming the quest, when RVNKCore has no NPC bridge (pre-1.5.99). */
    private boolean npcApiPresent(String typeName) {
        if (org.fourz.RVNKQuests.npc.NpcApi.isPresent()) {
            return true;
        }
        logger.warning("Quest '" + quest.getId() + "': " + typeName + " needs RVNKCore 1.5.99-alpha or newer"
            + " (NPC bridge) - component skipped");
        return false;
    }

    // ==================== Config Helper Methods ====================

    /**
     * Gets a string from a config map, with a default value.
     */
    public static String getStringConfig(Map<String, Object> config, String key, String defaultValue) {
        Object val = config.get(key);
        return val != null ? val.toString() : defaultValue;
    }

    /**
     * Gets an int from a config map (handles Number and String values).
     */
    public static int getIntConfig(Map<String, Object> config, String key, int defaultValue) {
        Object val = config.get(key);
        if (val instanceof Number) {
            return ((Number) val).intValue();
        }
        if (val instanceof String) {
            try {
                return Integer.parseInt((String) val);
            } catch (NumberFormatException e) {
                return defaultValue;
            }
        }
        return defaultValue;
    }

    /**
     * Gets a double from a config map.
     */
    public static double getDoubleConfig(Map<String, Object> config, String key, double defaultValue) {
        Object val = config.get(key);
        if (val instanceof Number) {
            return ((Number) val).doubleValue();
        }
        if (val instanceof String) {
            try {
                return Double.parseDouble((String) val);
            } catch (NumberFormatException e) {
                return defaultValue;
            }
        }
        return defaultValue;
    }

    /**
     * Gets a boolean from a config map.
     */
    public static boolean getBoolConfig(Map<String, Object> config, String key, boolean defaultValue) {
        Object val = config.get(key);
        if (val instanceof Boolean) {
            return (Boolean) val;
        }
        if (val instanceof String) {
            return Boolean.parseBoolean((String) val);
        }
        return defaultValue;
    }
}
