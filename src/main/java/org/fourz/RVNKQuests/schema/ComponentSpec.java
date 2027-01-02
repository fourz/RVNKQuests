package org.fourz.RVNKQuests.schema;

import org.bukkit.event.Listener;
import org.fourz.RVNKQuests.RVNKQuests;
import org.fourz.RVNKQuests.quest.DataDrivenQuest;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * One trigger type or objective type: what the schema endpoint says about it, and how the
 * component factory builds it (#2887). Both come from this one object, so they cannot drift.
 */
public final class ComponentSpec {

    /** Trigger (id key {@code type}) or objective (id key {@code objective_type}). */
    public enum Kind {
        TRIGGER("trigger", "type"),
        OBJECTIVE("objective", "objective_type");

        private final String wire;
        private final String idKey;

        Kind(String wire, String idKey) {
            this.wire = wire;
            this.idKey = idKey;
        }

        public String wire() {
            return wire;
        }

        public String idKey() {
            return idKey;
        }
    }

    /** What a type needs on the running server. The factory logs the reason and skips the component. */
    public enum Requirement {
        NONE(null, null, null),
        NPC("RVNKCore", "1.5.99-alpha", "NPC bridge"),
        DUNGEON("RVNKCore", "1.5.112-alpha", "dungeon contract"),
        REGION("RVNKCore", "1.5.100-alpha", "region tool"),
        SKYSTACK("RVNKWorlds", null, "sky-stack events");

        private final String plugin;
        private final String minVersion;
        private final String what;

        Requirement(String plugin, String minVersion, String what) {
            this.plugin = plugin;
            this.minVersion = minVersion;
            this.what = what;
        }

        public String plugin() {
            return plugin;
        }

        public String minVersion() {
            return minVersion;
        }

        public String what() {
            return what;
        }

        /** The {@code requires} object of the contract, or null for {@link #NONE}. */
        public Map<String, Object> toMap() {
            if (this == NONE) return null;
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("plugin", plugin);
            out.put("minVersion", minVersion);
            out.put("what", what);
            return out;
        }

        /**
         * True when the running server can run a type with this requirement. It reads plugin state,
         * so call it on a server only; unit tests pass their own predicate to the registry.
         */
        public boolean isMetOnThisServer() {
            return switch (this) {
                case NONE -> true;
                case NPC -> org.fourz.RVNKQuests.npc.NpcApi.isPresent();
                case DUNGEON -> org.fourz.RVNKQuests.dungeon.DungeonApi.isPresent();
                case REGION -> org.fourz.RVNKQuests.region.RegionApi.isPresent()
                    && org.fourz.RVNKQuests.region.RegionLookup.reason().isEmpty();
                case SKYSTACK -> org.fourz.RVNKQuests.skystack.SkyStackBridge.isActive();
            };
        }
    }

    /** Builds the live listener of a component. */
    @FunctionalInterface
    public interface Builder {
        Listener build(RVNKQuests plugin, DataDrivenQuest quest, String componentId, Map<String, Object> config);
    }

    private final String type;
    private final Kind kind;
    private final String label;
    private final String help;
    private final Requirement requirement;
    private final String defaultAdvanceState;
    private final boolean advanceFeedback;
    private final boolean waypoint;
    private final boolean autoWaypoint;
    private final boolean paths;
    private final List<KeySpec> keys;
    private final List<Map<String, Object>> constraints;
    private final Builder builder;

    private ComponentSpec(String type, Kind kind, String label, String help, Requirement requirement,
                          String defaultAdvanceState, boolean advanceFeedback, boolean waypoint,
                          boolean autoWaypoint, boolean paths, List<KeySpec> keys,
                          List<Map<String, Object>> constraints, Builder builder) {
        this.type = type;
        this.kind = kind;
        this.label = label;
        this.help = help;
        this.requirement = requirement;
        this.defaultAdvanceState = defaultAdvanceState;
        this.advanceFeedback = advanceFeedback;
        this.waypoint = waypoint;
        this.autoWaypoint = autoWaypoint;
        this.paths = paths;
        this.keys = keys;
        this.constraints = constraints;
        this.builder = builder;
    }

    /** A type the factory builds. */
    public static ComponentSpec built(String type, Kind kind, String label, String help, String defaultAdvanceState,
                                      Builder builder) {
        return new ComponentSpec(type, kind, label, help, Requirement.NONE, defaultAdvanceState, false, true, false,
            false, List.of(), List.of(), builder);
    }

    /** A type in the enum that the factory does not build (CUSTOM). */
    public static ComponentSpec notBuilt(String type, Kind kind, String label, String help) {
        return new ComponentSpec(type, kind, label, help, Requirement.NONE, null, false, false, false, false,
            List.of(), List.of(), null);
    }

    public ComponentSpec requires(Requirement r) {
        return new ComponentSpec(type, kind, label, help, r, defaultAdvanceState, advanceFeedback, waypoint,
            autoWaypoint, paths, keys, constraints, builder);
    }

    /** The type sends {@code advance_message} and the other beat feedback keys. */
    public ComponentSpec feedback() {
        return new ComponentSpec(type, kind, label, help, requirement, defaultAdvanceState, true, waypoint,
            autoWaypoint, paths, keys, constraints, builder);
    }

    /** {@code waypoints: auto} gives this type a waypoint from its own coordinates. */
    public ComponentSpec autoWaypoint() {
        return new ComponentSpec(type, kind, label, help, requirement, defaultAdvanceState, advanceFeedback, waypoint,
            true, paths, keys, constraints, builder);
    }

    /** The type reads {@code requires_path} and {@code sets_path}. */
    public ComponentSpec paths() {
        return new ComponentSpec(type, kind, label, help, requirement, defaultAdvanceState, advanceFeedback, waypoint,
            autoWaypoint, true, keys, constraints, builder);
    }

    public ComponentSpec keys(KeySpec... list) {
        return new ComponentSpec(type, kind, label, help, requirement, defaultAdvanceState, advanceFeedback, waypoint,
            autoWaypoint, paths, List.of(list), constraints, builder);
    }

    public ComponentSpec constraint(String constraintKind, String field, Object value) {
        List<Map<String, Object>> next = new ArrayList<>(constraints);
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("kind", constraintKind);
        c.put(field, value);
        next.add(c);
        return new ComponentSpec(type, kind, label, help, requirement, defaultAdvanceState, advanceFeedback, waypoint,
            autoWaypoint, paths, keys, List.copyOf(next), builder);
    }

    /** {@code requires_key}: {@code key} is only read when {@code needs} is set. */
    public ComponentSpec requiresKey(String key, String needs) {
        List<Map<String, Object>> next = new ArrayList<>(constraints);
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("kind", "requires_key");
        c.put("key", key);
        c.put("needs", needs);
        next.add(c);
        return new ComponentSpec(type, kind, label, help, requirement, defaultAdvanceState, advanceFeedback, waypoint,
            autoWaypoint, paths, keys, List.copyOf(next), builder);
    }

    public String type() {
        return type;
    }

    public Kind kind() {
        return kind;
    }

    public boolean isBuilt() {
        return builder != null;
    }

    public Requirement requirement() {
        return requirement;
    }

    public String defaultAdvanceState() {
        return defaultAdvanceState;
    }

    public boolean supportsAdvanceFeedback() {
        return advanceFeedback;
    }

    public boolean supportsWaypoint() {
        return waypoint;
    }

    public boolean supportsPaths() {
        return paths;
    }

    /** The type's own keys, without the common keys. */
    public List<KeySpec> keys() {
        return keys;
    }

    public List<Map<String, Object>> constraints() {
        return constraints;
    }

    /** The own key with this name, or null. */
    public KeySpec key(String name) {
        for (KeySpec k : keys) {
            if (k.name().equals(name)) return k;
        }
        return null;
    }

    /**
     * Builds the live listener. Returns null for a type that is not built. The caller checks
     * {@link #requirement()} first.
     */
    public Listener build(RVNKQuests plugin, DataDrivenQuest quest, String componentId, Map<String, Object> config) {
        return builder == null ? null : builder.build(plugin, quest, componentId, config);
    }

    /** The "ComponentType" JSON shape of the contract. */
    public Map<String, Object> toMap(Predicate<Requirement> available) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("type", type);
        out.put("kind", kind.wire());
        out.put("idKey", kind.idKey());
        out.put("label", label);
        out.put("help", help);
        out.put("built", isBuilt());
        out.put("available", isBuilt() && available.test(requirement));
        out.put("requires", requirement.toMap());
        out.put("defaultAdvanceState", defaultAdvanceState);
        Map<String, Object> supports = new LinkedHashMap<>();
        supports.put("advanceFeedback", advanceFeedback);
        supports.put("onAdvance", isBuilt());
        supports.put("waypoint", waypoint);
        supports.put("autoWaypoint", autoWaypoint);
        supports.put("paths", paths);
        out.put("supports", supports);
        List<Map<String, Object>> keyMaps = new ArrayList<>();
        for (KeySpec k : keys) {
            keyMaps.add(k.toMap());
        }
        out.put("keys", keyMaps);
        out.put("constraints", constraints);
        return out;
    }
}
