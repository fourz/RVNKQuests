package org.fourz.RVNKQuests.objective.generic;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.fourz.RVNKQuests.RVNKQuests;
import org.fourz.RVNKQuests.factory.QuestComponentFactory;
import org.fourz.RVNKQuests.quest.DataDrivenQuest;
import org.fourz.RVNKQuests.quest.QuestState;
import org.fourz.RVNKQuests.util.AdvanceFeedback;
import org.fourz.rvnkcore.util.log.LogManager;

import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

/**
 * CRAFT, MINE, PLACE and USE_ITEM objectives (#1655): count a vanilla action until it reaches an
 * amount. Before 1.1.92 the factory built nothing for these four types, so a quest that named one
 * loaded and never advanced.
 *
 * <h3>Config keys</h3>
 * <ul>
 *   <li>{@code item} (CRAFT, USE_ITEM) or {@code block} (MINE, PLACE) — a Material name, or a list of
 *       them; {@code material} is accepted for every type. Omitted: any material counts.</li>
 *   <li>{@code amount} — how many (default 1); {@code required_amount} is accepted too</li>
 *   <li>{@code world} — optional: count only in this world</li>
 *   <li>{@code use} — USE_ITEM only: {@code click} (default, a right-click with the item) or
 *       {@code consume} (eat or drink it)</li>
 *   <li>{@code required_state} — default {@code QUEST_ACTIVE}; {@code advance_state} — default
 *       {@code OBJECTIVE_FOUND}</li>
 *   <li>{@code context_key} — runtime context key for the count (default {@code <type>_count})</li>
 *   <li>{@code requires_path}, {@code sets_path} — XOR branching, as for KILL</li>
 *   <li>{@code description}, {@code advance_message}, {@code on_advance}, {@code waypoint}</li>
 * </ul>
 *
 * <p>Counts are per player and in memory, like KILL: a restart, {@code /quest reload} or a quit starts
 * them again, and so does any action while the player is out of {@code required_state}. An unknown material name fails construction, so {@code quest component add} rejects it and
 * a quest load reports it (#1424) instead of the objective silently never matching.</p>
 */
public class GenericActionObjective implements Listener {

    /** The four action types, with the config key that names their material. */
    public enum Kind {
        CRAFT("item"), MINE("block"), PLACE("block"), USE_ITEM("item");

        private final String materialKey;

        Kind(String materialKey) {
            this.materialKey = materialKey;
        }

        public String materialKey() {
            return materialKey;
        }
    }

    /** How USE_ITEM counts a use. */
    public enum Use { CLICK, CONSUME }

    private final DataDrivenQuest quest;
    private final LogManager logger;
    private final Kind kind;
    private final Set<Material> materials;   // empty = any
    private final int amount;
    private final String worldName;
    private final Use use;
    private final QuestState requiredState;
    private final QuestState advanceState;
    private final String contextKey;
    private final String requiresPath;
    private final String setsPath;
    private final AdvanceFeedback feedback;
    private final Executor mainThread;

    private final Map<UUID, Integer> counts = new ConcurrentHashMap<>();

    public GenericActionObjective(RVNKQuests plugin, DataDrivenQuest quest, Map<String, Object> config, Kind kind) {
        this(plugin, quest, config, kind, AdvanceFeedback.mainThread(plugin));
    }

