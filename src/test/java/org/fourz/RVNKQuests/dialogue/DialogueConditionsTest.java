package org.fourz.RVNKQuests.dialogue;

import org.bukkit.Material;
import org.fourz.RVNKQuests.dialogue.DialogueDefinition.Condition;
import org.fourz.RVNKQuests.dialogue.DialogueDefinition.Option;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.fourz.RVNKQuests.dialogue.DialogueFixture.node;
import static org.junit.jupiter.api.Assertions.*;

/** The {@code if:} conditions and the take check (#2702, design 5.1). */
@DisplayName("NPC_DIALOGUE conditions (#2702)")
class DialogueConditionsTest {

    private DialogueFixture f;

    @BeforeEach
    void setUp() {
        f = new DialogueFixture();
        f.flags.ensureLoaded(f.player.getUniqueId()).join();
    }

    private Option option(Object... kv) {
        Map<String, Object> nodes = new LinkedHashMap<>();
        nodes.put("a", node(List.of("A."), DialogueFixture.option("x", "X.", kv)));
        Map<String, Object> cfg = new LinkedHashMap<>();
        cfg.put("start", "a");
        cfg.put("nodes", nodes);
        return DialogueParser.parse("talk", cfg, org.fourz.RVNKQuests.quest.QuestState.QUEST_ACTIVE, null)
            .node("a").options().get(0);
    }

    private boolean holds(Map<String, Object> condition) throws Exception {
        List<Condition> cs = option("if", List.of(condition)).conditions();
        return DialogueConditions.holds(f.player, f.quest, cs, f.runtime, f.flags).get(2, TimeUnit.SECONDS);
    }

    @Test
    @DisplayName("has_item / lacks_item count the whole inventory against amount")
    void items() throws Exception {
        Map<String, Object> four = Map.of("has_item", Map.of("item_type", "GLOWSTONE_DUST", "amount", 4));
        Map<String, Object> lacks = Map.of("lacks_item", Map.of("item_type", "GLOWSTONE_DUST", "amount", 4));
        f.inventory.put(Material.GLOWSTONE_DUST, 3);
        assertFalse(holds(four));
        assertTrue(holds(lacks));
        f.inventory.put(Material.GLOWSTONE_DUST, 4);
        assertTrue(holds(four));
        assertFalse(holds(lacks));
    }

    @Test
    @DisplayName("has_flag / lacks_flag read this quest's flags, or another quest's with quest:flag")
    void flags() throws Exception {
        assertFalse(holds(Map.of("has_flag", "met")));
        assertTrue(holds(Map.of("lacks_flag", "met")));
        f.flags.set(f.player.getUniqueId(), "qa", "met");
        assertTrue(holds(Map.of("has_flag", "met")));
        assertFalse(holds(Map.of("lacks_flag", "met")));
        assertFalse(holds(Map.of("has_flag", "prologue:met")));
        f.flags.set(f.player.getUniqueId(), "prologue", "met");
        assertTrue(holds(Map.of("has_flag", "prologue:met")));
    }

    @Test
    @DisplayName("path compares this quest's path choice")
    void path() throws Exception {
        assertFalse(holds(Map.of("path", "KEEPER")));
        f.path.set("KEEPER");
        assertTrue(holds(Map.of("path", "KEEPER")));
        assertFalse(holds(Map.of("path", "SNUFFER")));
    }

    @Test
    @DisplayName("has_discovery and quest_done are async; a lookup that fails counts as false")
    void asyncKinds() throws Exception {
        assertFalse(holds(Map.of("has_discovery", "lore_1")), "failed lookup hides");
        f.discoveries.put("lore_1", true);
        assertTrue(holds(Map.of("has_discovery", "lore_1")));
        assertFalse(holds(Map.of("quest_done", "prologue")));
        f.doneQuests.put("prologue", true);
        assertTrue(holds(Map.of("quest_done", "prologue")));
    }

    @Test
    @DisplayName("all conditions must hold")
    void allMustHold() throws Exception {
        List<Condition> cs = option("if", List.of(Map.of("path", "KEEPER"), Map.of("has_flag", "met"))).conditions();
        f.path.set("KEEPER");
        assertFalse(DialogueConditions.holds(f.player, f.quest, cs, f.runtime, f.flags).join());
        f.flags.set(f.player.getUniqueId(), "qa", "met");
        assertTrue(DialogueConditions.holds(f.player, f.quest, cs, f.runtime, f.flags).join());
    }

    @Test
    @DisplayName("payable: every take item present, and currency only with an economy")
    void payable() {
        Option o = option("take", Map.of("items", List.of(Map.of("item_type", "STICK", "amount", 2)), "currency", 5));
        f.inventory.put(Material.STICK, 2);
        assertFalse(DialogueConditions.payable(f.player, o, f.runtime), "no economy");
        f.economy = true;
        f.balance = 4;
        assertFalse(DialogueConditions.payable(f.player, o, f.runtime));
        f.balance = 5;
        assertTrue(DialogueConditions.payable(f.player, o, f.runtime));
        f.inventory.put(Material.STICK, 1);
        assertFalse(DialogueConditions.payable(f.player, o, f.runtime));
    }
}
