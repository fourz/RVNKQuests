package org.fourz.RVNKQuests.dialogue;

import org.fourz.RVNKQuests.dialogue.DialoguePreflight.Finding;
import org.fourz.RVNKQuests.dialogue.DialoguePreflight.Level;
import org.fourz.RVNKQuests.quest.QuestState;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.fourz.RVNKQuests.dialogue.DialogueFixture.node;
import static org.fourz.RVNKQuests.dialogue.DialogueFixture.option;
import static org.junit.jupiter.api.Assertions.*;

/** {@code /quest debug preflight} checks for NPC_DIALOGUE (#2702, design 6.2). */
@DisplayName("NPC_DIALOGUE preflight (#2702)")
class DialoguePreflightTest {

    private static final Map<String, Object> MAPPING = Map.of("QUEST_ACTIVE", List.of("talk"));

    private static DialoguePreflight.Lookups lookups(boolean economy, List<String> sharing) {
        return new DialoguePreflight.Lookups() {
            public boolean questLoaded(String questId) { return "prologue".equals(questId); }
            public List<String> otherDialogueQuests(String npcKey) { return sharing; }
            public boolean economyAvailable() { return economy; }
        };
    }

    private static List<Finding> check(Map<String, Object> config, Map<String, Object> mapping,
                                       DialoguePreflight.Lookups lookups) {
        Map<String, Object> cfg = new LinkedHashMap<>(config);
        cfg.put("objective_type", "NPC_DIALOGUE");
        cfg.put("npc_key", "gloam_misprint");
        return DialoguePreflight.check("qa", "talk", cfg, mapping, lookups);
    }

    private static boolean has(List<Finding> findings, Level level, String needle) {
        return findings.stream().anyMatch(f -> f.level() == level && f.detail().contains(needle));
    }

    @Test
    @DisplayName("the demo is clean: only the OK line")
    void demoClean() {
        List<Finding> out = check(DialogueFixture.demo(), MAPPING, lookups(true, List.of()));
        assertEquals(1, out.size(), out.toString());
        assertEquals(Level.OK, out.get(0).level());
        assertTrue(out.get(0).detail().contains("6 node(s)"));
    }

    @Test
    @DisplayName("under two states is a BLOCKER; a parse error is a BLOCKER")
    void blockers() {
        Map<String, Object> mapping = Map.of("QUEST_ACTIVE", List.of("talk"), "OBJECTIVE_FOUND", List.of("talk"));
        assertTrue(has(check(DialogueFixture.demo(), mapping, lookups(true, List.of())), Level.BLOCKER, "more than one state"));

        Map<String, Object> broken = DialogueFixture.demo();
        broken.put("start", "nowhere");
        assertTrue(has(check(broken, MAPPING, lookups(true, List.of())), Level.BLOCKER, "start 'nowhere'"));
    }

    @Test
    @DisplayName("unreachable node, a loop with no way out, and a node where every reply is conditional")
    void graphWarnings() {
        Map<String, Object> nodes = new LinkedHashMap<>();
        nodes.put("a", node(List.of("A."), option("go", "Go.", "goto", "b")));
        nodes.put("b", node(List.of("B."), option("back", "Back.", "goto", "a",
            "if", List.of(Map.of("has_flag", "x")))));
        nodes.put("orphan", node(List.of("Nobody comes here.")));
        Map<String, Object> cfg = new LinkedHashMap<>();
        cfg.put("start", "a");
        cfg.put("nodes", nodes);
        List<Finding> out = check(cfg, MAPPING, lookups(true, List.of()));
        assertTrue(has(out, Level.WARNING, "node 'orphan' cannot be reached"), out.toString());
        assertTrue(has(out, Level.WARNING, "loop with no way out: node(s) a, b"), out.toString());
        assertTrue(has(out, Level.WARNING, "node 'b': every reply has a condition"), out.toString());
    }

    @Test
    @DisplayName("unloaded quest in a condition, currency with no economy, and a shared NPC key")
    void liveLookups() {
        Map<String, Object> nodes = new LinkedHashMap<>();
        nodes.put("a", node(List.of("A."),
            option("x", "X.", "if", List.of(Map.of("quest_done", "missing_quest"), Map.of("has_flag", "prologue:met"))),
            option("pay", "Pay.", "take", Map.of("currency", 3))));
        Map<String, Object> cfg = new LinkedHashMap<>();
        cfg.put("start", "a");
        cfg.put("nodes", nodes);
        List<Finding> out = check(cfg, MAPPING, lookups(false, List.of("other_quest")));
        assertTrue(has(out, Level.WARNING, "quest 'missing_quest'"), out.toString());
        assertFalse(has(out, Level.WARNING, "quest 'prologue'"), "a loaded quest is fine");
        assertTrue(has(out, Level.BLOCKER, "no Vault economy"), out.toString());
        assertTrue(has(out, Level.WARNING, "also has a conversation in other_quest"), out.toString());
    }

    @Test
    @DisplayName("loreIds lists every has_discovery")
    void loreIds() {
        Map<String, Object> nodes = new LinkedHashMap<>();
        nodes.put("a", node(List.of("A."), option("x", "X.", "if", List.of(Map.of("has_discovery", "lore_a"))),
            option("y", "Y.", "if", List.of(Map.of("has_discovery", "lore_b")))));
        Map<String, Object> cfg = new LinkedHashMap<>();
        cfg.put("start", "a");
        cfg.put("nodes", nodes);
        assertEquals(Set.of("lore_a", "lore_b"), DialoguePreflight.loreIds(cfg, QuestState.QUEST_ACTIVE));
    }
}