    /** Test seam: the main-thread executor. */
    GenericActionObjective(RVNKQuests plugin, DataDrivenQuest quest, Map<String, Object> config, Kind kind,
                           Executor mainThread) {
        this.quest = quest;
        this.kind = Objects.requireNonNull(kind, "kind");
        this.logger = LogManager.getInstance(plugin, "GenericActionObjective");

        Object raw = config.containsKey(kind.materialKey()) ? config.get(kind.materialKey()) : config.get("material");
        this.materials = parseMaterials(kind, raw);
        int n = QuestComponentFactory.getIntConfig(config, "amount",
                QuestComponentFactory.getIntConfig(config, "required_amount", 1));
        if (n < 1) {
            throw new IllegalArgumentException(kind + " amount must be 1 or more, got " + n);
        }
        this.amount = n;
        String w = QuestComponentFactory.getStringConfig(config, "world", null);
        this.worldName = w == null || w.isBlank() ? null : w.trim();
        this.use = parseUse(kind, QuestComponentFactory.getStringConfig(config, "use", null));
        this.requiredState = parse(QuestComponentFactory.getStringConfig(config, "required_state", "QUEST_ACTIVE"),
                QuestState.QUEST_ACTIVE);
        this.advanceState = parse(QuestComponentFactory.getStringConfig(config, "advance_state", "OBJECTIVE_FOUND"),
                QuestState.OBJECTIVE_FOUND);
        this.contextKey = QuestComponentFactory.getStringConfig(config, "context_key",
                kind.name().toLowerCase(Locale.ROOT) + "_count");
        this.requiresPath = QuestComponentFactory.getStringConfig(config, "requires_path", null);
        this.setsPath = QuestComponentFactory.getStringConfig(config, "sets_path", null);
        this.feedback = AdvanceFeedback.from(config);
        this.mainThread = mainThread;

        Set<String> known = new HashSet<>(Set.of("objective_type", kind.materialKey(), "material", "amount",
                "required_amount", "world", "required_state", "advance_state", "context_key", "requires_path",
                "sets_path", "description", org.fourz.RVNKQuests.reward.OnAdvanceRewards.CONFIG_KEY, "waypoint"));
        if (kind == Kind.USE_ITEM) known.add("use");
        known.addAll(AdvanceFeedback.configKeys());
        for (String key : config.keySet()) {
            if (!known.contains(key)) {
                logger.warning("Quest '" + quest.getId() + "': " + kind + " ignores unknown config key '" + key + "'");
            }
        }
    }

