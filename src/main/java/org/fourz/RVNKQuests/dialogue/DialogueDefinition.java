package org.fourz.RVNKQuests.dialogue;

import org.fourz.RVNKQuests.data.dto.RewardDTO;
import org.fourz.RVNKQuests.objective.generic.DeliverItemMatch;
import org.fourz.RVNKQuests.quest.QuestState;

import java.util.List;
import java.util.Map;

/**
 * The parsed, immutable conversation of one {@code NPC_DIALOGUE} component (#2702).
 *
 * <p>Built once by {@link DialogueParser} when the component is constructed. Sessions hold node and
 * option ids, never these objects, so a {@code /quest reload} cannot leave a session on an old tree.</p>
 *
 * @param start          the first node id
 * @param timeoutSeconds idle seconds before an open conversation closes (10 to 600)
 * @param maxDistance    blocks from the NPC allowed at {@code /quest say}; 0 turns the check off
 * @param nodes          node id to node, in file order
 */
public record DialogueDefinition(String start, int timeoutSeconds, double maxDistance, Map<String, Node> nodes) {

    /** Default idle time before a conversation closes. */
    public static final int DEFAULT_TIMEOUT_SECONDS = 120;
    /** Default distance check at {@code /quest say}. */
    public static final double DEFAULT_MAX_DISTANCE = 8.0;

    public Node node(String id) {
        return id == null ? null : nodes.get(id);
    }

    /** Every option of every node, in file order. */
    public List<Option> allOptions() {
        return nodes.values().stream().flatMap(n -> n.options().stream()).toList();
    }

    /**
     * One step of the conversation: what the NPC says, then the replies.
     *
     * @param npcLines lines the NPC says, {@code &} colours allowed
     * @param options  the replies; empty for an end node (the conversation closes after the lines)
     */
    public record Node(String id, List<String> npcLines, List<Option> options) {
        public boolean isEnd() {
            return options.isEmpty();
        }
    }

    /**
     * One reply.
     *
     * @param conditions   all must hold for the reply to show and to be chosen
     * @param lockedText   when set, a failed condition shows this grey line instead of hiding the reply
     * @param gotoNode     the next node, or null to close the conversation
     * @param setsPath     written to {@code path_choice}, or null
     * @param advanceState the state the quest moves to, or null for no move
     * @param give         rewards, delivered after the other effects
     * @param take         items and currency taken
     */
    public record Option(String id, String text, List<Condition> conditions, String lockedText, String gotoNode,
                         String setsPath, QuestState advanceState, List<String> setFlags, List<String> clearFlags,
                         List<RewardDTO> give, Take take) {

        public boolean ends() {
            return gotoNode == null;
        }

        public boolean hasEffects() {
            return setsPath != null || advanceState != null || !setFlags.isEmpty() || !clearFlags.isEmpty()
                || !give.isEmpty() || !take.isEmpty();
        }
    }

    /** What a reply costs: items (by {@link DeliverItemMatch}) and currency through Vault. */
    public record Take(List<TakeItem> items, int currency) {
        public static final Take NONE = new Take(List.of(), 0);

        public boolean isEmpty() {
            return items.isEmpty() && currency <= 0;
        }
    }

    /** One item cost. */
    public record TakeItem(DeliverItemMatch match, int amount) {
    }

    /**
     * One {@code if:} entry.
     *
     * @param kind    the test
     * @param item    the item for {@code has_item} / {@code lacks_item}; else null
     * @param amount  the count for item tests; else 0
     * @param questId the other quest for {@code <quest>:<flag>}, or the quest of {@code quest_done};
     *                null means this quest
     * @param value   the flag name, lore id or path
     */
    public record Condition(Kind kind, DeliverItemMatch item, int amount, String questId, String value) {

        public enum Kind {
            HAS_ITEM("has_item"),
            LACKS_ITEM("lacks_item"),
            HAS_DISCOVERY("has_discovery"),
            HAS_FLAG("has_flag"),
            LACKS_FLAG("lacks_flag"),
            QUEST_DONE("quest_done"),
            PATH("path");

            private final String key;

            Kind(String key) {
                this.key = key;
            }

            public String key() {
                return key;
            }

            /** The kind for a YAML key, or null. */
            public static Kind fromKey(String key) {
                for (Kind k : values()) {
                    if (k.key.equals(key)) return k;
                }
                return null;
            }
        }

        /** True when this test needs an asynchronous read (RVNKLore, quest progress). */
        public boolean isAsync() {
            return kind == Kind.HAS_DISCOVERY || kind == Kind.QUEST_DONE;
        }

        /** Short text for logs and preflight, e.g. {@code has_flag heard_name}. */
        public String describe() {
            String what = switch (kind) {
                case HAS_ITEM, LACKS_ITEM -> amount + "x " + item.describe();
                case HAS_FLAG, LACKS_FLAG -> questId == null ? value : questId + ":" + value;
                default -> value;
            };
            return kind.key() + " " + what;
        }
    }
}
