package org.fourz.RVNKQuests.dialogue;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.fourz.RVNKQuests.quest.QuestState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.fourz.RVNKQuests.dialogue.DialogueFixture.node;
import static org.fourz.RVNKQuests.dialogue.DialogueFixture.option;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** NPC_DIALOGUE sessions, /quest say refusals and the effect order (#2702, design 4 and 5). */
@DisplayName("NPC_DIALOGUE session and effects (#2702)")
class DialogueServiceTest {

    private DialogueFixture f;

    @BeforeEach
    void setUp() {
        f = new DialogueFixture();
        f.component(DialogueFixture.demo());
    }

    private boolean anyLine(String needle) {
        return f.lines().stream().anyMatch(l -> l.contains(needle));
    }

    @Nested
    @DisplayName("opening and showing")
    class Showing {

        @Test
        @DisplayName("the start node shows the NPC lines and numbered, clickable replies with the step")
        void startNode() {
            f.open();
            List<String> lines = f.lines();
            assertEquals("Misprint: *squints* I am... no. Wrong line.", lines.get(0));
            assertEquals("Misprint: You are here about the lamps?", lines.get(1));
            assertEquals("  [1] Yes. Why are the lamps dark? {/quest say lamps 1}", lines.get(2));
            assertEquals("  [2] You said a different name. {/quest say name 1}", lines.get(3));
            assertEquals("  [3] Never mind. {/quest say bye 1}", lines.get(4));
            assertEquals(List.of("lamps", "name", "bye"), f.session().shown());
        }

        @Test
        @DisplayName("a failed condition hides the reply; with locked_text it shows a grey line with no click")
        void hiddenAndLocked() {
            f.open();
            f.say("lamps");
            assertTrue(anyLine("(You need 4 glowstone dust.)"), "locked_text line");
            assertFalse(f.lines().stream().anyMatch(l -> l.contains("{/quest say relight")), "relight not clickable");
            assertFalse(anyLine("Who writes your lines?"), "flag-gated reply hidden");
            assertEquals(List.of("snuff"), f.session().shown());
        }

        @Test
        @DisplayName("bare /quest say shows the current node again at the same step")
        void reshow() {
            f.open();
            f.clearLines();
            f.say(null);
            assertTrue(anyLine("{/quest say lamps 1}"));
            assertEquals(1, f.session().step());
        }

        @Test
        @DisplayName("an end node shows its lines and closes the conversation")
        void endNodeCloses() {
            f.inventory.put(Material.GLOWSTONE_DUST, 4);
            f.open();
            f.say("lamps");
            f.say("relight");
            assertTrue(anyLine("The lamps wake, one by one."));
            assertNull(f.session());
            f.say("relight");
            assertEquals(DialogueService.NOT_IN, f.lastLine());
        }
    }

    @Nested
    @DisplayName("refusals change nothing")
    class Refusals {

        @Test
        @DisplayName("no conversation: one line")
        void noSession() {
            f.say("lamps");
            assertEquals(DialogueService.NOT_IN, f.lastLine());
        }

        @Test
        @DisplayName("a forged id, an id of another node and an old step all get the same line")
        void sameLine() {
            f.open();
            f.say("lamps");
            int step = f.session().step();
            f.say("forged");
            assertEquals(DialogueService.NOT_OPEN, f.lastLine());
            f.say("lamps");                        // a greet reply, not shown at this step
            assertEquals(DialogueService.NOT_OPEN, f.lastLine());
            f.say("snuff", "1");                   // shown now, but the click line is from step 1
            assertEquals(DialogueService.NOT_OPEN, f.lastLine());
            assertEquals(step, f.session().step());
            assertTrue(f.events.isEmpty(), "nothing applied: " + f.events);
            assertEquals(QuestState.QUEST_ACTIVE, f.state.get());
        }

        @Test
        @DisplayName("a reply hidden by its condition cannot be typed")
        void hiddenTyped() {
            f.open();
            f.say("lamps");
            f.say("relight");
            assertEquals(DialogueService.NOT_OPEN, f.lastLine());
            f.say("who");
            assertEquals(DialogueService.NOT_OPEN, f.lastLine());
            assertTrue(f.events.isEmpty());
        }

        @Test
        @DisplayName("the condition is checked again at say: items dropped after the show refuse the choice")
        void conditionRechecked() {
            f.inventory.put(Material.GLOWSTONE_DUST, 4);
            f.open();
            f.say("lamps");
            assertTrue(f.session().shown().contains("relight"));
            f.inventory.put(Material.GLOWSTONE_DUST, 1);
            f.say("relight");
            assertEquals(DialogueService.NOT_OPEN, f.lastLine());
            assertEquals(QuestState.QUEST_ACTIVE, f.state.get());
            assertTrue(f.events.isEmpty());
        }

        @Test
        @DisplayName("after timeout_seconds with no say the conversation is gone")
        void timeout() {
            f.open();
            f.clock[0] += 21_000;
            f.say("lamps");
            assertEquals(DialogueService.NOT_IN, f.lastLine());
            assertNull(f.session());
        }

        @Test
        @DisplayName("a refused say still counts as activity for the timeout")
        void refusedSayTouches() {
            f.open();
            f.clock[0] += 15_000;
            f.say("forged");
            assertEquals(DialogueService.NOT_OPEN, f.lastLine());
            f.clock[0] += 15_000;
            f.say("lamps");
            assertTrue(anyLine("Four measures of glowdust"));
        }

        @Test
        @DisplayName("too far from the NPC: refused, the conversation stays open")
        void tooFar() {
            f.open();
            f.standAt(f.world, 30, 64, 0);
            f.say("lamps");
            assertEquals("You are too far from Misprint.", f.lastLine());
            assertNotNull(f.session());
            f.standAt(f.world, 4, 64, 0);
            f.say("lamps");
            assertTrue(anyLine("Four measures of glowdust"));
        }

        @Test
        @DisplayName("another world counts as too far; max_distance 0 turns the check off")
        void otherWorldAndOff() {
            World nether = mock(World.class);
            when(nether.getName()).thenReturn("world_nether");
            f.open();
            f.standAt(nether, 3, 64, 0);
            f.say("lamps");
            assertEquals("You are too far from Misprint.", f.lastLine());

            Map<String, Object> cfg = DialogueFixture.demo();
            cfg.put("max_distance", 0);
            f.component(cfg);
            f.open();
            f.say("lamps");
            assertTrue(anyLine("Four measures of glowdust"));
        }

        @Test
        @DisplayName("the quest moved on another way: the conversation has ended")
        void stateMoved() {
            f.open();
            f.state.set(QuestState.COMPLETED);
            f.say("lamps");
            assertEquals(DialogueService.ENDED, f.lastLine());
            assertNull(f.session());
        }

        @Test
        @DisplayName("a choice while the last one is still applying: One moment...")
        void inFlight() {
            f.inventory.put(Material.GLOWSTONE_DUST, 4);
            f.open();
            f.say("lamps");
            CompletableFuture<Boolean> pending = new CompletableFuture<>();
            f.nextAdvance = pending;
            f.say("relight");
            f.say("snuff");
            assertEquals(DialogueService.ONE_MOMENT, f.lastLine());
            pending.complete(true);
            assertTrue(anyLine("The lamps wake"));
            assertEquals(1, f.events.stream().filter(e -> e.startsWith("advance")).count());
        }

        @Test
        @DisplayName("a second choice within 500 ms is ignored with no line")
        void rateLimit() {
            f.open();
            f.service.say(f.player, f.player, "lamps", null);
            int before = f.lines().size();
            f.clock[0] += 100;
            f.service.say(f.player, f.player, "snuff", null);
            assertEquals(before, f.lines().size());
            assertEquals(QuestState.QUEST_ACTIVE, f.state.get());
        }
    }

    @Nested
    @DisplayName("effects")
    class Effects {

        @Test
        @DisplayName("ending KEEPER: path first, then the advance, then take and give after the commit")
        void keeperOrder() {
            f.inventory.put(Material.GLOWSTONE_DUST, 6);
            f.open();
            f.say("lamps");
            f.say("relight");
            assertEquals(List.of("path KEEPER", "advance COMPLETED", "take 4 GLOWSTONE_DUST", "give relight 1"),
                f.events);
            assertEquals(2, f.inventory.get(Material.GLOWSTONE_DUST));
            assertEquals(QuestState.COMPLETED, f.state.get());
            assertEquals("KEEPER", f.path.get());
        }

        @Test
        @DisplayName("a refused advance takes nothing, gives nothing, sets no flag, and closes with one line")
        void refusedAdvance() {
            Map<String, Object> cfg = DialogueFixture.demo();
            f.component(cfg);
            f.inventory.put(Material.GLOWSTONE_DUST, 4);
            f.advanceCommits = false;
            f.open();
            f.say("lamps");
            f.say("relight");
            assertEquals(DialogueService.NOTHING, f.lastLine());
            assertEquals(4, f.inventory.get(Material.GLOWSTONE_DUST));
            assertFalse(f.events.stream().anyMatch(e -> e.startsWith("take") || e.startsWith("give")), f.events.toString());
            assertNull(f.session());
        }

        @Test
        @DisplayName("set_flag lands at once: the next node already sees it, and the reply that needed its absence hides")
        void flagGate() {
            f.open();
            f.say("name");
            assertTrue(anyLine("I am Misprint."));
            assertTrue(f.store.has(f.player.getUniqueId(), "qa", "heard_name"));
            f.say("back");
            assertTrue(anyLine("Who writes your lines?"), "flag-gated reply opens");
            // Reopen: the name reply is gone now
            f.clearLines();
            f.open();
            assertFalse(anyLine("You said a different name."));
        }

        @Test
        @DisplayName("no advance: take, path, flags, give, in that order; give only once per quest run")
        void noAdvanceOrderAndOnce() {
            Map<String, Object> nodes = new LinkedHashMap<>();
            nodes.put("start", node(List.of("Trade?"),
                option("trade", "Trade.", "take", Map.of("items", List.of(Map.of("item_type", "STICK"))),
                    "sets_path", "TRADER", "set_flag", List.of("traded"),
                    "give", List.of(Map.of("type", "EXPERIENCE", "value", "points", "amount", 5)),
                    "goto", "start"),
                option("bye", "Bye.")));
            Map<String, Object> cfg = new LinkedHashMap<>();
            cfg.put("start", "start");
            cfg.put("nodes", nodes);
            f.component(cfg);
            f.inventory.put(Material.STICK, 3);
            f.open();
            f.say("trade");
            assertEquals(List.of("take 1 STICK", "path TRADER", "give trade 1"), f.events);
            assertTrue(f.store.has(f.player.getUniqueId(), "qa", "traded"));
            assertTrue(f.store.has(f.player.getUniqueId(), "qa", DialogueEffects.gaveFlag("talk", "trade")));
            f.say("trade");
            assertEquals(2, f.events.stream().filter(e -> e.startsWith("take")).count(), "still takes");
            assertEquals(1, f.events.stream().filter(e -> e.startsWith("give")).count(), "gives once");
        }

        @Test
        @DisplayName("currency: hidden with no economy; with one it is withdrawn; a failed withdraw refuses with nothing changed")
        void currency() {
            Map<String, Object> nodes = new LinkedHashMap<>();
            nodes.put("start", node(List.of("Pay?"),
                option("pay", "Pay 5.", "take", Map.of("currency", 5), "set_flag", List.of("paid"), "goto", "start"),
                option("bye", "Bye.")));
            Map<String, Object> cfg = new LinkedHashMap<>();
            cfg.put("start", "start");
            cfg.put("nodes", nodes);
            f.component(cfg);

            f.open();
            assertEquals(List.of("bye"), f.session().shown(), "no economy: hidden");

            f.economy = true;
            f.balance = 7;
            f.open();
            f.say("pay");
            assertEquals(List.of("withdraw 5"), f.events);
            assertEquals(2, f.balance);

            f.balance = 9;
            f.say(null);                    // shown again with enough money
            f.balance = 1;                  // spent elsewhere before the click
            f.say("pay");
            assertEquals(DialogueService.CANNOT_PAY, f.lastLine());
            assertEquals(1, f.events.stream().filter(e -> e.startsWith("withdraw")).count());
        }

        @Test
        @DisplayName("a number picks the n-th open reply, skipping hidden ones")
        void numberPicks() {
            f.open();
            f.say("lamps");                 // open: snuff only (relight locked, who hidden)
            f.say("1");
            assertTrue(anyLine("Dark it stays."));
            assertEquals("SNUFFER", f.path.get());
        }

        @Test
        @DisplayName("ending SNUFFER from a reopened conversation")
        void snufferEnding() {
            f.open();
            f.say("bye");
            assertNull(f.session());
            f.open();
            f.say("lamps");
            f.say("snuff");
            assertEquals(QuestState.COMPLETED, f.state.get());
            assertEquals("SNUFFER", f.path.get());
        }
    }

    @Test
    @DisplayName("quit forgets the session and the cached flags; the sweep drops timed-out sessions")
    void lifecycle() {
        f.open();
        assertTrue(f.flags.isLoaded(f.player.getUniqueId()));
        f.service.forget(f.player.getUniqueId());
        assertNull(f.session());
        assertFalse(f.flags.isLoaded(f.player.getUniqueId()));

        f.open();
        assertEquals(0, f.sessions.sweep(f.clock[0] + 1000));
        assertEquals(1, f.sessions.sweep(f.clock[0] + 21_000));
    }

    @Test
    @DisplayName("open replaces the player's old conversation")
    void openReplaces() {
        f.open();
        DialogueSession first = f.session();
        f.service.open(f.player, f.component, "Misprint", new Location(f.world, 1, 64, 1));
        assertNotSame(first, f.session());
        assertFalse(f.sessions.isCurrent(first));
    }
}
