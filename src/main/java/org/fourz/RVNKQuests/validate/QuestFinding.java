package org.fourz.RVNKQuests.validate;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One result line of a quest check (#2887). It is data: the REST route sends it as JSON, and the
 * commands print it.
 *
 * @param severity  how much it matters
 * @param scope     {@code quest}, {@code state_mapping}, {@code component}, {@code reward} or {@code journal}
 * @param component the component id or the reward id, or null
 * @param key       the config key, or null
 * @param code      a stable upper-case id (see {@link Code})
 * @param message   one line for a person
 */
public record QuestFinding(Severity severity, String scope, String component, String key, String code,
                           String message) {

    /** Worst first. {@link #UNVERIFIED} is not a failure: it could not be read. */
    public enum Severity {
        BLOCKER, WARNING, UNVERIFIED, OK
    }

    public static final String SCOPE_QUEST = "quest";
    public static final String SCOPE_STATE_MAPPING = "state_mapping";
    public static final String SCOPE_COMPONENT = "component";
    public static final String SCOPE_REWARD = "reward";
    public static final String SCOPE_JOURNAL = "journal";

    /** The finding codes. The website groups by them and the tests assert on them; never rename one. */
    public static final class Code {
        public static final String OK = "OK";
        public static final String UNKNOWN_KEY = "UNKNOWN_KEY";
        public static final String MISSING_KEY = "MISSING_KEY";
        public static final String BAD_VALUE = "BAD_VALUE";
        public static final String UNKNOWN_TYPE = "UNKNOWN_TYPE";
        public static final String TYPE_NOT_BUILT = "TYPE_NOT_BUILT";
        public static final String TYPE_NOT_AVAILABLE = "TYPE_NOT_AVAILABLE";
        public static final String COMPONENT_IN_NO_STATE = "COMPONENT_IN_NO_STATE";
        public static final String STATE_LISTS_UNKNOWN_COMPONENT = "STATE_LISTS_UNKNOWN_COMPONENT";
        public static final String NO_PATH_TO_COMPLETED = "NO_PATH_TO_COMPLETED";
        public static final String PREREQUISITE_UNKNOWN = "PREREQUISITE_UNKNOWN";
        /** A prerequisite that is a stored quest but is not loaded, for example switched off in config.yml (#2904). */
        public static final String PREREQUISITE_NOT_LOADED = "PREREQUISITE_NOT_LOADED";
        public static final String NPC_KEY_UNKNOWN = "NPC_KEY_UNKNOWN";
        public static final String WORLD_UNKNOWN = "WORLD_UNKNOWN";
        public static final String WORLD_NOT_ACTIVE = "WORLD_NOT_ACTIVE";
        public static final String WORLD_NOT_DECLARED = "WORLD_NOT_DECLARED";
        public static final String WORLD_DECLARED_UNUSED = "WORLD_DECLARED_UNUSED";
        public static final String BLOCK_MISMATCH = "BLOCK_MISMATCH";
        public static final String CHUNK_NOT_READABLE = "CHUNK_NOT_READABLE";
        public static final String LORE_ITEM_UNKNOWN = "LORE_ITEM_UNKNOWN";
        public static final String LORE_ENTRY_UNKNOWN = "LORE_ENTRY_UNKNOWN";
        public static final String DUNGEON_UNKNOWN = "DUNGEON_UNKNOWN";
        public static final String REGION_UNKNOWN = "REGION_UNKNOWN";
        public static final String SKYSTACK_UNKNOWN = "SKYSTACK_UNKNOWN";
        public static final String DIALOGUE_BAD = "DIALOGUE_BAD";
        public static final String REWARD_BAD = "REWARD_BAD";
        public static final String NO_REWARDS = "NO_REWARDS";
        public static final String COMMAND_REFUSED = "COMMAND_REFUSED";
        public static final String CONSTRUCTION_FAILED = "CONSTRUCTION_FAILED";
        public static final String NOT_CHECKED = "NOT_CHECKED";

        private Code() {
        }
    }

    public static QuestFinding blocker(String scope, String component, String key, String code, String message) {
        return new QuestFinding(Severity.BLOCKER, scope, component, key, code, message);
    }

    public static QuestFinding warning(String scope, String component, String key, String code, String message) {
        return new QuestFinding(Severity.WARNING, scope, component, key, code, message);
    }

    public static QuestFinding unverified(String scope, String component, String key, String code, String message) {
        return new QuestFinding(Severity.UNVERIFIED, scope, component, key, code, message);
    }

    public static QuestFinding ok(String scope, String component, String message) {
        return new QuestFinding(Severity.OK, scope, component, null, Code.OK, message);
    }

    /** The subject of the line in the command report: the component or reward id, else the scope. */
    public String subject() {
        if (component == null) return scope;
        return SCOPE_REWARD.equals(scope) ? "reward " + component : component;
    }

    /** The JSON shape of the contract. {@code component} and {@code key} are present and may be null. */
    public Map<String, Object> toMap() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("severity", severity.name());
        out.put("scope", scope);
        out.put("component", component);
        out.put("key", key);
        out.put("code", code);
        out.put("message", message);
        return out;
    }
}
