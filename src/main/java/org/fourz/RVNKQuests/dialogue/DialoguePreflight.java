package org.fourz.RVNKQuests.dialogue;

import org.fourz.RVNKQuests.data.dto.RewardDTO;
import org.fourz.RVNKQuests.data.dto.RewardType;
import org.fourz.RVNKQuests.dialogue.DialogueDefinition.Condition;
import org.fourz.RVNKQuests.dialogue.DialogueDefinition.Node;
import org.fourz.RVNKQuests.dialogue.DialogueDefinition.Option;
import org.fourz.RVNKQuests.quest.QuestState;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The {@code /quest debug preflight} checks of an {@code NPC_DIALOGUE} component (#2702, design 6.2),
 * as a pure function so it is unit-tested without a server. The NPC key check and the RVNKLore
 * lookups for {@code has_discovery} stay in the command (they need live services).
 */
public final class DialoguePreflight {

    public enum Level { BLOCKER, WARNING, OK }

    public record Finding(Level level, String detail) {
    }

    /** Live answers the checks need. */
    public interface Lookups {
        /** True when a quest with this id is loaded. */
        boolean questLoaded(String questId);

        /** Ids of other loaded quests with an NPC_DIALOGUE on this NPC key. */
        List<String> otherDialogueQuests(String npcKey);

        /** True when a Vault economy is registered. */
        boolean economyAvailable();
    }

    private DialoguePreflight() {
    }

    /**
     * @param questId      this quest
     * @param componentId  the component
     * @param config       the component config
     * @param stateMapping the quest's state_mapping (state name to component ids)
     */
    public static List<Finding> check(String questId, String componentId, Map<?, ?> config, Map<?, ?> stateMapping,
                                      Lookups lookups) {
        List<Finding> out = new ArrayList<>();

        List<String> buckets = buckets(componentId, stateMapping);
        if (buckets.size() > 1) {
            out.add(new Finding(Level.BLOCKER, "NPC_DIALOGUE is under more than one state (" + String.join(", ", buckets)
                + ") - it opens in the first only; use one component per state"));
        }
        QuestState state = QuestState.QUEST_ACTIVE;
        if (!buckets.isEmpty()) {
            try {
                state = QuestState.valueOf(buckets.get(0).toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                // the state_mapping check reports a bad state name
            }
        }

        Map<String, Object> cfg = new HashMap<>();
        config.forEach((k, v) -> cfg.put(String.valueOf(k), v));
        cfg.put("required_state", state.name());
        List<String> warnings = new ArrayList<>();
        DialogueDefinition def;
        try {
            def = DialogueParser.parse(componentId, cfg, state, warnings);
        } catch (IllegalArgumentException e) {
            out.add(new Finding(Level.BLOCKER, e.getMessage()));
            return out;
        }
        for (String w : warnings) {
            out.add(new Finding(Level.WARNING, w));
        }

        Set<String> reachable = reachable(def);
        for (String nodeId : def.nodes().keySet()) {
            if (!reachable.contains(nodeId)) {
                out.add(new Finding(Level.WARNING, "node '" + nodeId + "' cannot be reached from start '"
                    + def.start() + "'"));
            }
        }
        Set<String> stuck = new LinkedHashSet<>(reachable);
        stuck.removeAll(canExit(def));
        if (!stuck.isEmpty()) {
            out.add(new Finding(Level.WARNING, "loop with no way out: node(s) " + String.join(", ", stuck)
                + " never reach an end, an ending reply or an advance"));
        }

        for (Node node : def.nodes().values()) {
            if (!node.options().isEmpty() && node.options().stream().allMatch(DialoguePreflight::conditional)) {
                out.add(new Finding(Level.WARNING, "node '" + node.id() + "': every reply has a condition or a"
                    + " cost - a player can be left with no reply (the talk then ends after the lines)"));
            }
        }

        Set<String> missingQuests = new LinkedHashSet<>();
        boolean needsEconomy = false;
        for (Option o : def.allOptions()) {
            for (Condition c : o.conditions()) {
                if (c.questId() != null && !c.questId().equals(questId) && !lookups.questLoaded(c.questId())) {
                    missingQuests.add(c.questId());
                }
            }
            if (o.take().currency() > 0) needsEconomy = true;
            for (RewardDTO r : o.give()) {
                if (r.type() == RewardType.CURRENCY) needsEconomy = true;
            }
        }
        for (String q : missingQuests) {
            out.add(new Finding(Level.WARNING, "a condition names quest '" + q + "', which is not loaded"
                + " (quest_done or <quest>:<flag> never holds)"));
        }
        if (needsEconomy && !lookups.economyAvailable()) {
            out.add(new Finding(Level.BLOCKER, "a reply takes or gives currency, but no Vault economy is registered"
                + " - a currency cost hides its reply"));
        }

        String key = config.get("npc_key") == null ? null
            : org.fourz.RVNKQuests.npc.NpcKeyRules.normalize(String.valueOf(config.get("npc_key")));
        if (key != null) {
            List<String> others = lookups.otherDialogueQuests(key);
            if (!others.isEmpty()) {
                out.add(new Finding(Level.WARNING, "NPC '" + key + "' also has a conversation in "
                    + String.join(", ", others) + " - one click opens only one (higher state, then quest id)"));
            }
        }

        out.add(new Finding(Level.OK, "NPC_DIALOGUE " + def.nodes().size() + " node(s), " + def.allOptions().size()
            + " reply(ies), opens in " + state + ", start '" + def.start() + "'"));
        return out;
    }

    /** The lore ids every {@code has_discovery} names, for the command's RVNKLore lookup. */
    public static Set<String> loreIds(Map<?, ?> config, QuestState state) {
        Set<String> out = new LinkedHashSet<>();
        Map<String, Object> cfg = new HashMap<>();
        config.forEach((k, v) -> cfg.put(String.valueOf(k), v));
        try {
            DialogueDefinition def = DialogueParser.parse("?", cfg, state, null);
            for (Option o : def.allOptions()) {
                for (Condition c : o.conditions()) {
                    if (c.kind() == Condition.Kind.HAS_DISCOVERY) out.add(c.value());
                }
            }
        } catch (IllegalArgumentException ignored) {
            // reported by check()
        }
        return out;
    }

    /** The state_mapping states whose list holds the component. */
    static List<String> buckets(String componentId, Map<?, ?> stateMapping) {
        List<String> out = new ArrayList<>();
        if (stateMapping == null) return out;
        for (Map.Entry<?, ?> e : stateMapping.entrySet()) {
            if (e.getValue() instanceof List<?> list && list.stream().anyMatch(i -> componentId.equals(String.valueOf(i)))) {
                out.add(String.valueOf(e.getKey()));
            } else if (componentId.equals(String.valueOf(e.getValue()))) {
                out.add(String.valueOf(e.getKey()));
            }
        }
        return out;
    }

    private static boolean conditional(Option o) {
        return !o.conditions().isEmpty() || !o.take().isEmpty();
    }

    /** Nodes reachable from start by goto. */
    static Set<String> reachable(DialogueDefinition def) {
        Set<String> seen = new LinkedHashSet<>();
        Deque<String> todo = new ArrayDeque<>();
        todo.add(def.start());
        while (!todo.isEmpty()) {
            String id = todo.poll();
            Node node = def.node(id);
            if (node == null || !seen.add(id)) continue;
            for (Option o : node.options()) {
                if (o.gotoNode() != null) todo.add(o.gotoNode());
            }
        }
        return seen;
    }

    /** Nodes from which an end node, an ending reply or an advancing reply can be reached. */
    static Set<String> canExit(DialogueDefinition def) {
        Set<String> exit = new LinkedHashSet<>();
        for (Node node : def.nodes().values()) {
            if (node.isEnd() || node.options().stream().anyMatch(o -> o.ends() || o.advanceState() != null)) {
                exit.add(node.id());
            }
        }
        boolean changed = true;
        while (changed) {
            changed = false;
            for (Node node : def.nodes().values()) {
                if (exit.contains(node.id())) continue;
                if (node.options().stream().anyMatch(o -> exit.contains(o.gotoNode()))) {
                    exit.add(node.id());
                    changed = true;
                }
            }
        }
        return exit;
    }
}
