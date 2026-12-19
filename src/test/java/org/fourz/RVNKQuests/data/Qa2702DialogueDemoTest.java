package org.fourz.RVNKQuests.data;

import org.fourz.RVNKQuests.data.dto.QuestDTO;
import org.fourz.RVNKQuests.dialogue.DialogueDefinition;
import org.fourz.RVNKQuests.dialogue.DialogueParser;
import org.fourz.RVNKQuests.dialogue.DialoguePreflight;
import org.fourz.RVNKQuests.quest.QuestState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The #2702 Dev demo (quests/qa2702_dialogue.yml) loads through the YAML importer, parses with no
 * warning, and preflights clean apart from the live NPC check: two endings, one flag, one gated reply,
 * one give and take, on the real Dev NPC gloam_misprint.
 */
class Qa2702DialogueDemoTest {

    @Test
    void dialogueDemo(@TempDir Path dir) throws Exception {
        QuestDTO q = Qa2701DemoQuestsTest.load(dir, "qa2702_dialogue");
        Qa2701DemoQuestsTest.assertWellFormed(q);
        Map<String, Map<String, Object>> comps = Qa2701DemoQuestsTest.components(q);
        Map<String, Object> talk = comps.get("talk_misprint");
        assertEquals("NPC_DIALOGUE", talk.get("objective_type"));
        assertEquals("gloam_misprint", talk.get("npc_key"));
        assertEquals("gloam_misprint", comps.get("trig_misprint").get("npc_key"));

        List<String> warnings = new ArrayList<>();
        DialogueDefinition def = DialogueParser.parse("talk_misprint", new HashMap<>(talk), QuestState.QUEST_ACTIVE, warnings);
        assertEquals(List.of(), warnings);
        assertEquals("greet", def.start());
        assertEquals(20, def.timeoutSeconds());

        var relight = def.node("lamps").options().get(0);
        var snuff = def.node("lamps").options().get(1);
        assertEquals("KEEPER", relight.setsPath());
        assertEquals("SNUFFER", snuff.setsPath());
        assertEquals(QuestState.COMPLETED, relight.advanceState());
        assertEquals(QuestState.COMPLETED, snuff.advanceState());
        assertEquals("(You need 4 glowstone dust.)", relight.lockedText());
        assertEquals(4, relight.take().items().get(0).amount());
        assertEquals(List.of("heard_name"), def.node("greet").options().get(1).setFlags());
        assertTrue(def.node("misprint").npcLines().get(0).contains("I am Misprint"));

        @SuppressWarnings("unchecked")
        Map<String, Object> mapping = (Map<String, Object>) q.metadata().get("state_mapping");
        var findings = DialoguePreflight.check(q.questId(), "talk_misprint", talk, mapping,
            new DialoguePreflight.Lookups() {
                public boolean questLoaded(String questId) { return false; }
                public List<String> otherDialogueQuests(String npcKey) { return List.of(); }
                public boolean economyAvailable() { return false; }
            });
        assertEquals(1, findings.size(), findings.toString());
        assertEquals(DialoguePreflight.Level.OK, findings.get(0).level());
    }
}
