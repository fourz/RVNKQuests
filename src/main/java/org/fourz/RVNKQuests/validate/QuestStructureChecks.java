package org.fourz.RVNKQuests.validate;

import org.fourz.RVNKQuests.data.dto.ObjectiveDTO;
import org.fourz.RVNKQuests.data.dto.QuestDTO;
import org.fourz.RVNKQuests.data.dto.RewardDTO;
import org.fourz.RVNKQuests.data.dto.RewardType;
import org.fourz.RVNKQuests.quest.QuestNotifyPolicy;
import org.fourz.RVNKQuests.quest.QuestState;
import org.fourz.RVNKQuests.quest.QuestWorldRequirements;
import org.fourz.RVNKQuests.reward.OnAdvanceRewards;
import org.fourz.RVNKQuests.schema.ComponentSpec;
import org.fourz.RVNKQuests.schema.ComponentSpec.Requirement;
import org.fourz.RVNKQuests.schema.KeySpec;
import org.fourz.RVNKQuests.schema.QuestSchemaRegistry;
import org.fourz.RVNKQuests.schema.RewardSpec;
import org.fourz.RVNKQuests.service.OnceRewards;
import org.fourz.RVNKQuests.service.reward.CommandRewardRules;
import org.fourz.RVNKQuests.validate.QuestFinding.Code;
import org.fourz.RVNKQuests.waypoint.WaypointParser;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The checks of a quest definition that need no server (#2887): the keys against
 * {@link QuestSchemaRegistry}, the state mapping, the path to COMPLETED, the prerequisites, the
 * rewards and the journal rows.
 *
 * <p>It reads the definition only. It builds no component and touches no world, so it runs on any
 * thread and in a plain unit test. {@link QuestValidationService} adds the checks that need the
 * running server.</p>
 */
public final class QuestStructureChecks {

    /** What the checks must ask the caller. */
    public interface Lookups {
        /** True when a quest with this id is loaded on the server. */
        boolean questExists(String questId);

        /**
         * True when a quest with this id is stored, loaded or not (#2904). A stored quest that is not
         * loaded is usually switched off in the server config.
         */
        default boolean questStored(String questId) {
            return questExists(questId);
        }

        /** True when the running server meets the requirement of a type. */
        boolean available(Requirement requirement);
    }

    /** Lookups for a caller with no server: every quest exists and every type is available. */
    public static final Lookups NO_SERVER = new Lookups() {
        @Override
        public boolean questExists(String questId) {
            return true;
        }

        @Override
        public boolean available(Requirement requirement) {
            return true;
        }
    };

    private static final Set<String> STATE_KEYS = Set.of("advance_state", "required_state", "fail_state");
    private static final Set<QuestState> BUCKETS = EnumSet.of(QuestState.NOT_STARTED, QuestState.TRIGGER_FOUND,
        QuestState.QUEST_ACTIVE, QuestState.OBJECTIVE_FOUND);

    private QuestStructureChecks() {
    }

    /**
     * Checks one definition.
     *
     * @param quest   the definition, with its rewards and journal rows
     * @param lookups what the checks ask the caller
     * @return the findings, in the order: quest, components, state mapping, prerequisites, rewards, journal
     */
    public static List<QuestFinding> check(QuestDTO quest, Lookups lookups) {
        List<QuestFinding> out = new ArrayList<>();
        Map<String, Object> metadata = quest.metadata();

        if (quest.name() == null || quest.name().isBlank()) {
            out.add(QuestFinding.blocker(QuestFinding.SCOPE_QUEST, null, "name", Code.MISSING_KEY,
                "the quest has no name"));
        }
        checkQuestKeys(metadata, out);

        Map<String, Map<?, ?>> components = checkComponents(metadata, lookups, out);
        checkStateMapping(metadata, components, out);
        checkPrerequisites(quest, lookups, out);
        checkRewards(quest.rewards(), null, out);
        checkJournal(quest.objectives(), out);
        return out;
    }

    /** True when the list has no BLOCKER. */
    public static boolean isValid(List<QuestFinding> findings) {
        for (QuestFinding f : findings) {
            if (f.severity() == QuestFinding.Severity.BLOCKER) return false;
        }
        return true;
    }

    // ── quest level ─────────────────────────────────────────────────────────────────────────────

    private static void checkQuestKeys(Map<String, Object> metadata, List<QuestFinding> out) {
        Set<String> known = new HashSet<>();
        for (KeySpec k : QuestSchemaRegistry.questKeys()) {
            known.add(k.name());
        }
        for (String key : metadata.keySet()) {
            if (!known.contains(key)) {
                out.add(QuestFinding.warning(QuestFinding.SCOPE_QUEST, null, key, Code.UNKNOWN_KEY,
                    "the engine does not read the quest key '" + key + "'"));
            }
        }

        // The engine's own parsers report these; each falls back to a default, so they warn only.
        List<String> problems = new ArrayList<>(QuestNotifyPolicy.problems(metadata));
        WaypointParser.parseAll(metadata, problems);
        for (String problem : problems) {
            out.add(QuestFinding.warning(QuestFinding.SCOPE_QUEST, null, null, Code.BAD_VALUE, problem));
        }

        for (String world : QuestWorldRequirements.undeclared(metadata)) {
            out.add(QuestFinding.warning(QuestFinding.SCOPE_QUEST, null, QuestWorldRequirements.KEY_REQUIRED_WORLDS,
                Code.WORLD_NOT_DECLARED, "world '" + world + "' is used by a component but is not in "
                    + "required_worlds - it is not activated when the quest loads"));
        }
        for (String world : QuestWorldRequirements.unusedDeclarations(metadata)) {
            out.add(QuestFinding.warning(QuestFinding.SCOPE_QUEST, null, QuestWorldRequirements.KEY_REQUIRED_WORLDS,
                Code.WORLD_DECLARED_UNUSED, "world '" + world + "' is declared but no component uses it "
                    + "(it is activated for nothing)"));
        }
    }

    // ── components ──────────────────────────────────────────────────────────────────────────────

    private static Map<String, Map<?, ?>> checkComponents(Map<String, Object> metadata, Lookups lookups,
                                                           List<QuestFinding> out) {
        Map<String, Map<?, ?>> good = new LinkedHashMap<>();
        if (!(metadata.get("components") instanceof Map<?, ?> components) || components.isEmpty()) {
            out.add(QuestFinding.blocker(QuestFinding.SCOPE_QUEST, null, "components", Code.MISSING_KEY,
                "no component is defined - the quest can never advance"));
            return good;
        }
        for (Map.Entry<?, ?> entry : components.entrySet()) {
            String id = String.valueOf(entry.getKey());
            if (!(entry.getValue() instanceof Map<?, ?> config)) {
                out.add(QuestFinding.blocker(QuestFinding.SCOPE_COMPONENT, id, null, Code.BAD_VALUE,
                    "malformed component definition: it must be an object"));
                continue;
            }
            good.put(id, config);
            checkComponent(id, config, lookups, out);
        }
        return good;
    }

    /** The spec of a component config, or null when its type is missing or unknown. */
    public static ComponentSpec specOf(Map<?, ?> config) {
        String type = text(config.get("type"));
        if (type != null) {
            return QuestSchemaRegistry.triggerByName(type);
        }
        return QuestSchemaRegistry.objectiveByName(text(config.get("objective_type")));
    }

    private static void checkComponent(String id, Map<?, ?> config, Lookups lookups, List<QuestFinding> out) {
        String type = text(config.get("type"));
        String objectiveType = text(config.get("objective_type"));
        if (type == null && objectiveType == null) {
            out.add(QuestFinding.blocker(QuestFinding.SCOPE_COMPONENT, id, "type", Code.MISSING_KEY,
                "the component has neither 'type' (trigger) nor 'objective_type' (objective)"));
            return;
        }
        if (type != null && objectiveType != null) {
            out.add(QuestFinding.warning(QuestFinding.SCOPE_COMPONENT, id, "objective_type", Code.BAD_VALUE,
                "the component has both 'type' and 'objective_type' - it is built as the trigger " + type));
        }
        String idKey = type != null ? "type" : "objective_type";
        String name = type != null ? type : objectiveType;
        ComponentSpec spec = specOf(config);
        if (spec == null) {
            out.add(QuestFinding.blocker(QuestFinding.SCOPE_COMPONENT, id, idKey, Code.UNKNOWN_TYPE,
                "'" + name + "' is not a " + (type != null ? "trigger" : "objective") + " type of this build"));
            return;
        }
        if (!spec.isBuilt()) {
            out.add(QuestFinding.blocker(QuestFinding.SCOPE_COMPONENT, id, idKey, Code.TYPE_NOT_BUILT,
                name + " is not built - the component makes no listener and never fires"));
            return;
        }
        if (!lookups.available(spec.requirement())) {
            Requirement r = spec.requirement();
            out.add(QuestFinding.blocker(QuestFinding.SCOPE_COMPONENT, id, idKey, Code.TYPE_NOT_AVAILABLE,
                name + " needs " + r.plugin() + (r.minVersion() == null ? "" : " " + r.minVersion() + " or newer")
                    + " (" + r.what() + ") on this server - the component is skipped"));
        }

        Set<String> allowed = QuestSchemaRegistry.allowedKeys(spec);
        for (Object rawKey : config.keySet()) {
            String key = String.valueOf(rawKey);
            if (!allowed.contains(key)) {
                out.add(QuestFinding.warning(QuestFinding.SCOPE_COMPONENT, id, key, Code.UNKNOWN_KEY,
                    name + " ignores unknown config key '" + key + "'"));
                continue;
            }
            KeySpec keySpec = QuestSchemaRegistry.keyOf(spec, key);
            if (keySpec != null) {
                checkValue(id, name, keySpec, config.get(rawKey), out);
            }
        }
        for (KeySpec keySpec : spec.keys()) {
            if (keySpec.isRequired() && isBlank(config.get(keySpec.name()))) {
                out.add(QuestFinding.blocker(QuestFinding.SCOPE_COMPONENT, id, keySpec.name(), Code.MISSING_KEY,
                    name + " needs '" + keySpec.name() + "'"));
            }
        }
        checkConstraints(id, name, spec, config, out);

        Object onAdvance = config.get(OnAdvanceRewards.CONFIG_KEY);
        if (onAdvance != null) {
            List<String> problems = new ArrayList<>();
            List<RewardDTO> rewards = OnAdvanceRewards.parse(id, onAdvance, problems);
            for (String problem : problems) {
                out.add(QuestFinding.warning(QuestFinding.SCOPE_COMPONENT, id, OnAdvanceRewards.CONFIG_KEY,
                    Code.REWARD_BAD, problem));
            }
            checkRewards(rewards, id, out);
        }
    }

    private static void checkValue(String id, String typeName, KeySpec spec, Object value, List<QuestFinding> out) {
        if (value == null) return;
        String key = spec.name();
        if (STATE_KEYS.contains(key)) {
            if (!isState(String.valueOf(value))) {
                out.add(QuestFinding.blocker(QuestFinding.SCOPE_COMPONENT, id, key, Code.BAD_VALUE,
                    key + " '" + value + "' is not a quest state"));
            }
            return;
        }
        switch (spec.type()) {
            case KeySpec.ENUM -> {
                boolean found = false;
                for (String allowed : spec.values()) {
                    if (allowed.equalsIgnoreCase(String.valueOf(value).trim())) {
                        found = true;
                        break;
                    }
                }
                if (!found) {
                    out.add(QuestFinding.warning(QuestFinding.SCOPE_COMPONENT, id, key, Code.BAD_VALUE,
                        typeName + " " + key + " '" + value + "' is not one of " + spec.values()));
                }
            }
            case KeySpec.INT, KeySpec.DOUBLE -> {
                Double n = number(value);
                if (n == null) {
                    out.add(QuestFinding.warning(QuestFinding.SCOPE_COMPONENT, id, key, Code.BAD_VALUE,
                        typeName + " " + key + " '" + value + "' is not a number - the default is used"));
                } else if (spec.min() != null && n < spec.min().doubleValue()) {
                    out.add(QuestFinding.warning(QuestFinding.SCOPE_COMPONENT, id, key, Code.BAD_VALUE,
                        typeName + " " + key + " " + value + " is below " + spec.min()));
                }
            }
            case KeySpec.BOOL -> {
                if (!(value instanceof Boolean) && !"true".equalsIgnoreCase(String.valueOf(value))
                        && !"false".equalsIgnoreCase(String.valueOf(value))) {
                    out.add(QuestFinding.warning(QuestFinding.SCOPE_COMPONENT, id, key, Code.BAD_VALUE,
                        typeName + " " + key + " '" + value + "' is not true or false"));
                }
            }
            default -> checkNamedValue(id, typeName, spec, value, out);
        }
    }

    /**
     * A material or entity type that the server does not know (#2903). The engine parses such a name to
     * nothing and the component then never fires: "SIGN" is not a material, OAK_WALL_SIGN is.
     */
    private static void checkNamedValue(String id, String typeName, KeySpec spec, Object value,
                                        List<QuestFinding> out) {
        boolean material = "material".equals(spec.ref());
        boolean entity = "entity_type".equals(spec.ref());
        if (!material && !entity) return;
        List<Object> names = new ArrayList<>();
        if (value instanceof Map<?, ?> byName) {
            // COLLECT items: {SOUL_TORCH: 4, GHAST_TEAR: 1}. The names are the keys.
            names.addAll(byName.keySet());
        } else if (value instanceof java.util.Collection<?> many) {
            for (Object one : many) {
                if (one instanceof Map<?, ?> m) {
                    names.addAll(m.keySet());
                } else {
                    names.add(one);
                }
            }
        } else {
            // The action objectives also take "A,B" in one string.
            names.addAll(java.util.Arrays.asList(String.valueOf(value).split(",")));
        }
        for (Object raw : names) {
            String name = String.valueOf(raw).trim();
            if (name.isEmpty()) continue;
            if (material ? isMaterial(name) : isEntityType(name)) continue;
            out.add(QuestFinding.blocker(QuestFinding.SCOPE_COMPONENT, id, spec.name(), Code.BAD_VALUE,
                typeName + " " + spec.name() + " '" + name + "' is not a "
                    + (material ? "material" : "mob type") + " this server knows - the component cannot match it"));
        }
    }

    private static boolean isMaterial(String name) {
        try {
            return org.bukkit.Material.matchMaterial(name) != null
                || org.bukkit.Material.valueOf(name.toUpperCase(java.util.Locale.ROOT)) != null;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean isEntityType(String name) {
        try {
            org.bukkit.entity.EntityType.valueOf(name.toUpperCase(java.util.Locale.ROOT));
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    private static void checkConstraints(String id, String typeName, ComponentSpec spec, Map<?, ?> config,
                                         List<QuestFinding> out) {
        for (Map<String, Object> c : spec.constraints()) {
            String kind = String.valueOf(c.get("kind"));
            if (!(c.get("keys") instanceof List<?> rawKeys)) continue;
            List<String> keys = (List<String>) rawKeys;
            int set = 0;
            for (String k : keys) {
                if (!isBlank(config.get(k))) set++;
            }
            if ("all_or_none".equals(kind) && set > 0 && set < keys.size()) {
                out.add(QuestFinding.blocker(QuestFinding.SCOPE_COMPONENT, id, keys.get(0), Code.BAD_VALUE,
                    "partial coordinates - " + String.join("/", keys) + " must all be set or all be omitted"));
            } else if ("exactly_one".equals(kind) && set == 0) {
                out.add(QuestFinding.warning(QuestFinding.SCOPE_COMPONENT, id, keys.get(0), Code.MISSING_KEY,
                    typeName + " needs one of " + keys));
            } else if ("exactly_one".equals(kind) && set > 1) {
                out.add(QuestFinding.warning(QuestFinding.SCOPE_COMPONENT, id, keys.get(0), Code.BAD_VALUE,
                    typeName + " reads only one of " + keys + " - give exactly one"));
            }
        }
    }

    // ── state mapping ───────────────────────────────────────────────────────────────────────────

    private static void checkStateMapping(Map<String, Object> metadata, Map<String, Map<?, ?>> components,
                                          List<QuestFinding> out) {
        if (!(metadata.get("state_mapping") instanceof Map<?, ?> mapping) || mapping.isEmpty()) {
            out.add(QuestFinding.blocker(QuestFinding.SCOPE_STATE_MAPPING, null, "state_mapping", Code.MISSING_KEY,
                "state_mapping is missing - components register no listener and the quest never advances"));
            return;
        }
        Set<String> mapped = new LinkedHashSet<>();
        Map<QuestState, List<String>> buckets = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : mapping.entrySet()) {
            String stateName = String.valueOf(entry.getKey());
            List<String> ids = new ArrayList<>();
            if (entry.getValue() instanceof List<?> list) {
                for (Object item : list) ids.add(String.valueOf(item));
            } else if (entry.getValue() != null) {
                out.add(QuestFinding.blocker(QuestFinding.SCOPE_STATE_MAPPING, null, stateName, Code.BAD_VALUE,
                    "state_mapping." + stateName + " must be a list of component ids"));
                continue;
            }
            if (!isState(stateName)) {
                out.add(QuestFinding.blocker(QuestFinding.SCOPE_STATE_MAPPING, null, stateName, Code.BAD_VALUE,
                    "'" + stateName + "' is not a quest state - its components never listen"));
                continue;
            }
            QuestState state = QuestState.valueOf(stateName);
            if (!BUCKETS.contains(state) && !ids.isEmpty()) {
                out.add(QuestFinding.warning(QuestFinding.SCOPE_STATE_MAPPING, null, stateName, Code.BAD_VALUE,
                    stateName + " is an end state - components listed under it do not help the quest forward"));
            }
            buckets.put(state, ids);
            for (String id : ids) {
                mapped.add(id);
                if (!components.containsKey(id)) {
                    out.add(QuestFinding.warning(QuestFinding.SCOPE_STATE_MAPPING, id, stateName,
                        Code.STATE_LISTS_UNKNOWN_COMPONENT,
                        "state " + stateName + " lists '" + id + "', which is not a component"));
                }
            }
        }
        for (String id : components.keySet()) {
            if (!mapped.contains(id)) {
                out.add(QuestFinding.blocker(QuestFinding.SCOPE_STATE_MAPPING, id, null, Code.COMPONENT_IN_NO_STATE,
                    "component '" + id + "' is in no state - it will never fire"));
            }
        }
        if (!components.isEmpty() && !reachesCompleted(buckets, components)) {
            out.add(QuestFinding.blocker(QuestFinding.SCOPE_STATE_MAPPING, null, null, Code.NO_PATH_TO_COMPLETED,
                "no chain of components leads to COMPLETED - the quest cannot be finished"));
        }
    }

    /**
     * True when COMPLETED can be reached. The walk starts at NOT_STARTED, TRIGGER_FOUND and
     * QUEST_ACTIVE, because {@code /quest trigger}, {@code /quest start} and a QUEST_UNLOCK reward put a
     * player there with no component.
     */
    private static boolean reachesCompleted(Map<QuestState, List<String>> buckets, Map<String, Map<?, ?>> components) {
        Set<QuestState> seen = EnumSet.noneOf(QuestState.class);
        Deque<QuestState> todo = new ArrayDeque<>(List.of(QuestState.NOT_STARTED, QuestState.TRIGGER_FOUND,
            QuestState.QUEST_ACTIVE));
        while (!todo.isEmpty()) {
            QuestState state = todo.poll();
            if (!seen.add(state)) continue;
            if (state == QuestState.COMPLETED) return true;
            for (String id : buckets.getOrDefault(state, List.of())) {
                Map<?, ?> config = components.get(id);
                if (config == null) continue;
                for (QuestState target : targetsOf(config)) {
                    if (!seen.contains(target)) todo.add(target);
                }
            }
        }
        return false;
    }

    /** Every state a component can move the player to. */
    private static Set<QuestState> targetsOf(Map<?, ?> config) {
        Set<QuestState> out = EnumSet.noneOf(QuestState.class);
        ComponentSpec spec = specOf(config);
        String explicit = text(config.get("advance_state"));
        if (explicit != null && isState(explicit)) {
            out.add(QuestState.valueOf(explicit));
        } else if (spec != null && spec.defaultAdvanceState() != null) {
            out.add(QuestState.valueOf(spec.defaultAdvanceState()));
        }
        collectNestedStates(config.get("nodes"), out); // NPC_DIALOGUE: the options carry advance_state
        return out;
    }

    private static void collectNestedStates(Object node, Set<QuestState> out) {
        if (node instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if ("advance_state".equals(String.valueOf(e.getKey())) && isState(String.valueOf(e.getValue()))) {
                    out.add(QuestState.valueOf(String.valueOf(e.getValue())));
                } else {
                    collectNestedStates(e.getValue(), out);
                }
            }
        } else if (node instanceof List<?> list) {
            for (Object item : list) collectNestedStates(item, out);
        }
    }

    // ── prerequisites ───────────────────────────────────────────────────────────────────────────

    private static void checkPrerequisites(QuestDTO quest, Lookups lookups, List<QuestFinding> out) {
        for (String prereq : quest.prerequisites()) {
            if (prereq.equals(quest.questId())) {
                out.add(QuestFinding.blocker(QuestFinding.SCOPE_QUEST, null, "prerequisites",
                    Code.PREREQUISITE_UNKNOWN, "the quest is its own prerequisite - it can never start"));
            } else if (lookups.questExists(prereq)) {
                continue;
            } else if (lookups.questStored(prereq)) {
                // #2904: the quest is there but the server did not load it. A warning: it is a state
                // of the server (a config switch), not a defect of this definition.
                out.add(QuestFinding.warning(QuestFinding.SCOPE_QUEST, null, "prerequisites",
                    Code.PREREQUISITE_NOT_LOADED, "prerequisite '" + prereq + "' is a stored quest but is not "
                        + "loaded (switched off in the server config, or it failed to load) - this quest "
                        + "cannot start until that quest is loaded"));
            } else {
                out.add(QuestFinding.blocker(QuestFinding.SCOPE_QUEST, null, "prerequisites",
                    Code.PREREQUISITE_UNKNOWN, "prerequisite '" + prereq + "' is not a quest - this quest can "
                        + "never start"));
            }
        }
    }

    // ── rewards ─────────────────────────────────────────────────────────────────────────────────

    /**
     * @param componentId the component of an {@code on_advance} list, or null for the quest's own rewards
     */
    private static void checkRewards(List<RewardDTO> rewards, String componentId, List<QuestFinding> out) {
        if (componentId == null && (rewards == null || rewards.isEmpty())) {
            out.add(QuestFinding.warning(QuestFinding.SCOPE_REWARD, null, null, Code.NO_REWARDS,
                "no reward is configured"));
            return;
        }
        for (RewardDTO reward : rewards) {
            String id = componentId == null ? reward.rewardId() : componentId + "/" + reward.rewardId();
            int before = out.size();
            checkReward(id, reward, out);
            if (out.size() == before) {
                out.add(QuestFinding.ok(QuestFinding.SCOPE_REWARD, id, describe(reward)));
            }
        }
    }

    private static void checkReward(String id, RewardDTO reward, List<QuestFinding> out) {
        RewardType type = reward.type();
        RewardSpec spec = QuestSchemaRegistry.reward(type);
        String value = reward.value();
        if (spec == null) {
            out.add(QuestFinding.blocker(QuestFinding.SCOPE_REWARD, id, "type", Code.REWARD_BAD,
                type + " has no entry in the schema"));
            return;
        }
        Set<String> known = new HashSet<>();
        known.add(OnceRewards.METADATA_KEY);
        for (KeySpec k : spec.metadataKeys()) {
            known.add(k.name());
            if (k.isRequired() && isBlank(reward.metadata().get(k.name()))) {
                out.add(QuestFinding.blocker(QuestFinding.SCOPE_REWARD, id, k.name(), Code.REWARD_BAD,
                    type + " needs metadata." + k.name()));
            }
        }
        for (String key : reward.metadata().keySet()) {
            if (!known.contains(key)) {
                out.add(QuestFinding.warning(QuestFinding.SCOPE_REWARD, id, key, Code.UNKNOWN_KEY,
                    type + " does not read metadata." + key));
            }
        }
        String once = reward.metadata().get(OnceRewards.METADATA_KEY);
        if (once != null && !OnceRewards.isOnceServer(reward)) {
            out.add(QuestFinding.warning(QuestFinding.SCOPE_REWARD, id, OnceRewards.METADATA_KEY, Code.BAD_VALUE,
                "once '" + once + "' is not 'server' - it is ignored and the reward fires on every completion"));
        }

        if (type == RewardType.EXPERIENCE && value != null && !value.isBlank()
                && value.chars().allMatch(Character::isDigit)) {
            // value is the mode (points|levels) and amount is the quantity. An old quest with the number
            // in both columns pays what it says; a number in value only pays amount, which is the defect.
            boolean same = value.equals(String.valueOf(reward.amount()));
            String message = "grants " + reward.amount() + " xp - value is the mode (points or levels) and amount "
                + "is the quantity; value '" + value + "' reads as points";
            out.add(same
                ? QuestFinding.warning(QuestFinding.SCOPE_REWARD, id, "value", Code.REWARD_BAD, message)
                : QuestFinding.blocker(QuestFinding.SCOPE_REWARD, id, "value", Code.REWARD_BAD, message));
        }
        if (type == RewardType.COMMAND) {
            if (value == null || value.isBlank()) {
                out.add(QuestFinding.blocker(QuestFinding.SCOPE_REWARD, id, "value", Code.REWARD_BAD,
                    "COMMAND has no command"));
            } else if (CommandRewardRules.isRefused(value)) {
                out.add(QuestFinding.blocker(QuestFinding.SCOPE_REWARD, id, "value", Code.COMMAND_REFUSED,
                    "the engine refuses this command (it contains op, deop, stop or restart)"));
            }
        }
        if ((type == RewardType.ITEM || type == RewardType.LORE_ITEM || type == RewardType.PERMISSION
                || type == RewardType.DUNGEON_RESET || type == RewardType.REGION_FLAG || type == RewardType.TITLE)
                && (value == null || value.isBlank())
                && !(type == RewardType.PERMISSION && !isBlank(reward.metadata().get("permission")))) {
            out.add(QuestFinding.blocker(QuestFinding.SCOPE_REWARD, id, "value", Code.REWARD_BAD,
                type + " has no value"));
        }
    }

    private static String describe(RewardDTO reward) {
        if (reward.type() == RewardType.EXPERIENCE) {
            return reward.amount() + " " + (reward.value() == null ? "points" : reward.value());
        }
        return reward.type() + " " + (reward.value() == null ? "" : reward.value())
            + (reward.amount() > 1 ? " x" + reward.amount() : "");
    }

    // ── journal rows ────────────────────────────────────────────────────────────────────────────

    private static void checkJournal(List<ObjectiveDTO> rows, List<QuestFinding> out) {
        Set<String> seen = new HashSet<>();
        for (ObjectiveDTO row : rows) {
            if (!seen.add(row.objectiveId())) {
                out.add(QuestFinding.warning(QuestFinding.SCOPE_JOURNAL, row.objectiveId(), "objectiveId",
                    Code.BAD_VALUE, "two journal rows have the id '" + row.objectiveId() + "'"));
            }
        }
    }

    // ── helpers ─────────────────────────────────────────────────────────────────────────────────

    private static boolean isState(String name) {
        for (QuestState state : QuestState.values()) {
            if (state.name().equals(name)) return true;
        }
        return false;
    }

    private static boolean isBlank(Object value) {
        return value == null || String.valueOf(value).isBlank();
    }

    private static String text(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static Double number(Object value) {
        if (value instanceof Number n) return n.doubleValue();
        try {
            return Double.parseDouble(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** The predicate form of {@link Lookups#available}, for {@link QuestSchemaRegistry#toSchema}. */
    public static Predicate<Requirement> availability(Lookups lookups) {
        return lookups::available;
    }
}
