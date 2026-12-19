package org.fourz.RVNKQuests.dialogue;

import org.fourz.RVNKQuests.dialogue.DialogueDefinition.Condition;
import org.fourz.RVNKQuests.dialogue.DialogueDefinition.Option;
import org.fourz.RVNKQuests.quest.QuestState;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.fourz.RVNKQuests.dialogue.DialogueFixture.node;
import static org.fourz.RVNKQuests.dialogue.DialogueFixture.option;
import static org.junit.jupiter.api.Assertions.*;

/** Parsing the NPC_DIALOGUE tree: every error of design 6.1 throws, warnings do not (#2702). */
@DisplayName("NPC_DIALOGUE parser (#2702)")
class DialogueParserTest {

    private static DialogueDefinition parse(Map<String, Object> config, List<String> warnings) {
        return DialogueParser.parse("talk", config, QuestState.QUEST_ACTIVE, warnings);
    }

    @Test
    @DisplayName("the design's demo parses with no warnings")
    void demoParses() {
        List<String> warnings = new ArrayList<>();
        DialogueDefinition def = parse(DialogueFixture.demo(), warnings);
        assertEquals(List.of(), warnings);
        assertEquals("greet", def.start());
        assertEquals(20, def.timeoutSeconds());
        assertEquals(8.0, def.maxDistance());
        assertEquals(6, def.nodes().size());
        assertTrue(def.node("end_keeper").isEnd());

        Option relight = def.node("lamps").options().get(0);
        assertEquals("relight", relight.id());
        assertEquals(QuestState.COMPLETED, relight.advanceState());
        assertEquals("KEEPER", relight.setsPath());
        assertEquals("end_keeper", relight.gotoNode());
        assertEquals("(You need 4 glowstone dust.)", relight.lockedText());
        assertEquals(1, relight.take().items().size());
        assertEquals(4, relight.take().items().get(0).amount());
        assertEquals(1, relight.give().size());
        assertEquals("keeper_xp", relight.give().get(0).rewardId());
        Condition c = relight.conditions().get(0);
        assertEquals(Condition.Kind.HAS_ITEM, c.kind());
        assertEquals(4, c.amount());

        Option name = def.node("greet").options().get(1);
        assertEquals(List.of("heard_name"), name.setFlags());
        assertEquals(Condition.Kind.LACKS_FLAG, name.conditions().get(0).kind());
        assertTrue(def.node("greet").options().get(2).ends());
    }

    @Test
    @DisplayName("Gson-shaped numbers (4.0) and a one-string npc line are read")
    void gsonShapes() {
        Map<String, Object> nodes = new LinkedHashMap<>();
        nodes.put("a", Map.of("npc", "Hello.", "options", List.of(option("x1", "Go.", "take",
            Map.of("items", List.of(Map.of("item_type", "STICK", "amount", 2.0)), "currency", 3.0)))));
        Map<String, Object> cfg = config("a", nodes);
        cfg.put("timeout_seconds", 30.0);
        DialogueDefinition def = parse(cfg, null);
        assertEquals(List.of("Hello."), def.node("a").npcLines());
        assertEquals(2, def.node("a").options().get(0).take().items().get(0).amount());
        assertEquals(3, def.node("a").options().get(0).take().currency());
        assertEquals(30, def.timeoutSeconds());
    }

    @Test
    @DisplayName("cross-quest flags and the other condition kinds")
    void conditionKinds() {
        Map<String, Object> nodes = new LinkedHashMap<>();
        nodes.put("a", node(List.of("Hi."), option("x", "X.", "if", List.of(
            Map.of("has_flag", "other_quest:met"),
            Map.of("lacks_item", Map.of("item_type", "STICK")),
            Map.of("has_discovery", "lore_entry_1"),
            Map.of("quest_done", "prologue"),
            Map.of("path", "KEEPER")))));
        List<Condition> cs = parse(config("a", nodes), null).node("a").options().get(0).conditions();
        assertEquals("other_quest", cs.get(0).questId());
        assertEquals("met", cs.get(0).value());
        assertEquals(Condition.Kind.LACKS_ITEM, cs.get(1).kind());
        assertEquals(1, cs.get(1).amount());
        assertEquals("lore_entry_1", cs.get(2).value());
        assertEquals("prologue", cs.get(3).questId());
        assertEquals(Condition.Kind.PATH, cs.get(4).kind());
    }

