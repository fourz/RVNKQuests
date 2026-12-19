package org.fourz.RVNKQuests.dialogue;

import org.fourz.RVNKQuests.data.dto.RewardDTO;
import org.fourz.RVNKQuests.dialogue.DialogueDefinition.Condition;
import org.fourz.RVNKQuests.dialogue.DialogueDefinition.Node;
import org.fourz.RVNKQuests.dialogue.DialogueDefinition.Option;
import org.fourz.RVNKQuests.dialogue.DialogueDefinition.Take;
import org.fourz.RVNKQuests.dialogue.DialogueDefinition.TakeItem;
import org.fourz.RVNKQuests.objective.generic.DeliverItemMatch;
import org.fourz.RVNKQuests.quest.QuestState;
import org.fourz.RVNKQuests.reward.OnAdvanceRewards;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Reads the {@code nodes} tree of an {@code NPC_DIALOGUE} component (#2702) into a
 * {@link DialogueDefinition}.
 *
 * <p><b>Errors</b> (docs/design/npc-dialogue.md section 6.1) are collected and thrown together as one
 * {@link IllegalArgumentException}. The component factory records it, {@code quest validate} marks the
 * quest INVALID, and {@code quest component add} refuses the config. <b>Warnings</b> (unknown keys,
 * skipped {@code give} entries, size limits) go to the list the caller passes; the quest still loads.</p>
 *
 * <p>No Bukkit server is needed: item types resolve through {@code Material.matchMaterial}, and
 * everything else is plain maps, so the parser is unit-tested directly.</p>
 */
public final class DialogueParser {

    public static final String TYPE_NAME = "NPC_DIALOGUE";

    /** Option ids: what {@code /quest say} takes. */
    public static final Pattern OPTION_ID = Pattern.compile("[a-z0-9_-]{1,24}");
    /** Author flag names. Engine flags start with {@code ~} and so can never collide. */
    public static final Pattern FLAG_NAME = Pattern.compile("[a-z0-9_]{1,32}");

    public static final int MAX_NPC_LINES = 4;
    public static final int MAX_OPTIONS = 6;
    public static final int MAX_OPTION_TEXT = 100;
    public static final int MIN_TIMEOUT = 10;
    public static final int MAX_TIMEOUT = 600;

    /** Keys a component may carry. {@code required_state} is injected by the factory. */
    public static final Set<String> COMPONENT_KEYS = Set.of(
        "objective_type", "npc_key", "click", "requires_path", "start", "timeout_seconds", "max_distance",
        "description", "nodes", "required_state", "waypoint", OnAdvanceRewards.CONFIG_KEY);
    public static final Set<String> NODE_KEYS = Set.of("npc", "options");
    public static final Set<String> OPTION_KEYS = Set.of(
        "id", "text", "if", "locked_text", "goto", "end", "sets_path", "advance_state", "set_flag",
        "clear_flag", "give", "take");
    public static final Set<String> TAKE_KEYS = Set.of("items", "currency");

    private DialogueParser() {
    }

    /**
     * @param componentId    the component id, for messages and default reward ids
     * @param config         the component config
     * @param componentState the component's state_mapping state (its {@code required_state})
     * @param warnings       receives one line per warning; may be null
     * @return the definition
     * @throws IllegalArgumentException with every structural error, joined by "; "
     */
    public static DialogueDefinition parse(String componentId, Map<String, Object> config,
                                           QuestState componentState, List<String> warnings) {
        List<String> warn = warnings != null ? warnings : new ArrayList<>();
        List<String> errors = new ArrayList<>();
        String cid = componentId == null ? "?" : componentId;

        for (String key : config.keySet()) {
            if (!COMPONENT_KEYS.contains(key)) {
                warn.add(TYPE_NAME + " '" + cid + "' ignores unknown key '" + key + "'");
            }
        }

        int timeout = intOf(config.get("timeout_seconds"), DialogueDefinition.DEFAULT_TIMEOUT_SECONDS);
        if (timeout < MIN_TIMEOUT || timeout > MAX_TIMEOUT) {
            int clamped = Math.max(MIN_TIMEOUT, Math.min(MAX_TIMEOUT, timeout));
            warn.add(TYPE_NAME + " '" + cid + "' timeout_seconds " + timeout + " is outside "
                + MIN_TIMEOUT + ".." + MAX_TIMEOUT + " - using " + clamped);
            timeout = clamped;
        }
        double maxDistance = doubleOf(config.get("max_distance"), DialogueDefinition.DEFAULT_MAX_DISTANCE);
        if (maxDistance < 0) {
            warn.add(TYPE_NAME + " '" + cid + "' max_distance " + maxDistance + " is negative - using "
                + DialogueDefinition.DEFAULT_MAX_DISTANCE);
            maxDistance = DialogueDefinition.DEFAULT_MAX_DISTANCE;
        }

        Object nodesRaw = config.get("nodes");
        if (!(nodesRaw instanceof Map<?, ?> nodeMap) || nodeMap.isEmpty()) {
            throw new IllegalArgumentException(TYPE_NAME + " '" + cid + "' needs a non-empty 'nodes' map");
        }
        String start = text(config.get("start"));
        if (start == null || start.isBlank()) {
            errors.add("'start' is missing");
        } else if (!nodeMap.containsKey(start)) {
            errors.add("start '" + start + "' is not a node id");
        }

        Map<String, Node> nodes = new LinkedHashMap<>();
        Set<String> optionIds = new HashSet<>();
        for (Map.Entry<?, ?> e : nodeMap.entrySet()) {
            String nodeId = String.valueOf(e.getKey());
            Node node = parseNode(cid, nodeId, e.getValue(), nodeMap.keySet(), componentState, optionIds,
                errors, warn);
            if (node != null) nodes.put(nodeId, node);
        }

        if (!errors.isEmpty()) {
            throw new IllegalArgumentException(TYPE_NAME + " '" + cid + "': " + String.join("; ", errors));
        }
        // An advancing reply that leads to a node with replies: once the quest has moved on, those
        // replies cannot be chosen (the next say finds the state changed and ends the talk).
        for (Node node : nodes.values()) {
            for (Option o : node.options()) {
                Node next = o.gotoNode() == null ? null : nodes.get(o.gotoNode());
                if (o.advanceState() != null && next != null && !next.isEnd()) {
                    warn.add(TYPE_NAME + " '" + cid + "' option '" + o.id() + "' advances the quest and goes to node '"
                        + next.id() + "', which has replies - they cannot be chosen once the quest moves on;"
                        + " use an end node (no options)");
                }
            }
        }
        return new DialogueDefinition(start, timeout, maxDistance, java.util.Collections.unmodifiableMap(nodes));
    }

    private static Node parseNode(String cid, String nodeId, Object raw, Collection<?> nodeIds,
                                  QuestState componentState, Set<String> optionIds,
                                  List<String> errors, List<String> warn) {
        String where = "node '" + nodeId + "'";
        if (!(raw instanceof Map<?, ?> map)) {
            errors.add(where + " is not a map");
            return null;
        }
        for (Object key : map.keySet()) {
            if (!NODE_KEYS.contains(String.valueOf(key))) {
                warn.add(TYPE_NAME + " '" + cid + "' " + where + " ignores unknown key '" + key + "'");
            }
        }

        List<String> lines = stringList(map.get("npc"));
        if (lines.isEmpty()) {
            errors.add(where + " has no 'npc' lines");
        } else if (lines.size() > MAX_NPC_LINES) {
            warn.add(TYPE_NAME + " '" + cid + "' " + where + " has " + lines.size() + " npc lines (keep to "
                + MAX_NPC_LINES + ")");
        }

        List<Option> options = new ArrayList<>();
        Object optionsRaw = map.get("options");
        if (optionsRaw != null && !(optionsRaw instanceof List<?>)) {
            errors.add(where + " 'options' must be a list");
        } else if (optionsRaw instanceof List<?> list) {
            if (list.size() > MAX_OPTIONS) {
                warn.add(TYPE_NAME + " '" + cid + "' " + where + " has " + list.size() + " options (keep to "
                    + MAX_OPTIONS + "; /quest say <number> reaches the first " + MAX_OPTIONS + " only)");
            }
            for (int i = 0; i < list.size(); i++) {
                Option option = parseOption(cid, where + " option " + (i + 1), list.get(i), nodeIds,
                    componentState, optionIds, errors, warn);
                if (option != null) options.add(option);
            }
        }
        return new Node(nodeId, List.copyOf(lines), List.copyOf(options));
    }

    private static Option parseOption(String cid, String where, Object raw, Collection<?> nodeIds,
                                      QuestState componentState, Set<String> optionIds,
                                      List<String> errors, List<String> warn) {
        if (!(raw instanceof Map<?, ?> map)) {
            errors.add(where + " is not a map");
            return null;
        }
        Object idRaw = map.get("id");
        String id;
        if (idRaw instanceof Boolean b) {
            errors.add(where + " id reads as " + b + " (YAML turns bare yes/no/on/off into booleans) - quote it");
            return null;
        }
        id = text(idRaw);
        if (id == null) {
            errors.add(where + " has no id");
            return null;
        }
        if ("true".equals(id) || "false".equals(id)) {
            errors.add(where + " id '" + id + "' reads as a boolean - quote it and pick another word");
            return null;
        }
        if (!OPTION_ID.matcher(id).matches()) {
            errors.add(where + " id '" + id + "' must match " + OPTION_ID.pattern());
            return null;
        }
        where = "option '" + id + "'";
        if (!optionIds.add(id)) {
            errors.add(where + " is not unique in the component");
        }
        if (id.chars().allMatch(Character::isDigit)) {
            warn.add(TYPE_NAME + " '" + cid + "' " + where + " is all digits; /quest say <number> picks by"
                + " place, so an id like this is easy to confuse");
        }
        for (Object key : map.keySet()) {
            if (!OPTION_KEYS.contains(String.valueOf(key))) {
                warn.add(TYPE_NAME + " '" + cid + "' " + where + " ignores unknown key '" + key + "'");
            }
        }

        String text = text(map.get("text"));
        if (text == null || text.isBlank()) {
            errors.add(where + " has no text");
            text = id;
        } else if (text.length() > MAX_OPTION_TEXT) {
            warn.add(TYPE_NAME + " '" + cid + "' " + where + " text is " + text.length() + " characters (keep to "
                + MAX_OPTION_TEXT + ")");
        }

        String gotoNode = text(map.get("goto"));
        boolean end = Boolean.TRUE.equals(map.get("end")) || "true".equalsIgnoreCase(text(map.get("end")));
        if (gotoNode != null && end) {
            errors.add(where + " has both goto and end: true");
        }
        if (gotoNode != null && !nodeIds.contains(gotoNode)) {
            errors.add(where + " goto '" + gotoNode + "' is not a node id");
        }

        QuestState advance = null;
        String advanceRaw = text(map.get("advance_state"));
        if (advanceRaw != null) {
            advance = advanceState(where, advanceRaw, componentState, errors);
        }

        List<String> setFlags = flags(where, "set_flag", map.get("set_flag"), errors);
        List<String> clearFlags = flags(where, "clear_flag", map.get("clear_flag"), errors);

        List<Condition> conditions = conditions(where, map.get("if"), errors);

        List<RewardDTO> give = List.of();
        if (map.get("give") != null) {
            List<String> giveProblems = new ArrayList<>();
            give = OnAdvanceRewards.parse(cid + "." + id, map.get("give"), giveProblems);
            for (String p : giveProblems) {
                warn.add(TYPE_NAME + " '" + cid + "' " + where + " give: " + p);
            }
        }

        Take take = take(where, map.get("take"), errors, warn, cid);

        String locked = text(map.get("locked_text"));
        if (locked != null && locked.isBlank()) locked = null;
        String setsPath = text(map.get("sets_path"));
        if (setsPath != null && setsPath.isBlank()) setsPath = null;

        return new Option(id, text, List.copyOf(conditions), locked, gotoNode, setsPath, advance,
            List.copyOf(setFlags), List.copyOf(clearFlags), List.copyOf(give), take);
    }

    /** advance_state rules (6.1): a real, later state; under NOT_STARTED only the start edge. */
    private static QuestState advanceState(String where, String raw, QuestState componentState, List<String> errors) {
        QuestState state;
        try {
            state = QuestState.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            errors.add(where + " advance_state '" + raw + "' is not a quest state");
            return null;
        }
        int to = rank(state);
        if (to < 0) {
            errors.add(where + " advance_state " + state + " is not on the quest progression");
            return null;
        }
        QuestState from = componentState != null ? componentState : QuestState.QUEST_ACTIVE;
        int fromRank = rank(from);
        if (fromRank >= 0 && to <= fromRank) {
            errors.add(where + " advance_state " + state + " is not later than the component's state " + from);
            return null;
        }
        if (from == QuestState.NOT_STARTED && state != QuestState.TRIGGER_FOUND && state != QuestState.QUEST_ACTIVE) {
            errors.add(where + " advance_state " + state + " under NOT_STARTED must be TRIGGER_FOUND or"
                + " QUEST_ACTIVE, so the prerequisite and permission gates still run");
            return null;
        }
        return state;
    }

    /** Position on the linear progression; -1 for ABANDONED and PAUSED. Same as AbstractQuest. */
    static int rank(QuestState state) {
        return switch (state) {
            case NOT_STARTED -> 0;
            case TRIGGER_FOUND -> 1;
            case QUEST_ACTIVE -> 2;
            case OBJECTIVE_FOUND -> 3;
            case COMPLETED -> 4;
            case ABANDONED, PAUSED -> -1;
        };
    }

    private static List<String> flags(String where, String key, Object raw, List<String> errors) {
        List<String> out = new ArrayList<>();
        for (String flag : stringList(raw)) {
            if (flag.contains(":")) {
                errors.add(where + " " + key + " '" + flag + "' names another quest's flag - a reply writes only"
                    + " its own quest's flags");
            } else if (!FLAG_NAME.matcher(flag).matches()) {
                errors.add(where + " " + key + " '" + flag + "' must match " + FLAG_NAME.pattern());
            } else {
                out.add(flag);
            }
        }
        return out;
    }

    private static List<Condition> conditions(String where, Object raw, List<String> errors) {
        List<Condition> out = new ArrayList<>();
        if (raw == null) return out;
        List<?> entries = raw instanceof List<?> l ? l : List.of(raw);
        for (Object entry : entries) {
            if (!(entry instanceof Map<?, ?> m) || m.isEmpty()) {
                errors.add(where + " 'if' entries must be maps such as {has_flag: name}");
                continue;
            }
            for (Map.Entry<?, ?> c : m.entrySet()) {
                Condition parsed = condition(where, String.valueOf(c.getKey()), c.getValue(), errors);
                if (parsed != null) out.add(parsed);
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Condition condition(String where, String key, Object value, List<String> errors) {
        Condition.Kind kind = Condition.Kind.fromKey(key);
        if (kind == null) {
            errors.add(where + " unknown condition '" + key + "'");
            return null;
        }
        switch (kind) {
            case HAS_ITEM, LACKS_ITEM -> {
                if (!(value instanceof Map<?, ?> m)) {
                    errors.add(where + " " + key + " needs a map such as {item_type: GLOWSTONE_DUST, amount: 4}");
                    return null;
                }
                Map<String, Object> cfg = new HashMap<>();
                m.forEach((k, v) -> cfg.put(String.valueOf(k), wholeNumber(v)));
                DeliverItemMatch match = itemMatch(where + " " + key, cfg, errors);
                int amount = intOf(cfg.get("amount"), 1);
                if (amount < 1) {
                    errors.add(where + " " + key + " amount must be 1 or more");
                    return null;
                }
                return match == null ? null : new Condition(kind, match, amount, null, null);
            }
            case HAS_FLAG, LACKS_FLAG -> {
                String raw = text(value);
                if (raw == null) {
                    errors.add(where + " " + key + " needs a flag name");
                    return null;
                }
                String quest = null;
                String flag = raw.trim();
                int colon = flag.indexOf(':');
                if (colon >= 0) {
                    quest = flag.substring(0, colon).trim();
                    flag = flag.substring(colon + 1).trim();
                    if (quest.isEmpty()) {
                        errors.add(where + " " + key + " '" + raw + "' has an empty quest id");
                        return null;
                    }
                }
                if (!FLAG_NAME.matcher(flag).matches()) {
                    errors.add(where + " " + key + " '" + raw + "' flag must match " + FLAG_NAME.pattern());
                    return null;
                }
                return new Condition(kind, null, 0, quest, flag);
            }
            case HAS_DISCOVERY, QUEST_DONE, PATH -> {
                String raw = text(value);
                if (raw == null || raw.isBlank()) {
                    errors.add(where + " " + key + " needs a value");
                    return null;
                }
                String v = raw.trim();
                return new Condition(kind, null, 0, kind == Condition.Kind.QUEST_DONE ? v : null, v);
            }
            default -> {
                return null;
            }
        }
    }

    private static Take take(String where, Object raw, List<String> errors, List<String> warn, String cid) {
        if (raw == null) return Take.NONE;
        if (!(raw instanceof Map<?, ?> map)) {
            errors.add(where + " 'take' must be a map with items: and/or currency:");
            return Take.NONE;
        }
        for (Object key : map.keySet()) {
            if (!TAKE_KEYS.contains(String.valueOf(key))) {
                warn.add(TYPE_NAME + " '" + cid + "' " + where + " take ignores unknown key '" + key + "'");
            }
        }
        List<TakeItem> items = new ArrayList<>();
        Object itemsRaw = map.get("items");
        if (itemsRaw != null) {
            List<?> list = itemsRaw instanceof List<?> l ? l : List.of(itemsRaw);
            for (Object entry : list) {
                if (!(entry instanceof Map<?, ?> m)) {
                    errors.add(where + " take.items entries must be maps such as {item_type: X, amount: 1}");
                    continue;
                }
                Map<String, Object> cfg = new HashMap<>();
                m.forEach((k, v) -> cfg.put(String.valueOf(k), wholeNumber(v)));
                DeliverItemMatch match = itemMatch(where + " take", cfg, errors);
                int amount = intOf(cfg.get("amount"), 1);
                if (amount < 1) {
                    errors.add(where + " take amount must be 1 or more");
                    continue;
                }
                if (match != null) items.add(new TakeItem(match, amount));
            }
        }
        int currency = 0;
        if (map.get("currency") != null) {
            currency = intOf(map.get("currency"), 0);
            if (currency < 1) {
                errors.add(where + " take.currency must be 1 or more");
                currency = 0;
            }
        }
        return new Take(List.copyOf(items), currency);
    }

    private static DeliverItemMatch itemMatch(String where, Map<String, Object> cfg, List<String> errors) {
        try {
            return DeliverItemMatch.from(cfg);
        } catch (IllegalArgumentException e) {
            String msg = e.getMessage() == null ? "bad item" : e.getMessage();
            if (msg.startsWith("DELIVER ")) msg = msg.substring("DELIVER ".length());
            errors.add(where + ": " + msg);
            return null;
        }
    }

    // ── value helpers (YAML arrives through Gson: numbers are doubles) ──────────────

    static String text(Object raw) {
        if (raw == null) return null;
        if (raw instanceof Double d && d == Math.rint(d) && !d.isInfinite()) {
            return String.valueOf(d.longValue());
        }
        if (raw instanceof Float f && f == Math.rint(f) && !f.isInfinite()) {
            return String.valueOf(f.longValue());
        }
        return String.valueOf(raw);
    }

    /** A whole-number double from Gson as an Integer, so lore_item_id 12.0 reads as 12. */
    private static Object wholeNumber(Object v) {
        if (v instanceof Double d && d == Math.rint(d) && !d.isInfinite() && Math.abs(d) < Integer.MAX_VALUE) {
            return d.intValue();
        }
        return v;
    }

    static List<String> stringList(Object raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        if (raw instanceof Collection<?> c) {
            for (Object o : c) {
                String s = text(o);
                if (s != null && !s.isBlank()) out.add(s);
            }
        } else {
            String s = text(raw);
            if (s != null && !s.isBlank()) out.add(s);
        }
        return out;
    }

    static int intOf(Object raw, int fallback) {
        if (raw instanceof Number n) return n.intValue();
        if (raw != null) {
            try {
                return (int) Double.parseDouble(String.valueOf(raw).trim());
            } catch (NumberFormatException ignored) {
                // fallback
            }
        }
        return fallback;
    }

    static double doubleOf(Object raw, double fallback) {
        if (raw instanceof Number n) return n.doubleValue();
        if (raw != null) {
            try {
                return Double.parseDouble(String.valueOf(raw).trim());
            } catch (NumberFormatException ignored) {
                // fallback
            }
        }
        return fallback;
    }
}
