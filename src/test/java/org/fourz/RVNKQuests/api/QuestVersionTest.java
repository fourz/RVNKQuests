package org.fourz.RVNKQuests.api;

import com.google.gson.Gson;
import org.fourz.RVNKQuests.data.dto.QuestDTO;
import org.fourz.RVNKQuests.validate.Fixtures;
import org.fourz.RVNKQuests.validate.QuestBodyParser;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** #2887: the version of a quest is stable for one definition and changes with it. */
class QuestVersionTest {

    @Test
    void theVersionIsEightHexCharactersAndStable() {
        QuestDTO quest = Fixtures.quest("find_your_way");
        String version = QuestVersion.of(quest);
        assertTrue(version.matches("[0-9a-f]{8}"), version);
        assertEquals(version, QuestVersion.of(Fixtures.quest("find_your_way")));
    }

    @Test
    void keyOrderAndNumberFormDoNotChangeTheVersion() {
        // 5 against 5.0, and the keys in another order: the same stored quest
        Gson gson = new Gson();
        Map<?, ?> a = gson.fromJson("{\"questId\":\"q\",\"name\":\"Q\",\"metadata\":{\"chapter\":5,\"chain\":\"c\"}}",
            Map.class);
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("chain", "c");
        metadata.put("chapter", 5);
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("metadata", metadata);
        b.put("name", "Q");
        b.put("questId", "q");
        assertEquals(QuestVersion.of(QuestBodyParser.parse(a)), QuestVersion.of(QuestBodyParser.parse(b)));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aChangedRewardChangesTheVersion() {
        Map<String, Object> body = new LinkedHashMap<>((Map<String, Object>) Fixtures.raw("find_your_way"));
        String before = QuestVersion.of(QuestBodyParser.parse(body));
        body.put("rewards", java.util.List.of());
        assertNotEquals(before, QuestVersion.of(QuestBodyParser.parse(body)));
    }
}