    static Stream<Arguments> errors() {
        return Stream.of(
            Arguments.of("start is not a node", (Consumer<Map<String, Object>>) c -> c.put("start", "nowhere"), "start 'nowhere'"),
            Arguments.of("start missing", (Consumer<Map<String, Object>>) c -> c.remove("start"), "'start' is missing"),
            Arguments.of("goto names no node", opt(o -> o.put("goto", "nowhere")), "goto 'nowhere'"),
            Arguments.of("goto and end", opt(o -> { o.put("goto", "a"); o.put("end", true); }), "both goto and end"),
            Arguments.of("bad id", opt(o -> o.put("id", "Bad Id")), "must match"),
            Arguments.of("boolean id (bare yes)", opt(o -> o.put("id", Boolean.TRUE)), "quote it"),
            Arguments.of("id reads false", opt(o -> o.put("id", "false")), "quote it"),
            Arguments.of("advance_state unknown", opt(o -> o.put("advance_state", "DONE")), "not a quest state"),
            Arguments.of("advance_state not later", opt(o -> o.put("advance_state", "TRIGGER_FOUND")), "not later"),
            Arguments.of("unknown condition", opt(o -> o.put("if", List.of(Map.of("has_hat", "x")))), "unknown condition 'has_hat'"),
            Arguments.of("bad item_type", opt(o -> o.put("if", List.of(Map.of("has_item", Map.of("item_type", "NOT_A_THING"))))), "NOT_A_THING"),
            Arguments.of("amount below 1", opt(o -> o.put("if", List.of(Map.of("has_item", Map.of("item_type", "STICK", "amount", 0))))), "amount must be 1"),
            Arguments.of("bad flag name", opt(o -> o.put("if", List.of(Map.of("has_flag", "Bad-Flag")))), "flag must match"),
            Arguments.of("set_flag on another quest", opt(o -> o.put("set_flag", List.of("other:x"))), "another quest"),
            Arguments.of("bad take item", opt(o -> o.put("take", Map.of("items", List.of(Map.of("amount", 1))))), "needs at least one of"),
            Arguments.of("currency below 1", opt(o -> o.put("take", Map.of("currency", 0))), "currency must be 1")
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("errors")
    @DisplayName("structural errors throw")
    void structuralErrors(String name, Consumer<Map<String, Object>> change, String expected) {
        Map<String, Object> cfg = simple();
        change.accept(cfg);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> parse(cfg, null));
        assertTrue(e.getMessage().contains(expected), e.getMessage());
    }

    @Test
    @DisplayName("nodes missing or empty throws")
    void noNodes() {
        Map<String, Object> cfg = new LinkedHashMap<>();
        cfg.put("start", "a");
        assertThrows(IllegalArgumentException.class, () -> parse(cfg, null));
        cfg.put("nodes", Map.of());
        assertThrows(IllegalArgumentException.class, () -> parse(cfg, null));
    }

    @Test
    @DisplayName("duplicate option ids in one component throw")
    void duplicateIds() {
        Map<String, Object> nodes = new LinkedHashMap<>();
        nodes.put("a", node(List.of("A."), option("x", "X.", "goto", "b")));
        nodes.put("b", node(List.of("B."), option("x", "X again.")));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> parse(config("a", nodes), null));
        assertTrue(e.getMessage().contains("not unique"), e.getMessage());
    }