    // ── Events ───────────────────────────────────────────────────────────────

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (kind != Kind.CRAFT || !(event.getWhoClicked() instanceof Player player)) return;
        ItemStack result = event.getRecipe() != null ? event.getRecipe().getResult() : event.getCurrentItem();
        if (result == null) return;
        int[] ingredients = new int[0];
        if (event.isShiftClick()) {
            ItemStack[] matrix = event.getInventory().getMatrix();
            ingredients = new int[matrix.length];
            for (int i = 0; i < matrix.length; i++) {
                ingredients[i] = matrix[i] == null || matrix[i].getType().isAir() ? 0 : matrix[i].getAmount();
            }
        }
        credit(player, result.getType(), worldOf(player.getWorld()),
                craftedCount(result.getAmount(), event.isShiftClick(), ingredients));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (kind != Kind.MINE) return;
        Block b = event.getBlock();
        credit(event.getPlayer(), b.getType(), worldOf(b.getWorld()), 1);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (kind != Kind.PLACE) return;
        Block b = event.getBlockPlaced();
        credit(event.getPlayer(), b.getType(), worldOf(b.getWorld()), 1);
    }

    /**
     * Not {@code ignoreCancelled}: Bukkit marks every right-click on air as cancelled (there is no
     * block to use), so the item's own verdict, {@code useItemInHand}, decides instead.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onInteract(PlayerInteractEvent event) {
        if (kind != Kind.USE_ITEM || use != Use.CLICK) return;
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (event.useItemInHand() == Event.Result.DENY) return;
        ItemStack item = event.getItem();
        if (item == null || item.getType().isAir()) return;
        credit(event.getPlayer(), item.getType(), worldOf(event.getPlayer().getWorld()), 1);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent event) {
        if (kind != Kind.USE_ITEM || use != Use.CONSUME) return;
        credit(event.getPlayer(), event.getItem().getType(), worldOf(event.getPlayer().getWorld()), 1);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        // A count is a session's progress; a stale one would let a player finish after a reset.
        counts.remove(event.getPlayer().getUniqueId());
    }

    // ── Counting ─────────────────────────────────────────────────────────────

    /**
     * Adds {@code n} actions on {@code material} in {@code world} for the player, and advances them on
     * reaching the amount. Package-private for tests.
     *
     * @return the player's count after this call, or -1 when the action did not count
     */
    int credit(Player player, Material material, String world, int n) {
        if (player == null || n <= 0) return -1;
        if (quest.getStateForPlayer(player) != requiredState) {
            counts.remove(player.getUniqueId());   // left the state (reset, abandon): start again
            return -1;
        }
        if (requiresPath != null && !requiresPath.equals(quest.getPathChoiceCached(player))) return -1;
        if (!materials.isEmpty() && !materials.contains(material)) return -1;
        if (worldName != null && (world == null || !worldName.equalsIgnoreCase(world))) return -1;

        UUID id = player.getUniqueId();
        int count = counts.merge(id, n, Integer::sum);
        quest.setContext(contextKey, count);
        logger.debug(player.getName() + " " + kind + " " + material + " (" + Math.min(count, amount) + "/" + amount
                + ", quest " + quest.getId() + ")");
        if (count >= amount) {
            counts.remove(id);
            if (setsPath != null) quest.setPathChoice(player, setsPath);
            feedback.notifyIfCommitted(player,
                    org.fourz.RVNKQuests.quest.ComponentAdvance.tryAdvance(quest, this, id, advanceState,
                            org.fourz.RVNKQuests.party.PartyBeatContext.of(player.getLocation(), 0.0, requiredState)),
                    mainThread);
        }
        return count;
    }

    /**
     * Items one craft click makes. A plain click makes one result. A shift-click crafts as many times
     * as the scarcest ingredient allows; a full inventory can take fewer, which this cannot see.
     *
     * @param resultAmount items in one result
     * @param shift        whether it was a shift-click
     * @param ingredients  the crafting grid's stack sizes, 0 for an empty slot
     */
    static int craftedCount(int resultAmount, boolean shift, int[] ingredients) {
        if (resultAmount <= 0) return 0;
        if (!shift || ingredients == null) return resultAmount;
        int crafts = Integer.MAX_VALUE;
        for (int a : ingredients) {
            if (a > 0) crafts = Math.min(crafts, a);
        }
        if (crafts == Integer.MAX_VALUE) crafts = 1;
        long total = (long) crafts * resultAmount;
        return total > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) total;
    }

    // ── Parsing ──────────────────────────────────────────────────────────────

    static Set<Material> parseMaterials(Kind kind, Object raw) {
        if (raw == null) return Collections.emptySet();
        Collection<?> names;
        if (raw instanceof Collection<?> c) {
            names = c;
        } else {
            names = java.util.Arrays.asList(raw.toString().split(","));
        }
        Set<Material> out = EnumSet.noneOf(Material.class);
        for (Object o : names) {
            if (o == null) continue;
            String name = o.toString().trim();
            if (name.isEmpty()) continue;
            Material m = Material.matchMaterial(name);
            if (m == null) {
                throw new IllegalArgumentException(kind + " " + kind.materialKey() + " '" + name
                        + "' is not a known material");
            }
            out.add(m);
        }
        return Collections.unmodifiableSet(out);
    }

    private static Use parseUse(Kind kind, String raw) {
        if (raw == null || raw.isBlank()) return Use.CLICK;
        if (kind != Kind.USE_ITEM) return Use.CLICK;
        try {
            return Use.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("USE_ITEM use must be click or consume, got '" + raw + "'");
        }
    }

    private static String worldOf(World w) {
        return w == null ? null : w.getName();
    }

    private static QuestState parse(String s, QuestState fallback) {
        try {
            return QuestState.valueOf(s.toUpperCase(Locale.ROOT));
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    public Kind getKind() {
        return kind;
    }

    public Set<Material> getMaterials() {
        return materials;
    }

    public int getAmount() {
        return amount;
    }

    public Use getUse() {
        return use;
    }
}
