package org.fourz.RVNKQuests.data;

import org.fourz.RVNKQuests.RVNKQuests;
import org.fourz.RVNKQuests.data.dto.ObjectiveType;
import org.fourz.RVNKQuests.data.dto.QuestDTO;
import org.fourz.RVNKQuests.data.dto.RewardDTO;
import org.fourz.RVNKQuests.data.dto.RewardType;
import org.fourz.RVNKQuests.data.dto.TriggerType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The Dev demo quests of epic #2701 load through the YAML importer, name only known component and
 * reward types, and map every state to components that exist.
 */
class Qa2701DemoQuestsTest {

    static QuestDTO load(Path dir, String questId) throws Exception {
        Files.createDirectories(dir.resolve("quests"));
        Files.copy(Path.of("quests", questId + ".yml"), dir.resolve("quests/" + questId + ".yml"));
        RVNKQuests plugin = mock(RVNKQuests.class);
        when(plugin.getDataFolder()).thenReturn(dir.toFile());
        return new QuestYamlRepository(plugin).findById(questId).join().orElseThrow();
    }

    @SuppressWarnings("unchecked")
    static Map<String, Map<String, Object>> components(QuestDTO quest) {
        return (Map<String, Map<String, Object>>) quest.metadata().get("components");
    }

    /** Every mapped id is a component; every component has a known trigger or objective type. */
    @SuppressWarnings("unchecked")
    static void assertWellFormed(QuestDTO quest) {
        Map<String, Map<String, Object>> comps = components(quest);
        assertNotNull(comps, "components");
        Map<String, List<String>> mapping = (Map<String, List<String>>) quest.metadata().get("state_mapping");
        Set<String> mapped = new HashSet<>();
        mapping.values().forEach(mapped::addAll);
        assertEquals(comps.keySet(), mapped, "state_mapping and components must name the same ids");
        for (Map.Entry<String, Map<String, Object>> e : comps.entrySet()) {
            Object t = e.getValue().get("type");
            Object o = e.getValue().get("objective_type");
            if (t != null) TriggerType.valueOf(String.valueOf(t));
            else ObjectiveType.valueOf(String.valueOf(o));
        }
        assertTrue(quest.description().startsWith("Dev QA only"), "demo quests say they are Dev only");
    }

    @Test
    void regionDemo(@TempDir Path dir) throws Exception {
        QuestDTO q = load(dir, "qa2701_region");
        assertWellFormed(q);
        assertEquals("REGION_ENTER", components(q).get("trig_gate").get("type"));
        assertEquals("REGION_ENTER", components(q).get("obj_yard").get("objective_type"));
        RewardDTO flag = q.rewards().get(0);
        assertEquals(RewardType.REGION_FLAG, flag.type());
        assertEquals("qa2701_gate", flag.value());
        assertEquals(Map.of("world", "world", "flag", "mob-spawning", "flag_value", "deny"), flag.metadata());
    }

    @Test
    void skyStackDemo(@TempDir Path dir) throws Exception {
        QuestDTO q = load(dir, "qa2701_skystack");
        assertWellFormed(q);
        assertEquals("SKYSTACK_ASCEND", components(q).get("obj_climb").get("objective_type"));
        assertEquals("SKYSTACK_DESCEND", components(q).get("obj_fall").get("objective_type"));
        assertEquals("ground", components(q).get("obj_fall").get("layer"));
    }

    @Test
    void actionDemos(@TempDir Path dir) throws Exception {
        Map<String, String> types = Map.of("qa2701_craft", "CRAFT", "qa2701_mine", "MINE",
                "qa2701_place", "PLACE", "qa2701_use", "USE_ITEM");
        for (Map.Entry<String, String> e : types.entrySet()) {
            QuestDTO q = load(dir, e.getKey());
            assertWellFormed(q);
            assertEquals(e.getValue(), components(q).get("obj_action").get("objective_type"), e.getKey());
        }
    }
}
