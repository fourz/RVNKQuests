package org.fourz.RVNKQuests.dialogue;

import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.fourz.RVNKQuests.RVNKQuests;
import org.fourz.RVNKQuests.data.IPlayerFlagStore;
import org.fourz.RVNKQuests.data.dto.RewardDTO;
import org.fourz.RVNKQuests.objective.generic.DeliverItemMatch;
import org.fourz.RVNKQuests.party.PartyBeatContext;
import org.fourz.RVNKQuests.quest.DataDrivenQuest;
import org.fourz.RVNKQuests.quest.QuestState;
import org.fourz.RVNKQuests.service.PlayerFlagService;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A dialogue engine with no server (#2702): a fake runtime with a material-count inventory and an
 * event log, an in-memory flag store, a mocked quest whose state and path live in references, and
 * the real component and service. Main-thread hops run inline.
 */
final class DialogueFixture {

    final List<String> events = new ArrayList<>();
    final Map<CommandSender, List<String>> sent = new HashMap<>();
    final Map<Material, Integer> inventory = new EnumMap<>(Material.class);
    final long[] clock = {1_000_000L};
    final AtomicReference<QuestState> state = new AtomicReference<>(QuestState.QUEST_ACTIVE);
    final AtomicReference<String> path = new AtomicReference<>(null);
    final MemoryFlagStore store = new MemoryFlagStore();
    final PlayerFlagService flags = new PlayerFlagService(store, events::add);
    final FakeRuntime runtime = new FakeRuntime();
    final DialogueSessionManager sessions = new DialogueSessionManager();
    final DialogueService service = new DialogueService(runtime, sessions, flags);

    /** What the next advance does: null = commit at once; else the future handed back. */
    CompletableFuture<Boolean> nextAdvance;
    boolean advanceCommits = true;
    boolean economy = false;
    int balance = 0;
    final Map<String, Boolean> discoveries = new HashMap<>();
    final Map<String, Boolean> doneQuests = new HashMap<>();

    final World world;
    final Player player;
    final DataDrivenQuest quest;
    GenericNpcDialogueObjective component;

    DialogueFixture() {
        world = mock(World.class);
        when(world.getName()).thenReturn("world");
        player = mock(Player.class);
        UUID id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        when(player.getName()).thenReturn("Tester");
        when(player.isOnline()).thenReturn(true);
        when(player.getWorld()).thenReturn(world);
        standAt(world, 0, 64, 0);

        quest = mock(DataDrivenQuest.class);
        when(quest.getId()).thenReturn("qa");
        when(quest.getStateForPlayer(any(Player.class))).thenAnswer(inv -> state.get());
        when(quest.getPathChoiceCached(any(Player.class))).thenAnswer(inv -> path.get());
        when(quest.getPathChoice(any(UUID.class))).thenAnswer(inv -> CompletableFuture.completedFuture(path.get()));
        when(quest.setPathChoice(any(Player.class), anyString())).thenAnswer(inv -> {
            path.set(inv.getArgument(1));
            events.add("path " + inv.getArgument(1));
            return CompletableFuture.completedFuture(null);
        });
        when(quest.tryAdvanceStateForPlayer(any(UUID.class), any(QuestState.class), isNull(PartyBeatContext.class)))
            .thenAnswer(inv -> {
                QuestState target = inv.getArgument(1);
                events.add("advance " + target);
                if (nextAdvance != null) {
                    CompletableFuture<Boolean> f = nextAdvance;
                    nextAdvance = null;
                    return f.thenApply(ok -> {
                        if (Boolean.TRUE.equals(ok)) state.set(target);
                        return ok;
                    });
                }
                if (advanceCommits) state.set(target);
                return CompletableFuture.completedFuture(advanceCommits);
            });
        when(quest.getComponent(anyString())).thenAnswer(inv ->
            component != null && component.getComponentId().equals(inv.getArgument(0)) ? component : null);
    }

    void standAt(World w, double x, double y, double z) {
        when(player.getLocation()).thenReturn(new Location(w, x, y, z));
    }

    /** Builds the component under QUEST_ACTIVE from the given nodes config. */
    GenericNpcDialogueObjective component(Map<String, Object> config) {
        Map<String, Object> cfg = new LinkedHashMap<>(config);
        cfg.putIfAbsent("objective_type", "NPC_DIALOGUE");
        cfg.putIfAbsent("npc_key", "gloam_misprint");
        cfg.putIfAbsent("required_state", "QUEST_ACTIVE");
        component = new GenericNpcDialogueObjective(mock(RVNKQuests.class), quest, "talk", cfg);
        return component;
    }

    /** Opens the conversation as a click would, with the NPC 3 blocks away. */
    void open() {
        service.open(player, component, "Misprint", new Location(world, 3, 64, 0));
    }

    void say(String id) {
        clock[0] += 1000;
        service.say(player, player, id, null);
    }

    void say(String id, String step) {
        clock[0] += 1000;
        service.say(player, player, id, step);
    }

    /** Every line sent to the player, colours stripped. */
    List<String> lines() {
        return sent.getOrDefault(player, List.of());
    }

    String lastLine() {
        List<String> l = lines();
        return l.isEmpty() ? null : l.get(l.size() - 1);
    }

    void clearLines() {
        sent.clear();
    }

    DialogueSession session() {
        return sessions.get(player.getUniqueId());
    }

    /** The demo conversation of docs/design/npc-dialogue.md 3.2, as plain maps. */
    static Map<String, Object> demo() {
        Map<String, Object> nodes = new LinkedHashMap<>();
        nodes.put("greet", node(List.of("&7*squints* &fI am... no. Wrong line.", "You are here about the lamps?"),
            option("lamps", "Yes. Why are the lamps dark?", "goto", "lamps"),
            option("name", "You said a different name.", "if", List.of(Map.of("lacks_flag", "heard_name")),
                "set_flag", List.of("heard_name"), "goto", "misprint"),
            option("bye", "Never mind.", "end", true)));
        nodes.put("misprint", node(List.of("I am Misprint."), option("back", "About the lamps...", "goto", "lamps")));
        nodes.put("lamps", node(List.of("Four measures of glowdust would wake them."),
            option("relight", "Here is the glowdust.",
                "if", List.of(Map.of("has_item", Map.of("item_type", "GLOWSTONE_DUST", "amount", 4))),
                "locked_text", "(You need 4 glowstone dust.)",
                "take", Map.of("items", List.of(Map.of("item_type", "GLOWSTONE_DUST", "amount", 4))),
                "sets_path", "KEEPER", "advance_state", "COMPLETED",
                "give", List.of(Map.of("reward_id", "keeper_xp", "type", "EXPERIENCE", "value", "points", "amount", 100)),
                "goto", "end_keeper"),
            option("snuff", "Leave them dark.", "sets_path", "SNUFFER", "advance_state", "COMPLETED",
                "goto", "end_snuff"),
            option("who", "Who writes your lines?", "if", List.of(Map.of("has_flag", "heard_name")),
                "goto", "author")));
        nodes.put("author", node(List.of("The Archivist."), option("back2", "About the lamps...", "goto", "lamps")));
        nodes.put("end_keeper", node(List.of("The lamps wake, one by one.")));
        nodes.put("end_snuff", node(List.of("Dark it stays.")));
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("start", "greet");
        config.put("timeout_seconds", 20);
        config.put("nodes", nodes);
        return config;
    }

    @SafeVarargs
    static Map<String, Object> node(List<String> npc, Map<String, Object>... options) {
        Map<String, Object> n = new LinkedHashMap<>();
        n.put("npc", npc);
        if (options.length > 0) n.put("options", List.of(options));
        return n;
    }

    static Map<String, Object> option(String id, String text, Object... kv) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("id", id);
        o.put("text", text);
        for (int i = 0; i + 1 < kv.length; i += 2) o.put(String.valueOf(kv[i]), kv[i + 1]);
        return o;
    }

    final class FakeRuntime implements DialogueRuntime {
        @Override public long now() { return clock[0]; }
        @Override public void runOnMain(Runnable task) { task.run(); }
        @Override public DataDrivenQuest findQuest(String questId) { return "qa".equals(questId) ? quest : null; }

        @Override
        public int countItems(Player p, DeliverItemMatch match) {
            return inventory.getOrDefault(match.getItemType(), 0);
        }

        @Override
        public int takeItems(Player p, DeliverItemMatch match, int amount) {
            int have = inventory.getOrDefault(match.getItemType(), 0);
            int take = Math.min(have, amount);
            inventory.put(match.getItemType(), have - take);
            events.add("take " + take + " " + match.getItemType());
            return take;
        }

        @Override public boolean economyAvailable() { return economy; }
        @Override public boolean canPay(Player p, int amount) { return economy && balance >= amount; }

        @Override
        public String withdraw(Player p, int amount) {
            if (!economy || balance < amount) return "not enough money";
            balance -= amount;
            events.add("withdraw " + amount);
            return null;
        }

        @Override
        public CompletableFuture<Boolean> hasDiscovery(UUID playerId, String loreId) {
            Boolean v = discoveries.get(loreId);
            return v == null ? CompletableFuture.failedFuture(new IllegalStateException("lore down"))
                : CompletableFuture.completedFuture(v);
        }

        @Override
        public CompletableFuture<Boolean> questDone(UUID playerId, String questId) {
            return CompletableFuture.completedFuture(doneQuests.getOrDefault(questId, false));
        }

        @Override
        public void give(Player p, DataDrivenQuest q, String componentId, String optionId, List<RewardDTO> rewards) {
            events.add("give " + optionId + " " + rewards.size());
        }

        @Override
        public void send(CommandSender to, List<DialogueLine> lines) {
            List<String> out = sent.computeIfAbsent(to, k -> new ArrayList<>());
            for (DialogueLine l : lines) {
                out.add(ChatColor.stripColor(l.text()) + (l.clickable() ? " {" + l.command() + "}" : ""));
            }
        }

        @Override public void debug(String message) { }
        @Override public void warn(String message) { events.add("WARN " + message); }
    }

    /** In-memory {@link IPlayerFlagStore}; completes at once. */
    static final class MemoryFlagStore implements IPlayerFlagStore {
        final Map<UUID, Map<String, Set<String>>> rows = new ConcurrentHashMap<>();

        @Override
        public CompletableFuture<Map<String, Set<String>>> loadPlayer(UUID playerId) {
            Map<String, Set<String>> copy = new HashMap<>();
            rows.getOrDefault(playerId, Map.of()).forEach((q, f) -> copy.put(q, new TreeSet<>(f)));
            return CompletableFuture.completedFuture(copy);
        }

        @Override
        public CompletableFuture<Boolean> set(UUID playerId, String questId, String flag) {
            return CompletableFuture.completedFuture(rows.computeIfAbsent(playerId, k -> new HashMap<>())
                .computeIfAbsent(questId, k -> new TreeSet<>()).add(flag));
        }

        @Override
        public CompletableFuture<Boolean> clear(UUID playerId, String questId, String flag) {
            Set<String> f = rows.getOrDefault(playerId, Map.of()).get(questId);
            return CompletableFuture.completedFuture(f != null && f.remove(flag));
        }

        @Override
        public CompletableFuture<Integer> clearQuest(UUID playerId, String questId) {
            Set<String> f = rows.getOrDefault(playerId, new HashMap<>()).remove(questId);
            return CompletableFuture.completedFuture(f == null ? 0 : f.size());
        }

        boolean has(UUID playerId, String questId, String flag) {
            Set<String> f = rows.getOrDefault(playerId, Map.of()).get(questId);
            return f != null && f.contains(flag);
        }
    }
}
