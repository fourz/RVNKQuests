package org.fourz.RVNKQuests.validate;

import org.fourz.RVNKQuests.data.dto.ObjectiveDTO;
import org.fourz.RVNKQuests.data.dto.ObjectiveType;
import org.fourz.RVNKQuests.data.dto.QuestDTO;
import org.fourz.RVNKQuests.data.dto.RewardDTO;
import org.fourz.RVNKQuests.data.dto.RewardType;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads a quest definition in the shape that {@code GET /quests/{id}} answers (#2887), for the
 * {@code quest} body of {@code POST /quests/validate}. No Bukkit type is used.
 *
 * <p>A body that cannot be a quest at all (no id, a reward with no known type) is refused with an
 * {@link IllegalArgumentException}; the route answers 400. Everything else is left for the checks to
 * report as findings.</p>
 */
public final class QuestBodyParser {

    private QuestBodyParser() {
    }

    /**
     * @param body the {@code quest} object of the request
     * @return the definition, with its journal rows and rewards
     * @throws IllegalArgumentException when the body cannot be read as a quest; the message names the field
     */
    public static QuestDTO parse(Map<?, ?> body) {
        String questId = text(body.get("questId"));
        if (questId == null || questId.isBlank()) {
            throw new IllegalArgumentException("quest.questId is required");
        }
        String name = text(body.get("name"));
        Map<String, Object> metadata = new LinkedHashMap<>();
        if (body.get("metadata") instanceof Map<?, ?> m) {
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (e.getValue() != null) metadata.put(String.valueOf(e.getKey()), e.getValue());
            }
        } else if (body.get("metadata") != null) {
            throw new IllegalArgumentException("quest.metadata must be an object");
        }
        List<String> prerequisites = new ArrayList<>();
        if (body.get("prerequisites") instanceof List<?> list) {
            for (Object item : list) {
                if (item != null) prerequisites.add(String.valueOf(item));
            }
        } else if (body.get("prerequisites") != null) {
            throw new IllegalArgumentException("quest.prerequisites must be a list");
        }
        return new QuestDTO(questId.trim(), name == null ? "" : name, text(body.get("description")),
            text(body.get("category")), bool(body.get("repeatable")), integer(body.get("cooldownMinutes"), 0),
            objectives(body.get("objectives")), rewards(body.get("rewards")), prerequisites, Instant.now(), metadata);
    }

    private static List<ObjectiveDTO> objectives(Object raw) {
        List<ObjectiveDTO> out = new ArrayList<>();
        if (raw == null) return out;
        if (!(raw instanceof List<?> list)) {
            throw new IllegalArgumentException("quest.objectives must be a list");
        }
        int index = 0;
        for (Object item : list) {
            String where = "quest.objectives[" + index++ + "]";
            if (!(item instanceof Map<?, ?> row)) {
                throw new IllegalArgumentException(where + " must be an object");
            }
            String id = text(row.get("objectiveId"));
            if (id == null || id.isBlank()) {
                throw new IllegalArgumentException(where + ".objectiveId is required");
            }
            ObjectiveType type;
            try {
                type = ObjectiveType.valueOf(String.valueOf(row.get("type")));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(where + ".type '" + row.get("type") + "' is not an objective type");
            }
            out.add(new ObjectiveDTO(id, type, text(row.get("target")), integer(row.get("requiredAmount"), 1),
                text(row.get("description")), integer(row.get("order"), 0), stringMap(row.get("metadata"), where)));
        }
        return out;
    }

    private static List<RewardDTO> rewards(Object raw) {
        List<RewardDTO> out = new ArrayList<>();
        if (raw == null) return out;
        if (!(raw instanceof List<?> list)) {
            throw new IllegalArgumentException("quest.rewards must be a list");
        }
        int index = 0;
        for (Object item : list) {
            String where = "quest.rewards[" + index++ + "]";
            if (!(item instanceof Map<?, ?> row)) {
                throw new IllegalArgumentException(where + " must be an object");
            }
            String id = text(row.get("rewardId"));
            if (id == null || id.isBlank()) {
                throw new IllegalArgumentException(where + ".rewardId is required");
            }
            RewardType type;
            try {
                type = RewardType.valueOf(String.valueOf(row.get("type")));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(where + ".type '" + row.get("type") + "' is not a reward type");
            }
            out.add(new RewardDTO(id, type, text(row.get("value")), integer(row.get("amount"), 1),
                text(row.get("description")), stringMap(row.get("metadata"), where)));
        }
        return out;
    }

    private static Map<String, String> stringMap(Object raw, String where) {
        Map<String, String> out = new LinkedHashMap<>();
        if (raw == null) return out;
        if (!(raw instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException(where + ".metadata must be an object");
        }
        for (Map.Entry<?, ?> e : map.entrySet()) {
            if (e.getValue() != null) out.put(String.valueOf(e.getKey()), text(e.getValue()));
        }
        return out;
    }

    /** Text of a JSON value. A whole number that Gson read as 500.0 is written back as 500. */
    private static String text(Object value) {
        if (value == null) return null;
        if (value instanceof Double d && d == Math.rint(d) && !Double.isInfinite(d)) {
            return String.valueOf(d.longValue());
        }
        return String.valueOf(value);
    }

    private static boolean bool(Object value) {
        return value instanceof Boolean b ? b : "true".equalsIgnoreCase(String.valueOf(value));
    }

    private static int integer(Object value, int fallback) {
        if (value instanceof Number n) return n.intValue();
        if (value == null) return fallback;
        try {
            return (int) Double.parseDouble(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
