package org.fourz.RVNKQuests.dialogue;

import org.bukkit.event.Listener;
import org.fourz.RVNKQuests.RVNKQuests;
import org.fourz.RVNKQuests.data.dto.QuestDTO;
import org.fourz.RVNKQuests.factory.QuestComponentFactory;
import org.fourz.RVNKQuests.quest.DataDrivenQuest;
import org.fourz.RVNKQuests.quest.QuestState;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The factory builds NPC_DIALOGUE with its component id and bucket state; a structural error is a
 * recorded component failure (quest validate: INVALID) and {@code quest component add} refuses it.
 */
@DisplayName("NPC_DIALOGUE in the component factory (#2702)")
class NpcDialogueFactoryTest {

    private static QuestDTO definition(Map<String, Object> metadata) {
        return new QuestDTO("qa", "Quest qa", "", null, false, 0, null, null, null, null, metadata);
    }

    private static Map<String, Object> talk() {
        Map<String, Object> c = new HashMap<>(DialogueFixture.demo());
        c.put("objective_type", "NPC_DIALOGUE");
        c.put("npc_key", "gloam_misprint");
        return c;
    }

    @Test
    void buildsWithIdAndState() {
        DataDrivenQuest quest = mock(DataDrivenQuest.class);
        when(quest.getId()).thenReturn("qa");
        QuestComponentFactory factory = new QuestComponentFactory(mock(RVNKQuests.class), quest);
        Map<String, Object> metadata = Map.of("components", Map.of("talk", talk()),
            "state_mapping", Map.of("QUEST_ACTIVE", List.of("talk")));
        List<Listener> listeners = factory.createListenersForState(QuestState.QUEST_ACTIVE, definition(metadata));
        assertEquals(1, listeners.size());
        GenericNpcDialogueObjective c = assertInstanceOf(GenericNpcDialogueObjective.class, listeners.get(0));
        assertEquals("talk", c.getComponentId());
        assertEquals(QuestState.QUEST_ACTIVE, c.getRequiredState());
        assertEquals("gloam_misprint", c.getNpcKey());
        assertSame(c, factory.getCachedComponent("talk"));
        assertTrue(factory.getComponentFailures().isEmpty());
    }

    @Test
    void structuralErrorIsAFailure() {
        DataDrivenQuest quest = mock(DataDrivenQuest.class);
        when(quest.getId()).thenReturn("qa");
        QuestComponentFactory factory = new QuestComponentFactory(mock(RVNKQuests.class), quest);
        Map<String, Object> bad = talk();
        bad.put("start", "nowhere");
        Map<String, Object> metadata = Map.of("components", Map.of("talk", bad),
            "state_mapping", Map.of("QUEST_ACTIVE", List.of("talk")));
        assertTrue(factory.createListenersForState(QuestState.QUEST_ACTIVE, definition(metadata)).isEmpty());
        assertTrue(factory.getComponentFailures().get("talk").contains("start 'nowhere'"));
        assertNotNull(factory.validateComponentConfig("talk", bad));
        assertNull(factory.validateComponentConfig("talk", talk()));
        Map<String, Object> badKey = talk();
        badKey.put("npc_key", "Bad Key!");
        assertTrue(factory.validateComponentConfig("talk", badKey).contains("npc_key"));
    }
}
