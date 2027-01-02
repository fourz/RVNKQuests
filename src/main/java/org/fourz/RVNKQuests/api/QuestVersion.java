package org.fourz.RVNKQuests.api;

import org.fourz.RVNKQuests.data.dto.ObjectiveDTO;
import org.fourz.RVNKQuests.data.dto.QuestDTO;
import org.fourz.RVNKQuests.data.dto.RewardDTO;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The {@code version} of a stored quest (#2887): a short hash of the definition row, the journal rows
 * and the rewards. It changes when any of them changes. Step 2 of the Quest Maker sends it back with a
 * save as the optimistic lock.
 *
 * <p>The text that is hashed has sorted keys and writes a whole number the same way whether the JSON
 * parser read it as 5 or as 5.0, so one stored quest has one version.</p>
 */
public final class QuestVersion {

    private QuestVersion() {
    }

    /** Eight hex characters. */
    public static String of(QuestDTO quest) {
        StringBuilder sb = new StringBuilder();
        sb.append(quest.questId()).append('\n').append(quest.name()).append('\n')
            .append(quest.description()).append('\n').append(quest.category()).append('\n')
            .append(quest.repeatable()).append('\n').append(quest.cooldownMinutes()).append('\n');
        canonical(quest.prerequisites(), sb);
        sb.append('\n');
        canonical(quest.metadata(), sb);
        for (ObjectiveDTO o : quest.objectives()) {
            sb.append("\nO|").append(o.objectiveId()).append('|').append(o.type()).append('|').append(o.target())
                .append('|').append(o.requiredAmount()).append('|').append(o.description()).append('|')
                .append(o.order()).append('|');
            canonical(o.metadata(), sb);
        }
        for (RewardDTO r : quest.rewards()) {
            sb.append("\nR|").append(r.rewardId()).append('|').append(r.type()).append('|').append(r.value())
                .append('|').append(r.amount()).append('|').append(r.description()).append('|');
            canonical(r.metadata(), sb);
        }
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 4; i++) {
                hex.append(String.format("%02x", hash[i]));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is part of every JDK", e);
        }
    }

    private static void canonical(Object value, StringBuilder sb) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> sorted = new TreeMap<>();
            for (Map.Entry<?, ?> e : map.entrySet()) {
                sorted.put(String.valueOf(e.getKey()), e.getValue());
            }
            sb.append('{');
            for (Map.Entry<String, Object> e : sorted.entrySet()) {
                sb.append('"').append(e.getKey()).append("\":");
                canonical(e.getValue(), sb);
                sb.append(',');
            }
            sb.append('}');
        } else if (value instanceof List<?> list) {
            sb.append('[');
            for (Object item : list) {
                canonical(item, sb);
                sb.append(',');
            }
            sb.append(']');
        } else if (value instanceof Number n) {
            double d = n.doubleValue();
            sb.append(d == Math.rint(d) && !Double.isInfinite(d) ? String.valueOf((long) d) : String.valueOf(d));
        } else if (value instanceof String s) {
            sb.append('"').append(s.replace("\\", "\\\\").replace("\"", "\\\"")).append('"');
        } else {
            sb.append(value);
        }
    }
}