    @Test
    @DisplayName("under NOT_STARTED a reply may only open the quest (the gates must run)")
    void notStartedEdge() {
        Map<String, Object> cfg = simple();
        firstOption(cfg).put("advance_state", "COMPLETED");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
            () -> DialogueParser.parse("talk", cfg, QuestState.NOT_STARTED, null));
        assertTrue(e.getMessage().contains("TRIGGER_FOUND or QUEST_ACTIVE"), e.getMessage());
        firstOption(cfg).put("advance_state", "QUEST_ACTIVE");
        assertEquals(QuestState.QUEST_ACTIVE,
            DialogueParser.parse("talk", cfg, QuestState.NOT_STARTED, null).node("a").options().get(0).advanceState());
    }

    @Test
    @DisplayName("every error is reported at once")
    void allErrors() {
        Map<String, Object> cfg = simple();
        firstOption(cfg).put("goto", "nowhere");
        firstOption(cfg).put("set_flag", List.of("BAD"));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> parse(cfg, null));
        assertTrue(e.getMessage().contains("goto 'nowhere'") && e.getMessage().contains("set_flag 'BAD'"), e.getMessage());
    }

    @Test
    @DisplayName("warnings: unknown keys, limits, skipped give entries, timeout clamp, advance into a node with replies")
    void warnings() {
        Map<String, Object> nodes = new LinkedHashMap<>();
        List<Map<String, Object>> options = new ArrayList<>();
        for (int i = 0; i < 7; i++) options.add(option("o" + i, "Reply " + i));
        options.get(0).put("text", "x".repeat(101));
        options.get(1).put("colour", "red");
        options.get(2).put("give", List.of(Map.of("type", "NOT_A_TYPE")));
        options.get(3).put("advance_state", "OBJECTIVE_FOUND");
        options.get(3).put("goto", "b");
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("npc", List.of("1", "2", "3", "4", "5"));
        a.put("options", options);
        a.put("mood", "sad");
        nodes.put("a", a);
        nodes.put("b", node(List.of("B."), option("z", "Z.")));
        Map<String, Object> cfg = config("a", nodes);
        cfg.put("timeout_seconds", 5);
        cfg.put("speaker", "x");

        List<String> w = new ArrayList<>();
        DialogueDefinition def = parse(cfg, w);
        assertEquals(DialogueParser.MIN_TIMEOUT, def.timeoutSeconds());
        String all = String.join("\n", w);
        for (String needle : List.of("unknown key 'speaker'", "unknown key 'mood'", "unknown key 'colour'",
                "5 npc lines", "7 options", "101 characters", "give:", "timeout_seconds 5", "goes to node 'b'")) {
            assertTrue(all.contains(needle), "missing warning '" + needle + "' in:\n" + all);
        }
        assertEquals(7, def.node("a").options().size(), "warnings do not drop replies");
    }

    // ── helpers ──

    private static Map<String, Object> config(String start, Map<String, Object> nodes) {
        Map<String, Object> cfg = new LinkedHashMap<>();
        cfg.put("start", start);
        cfg.put("nodes", nodes);
        return cfg;
    }

    /** One node 'a' with one reply 'x'. Mutable all the way down. */
    private static Map<String, Object> simple() {
        Map<String, Object> nodes = new LinkedHashMap<>();
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("npc", new ArrayList<>(List.of("Hello.")));
        a.put("options", new ArrayList<>(List.of(option("x", "Go."))));
        nodes.put("a", a);
        return config("a", nodes);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> firstOption(Map<String, Object> cfg) {
        Map<String, Object> a = (Map<String, Object>) ((Map<String, Object>) cfg.get("nodes")).get("a");
        return ((List<Map<String, Object>>) a.get("options")).get(0);
    }

    private static Consumer<Map<String, Object>> opt(Consumer<Map<String, Object>> change) {
        return cfg -> change.accept(firstOption(cfg));
    }
}
