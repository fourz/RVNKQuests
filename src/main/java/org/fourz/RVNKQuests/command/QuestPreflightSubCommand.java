package org.fourz.RVNKQuests.command;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.fourz.RVNKQuests.RVNKQuests;
import org.fourz.RVNKQuests.data.IQuestRepository;
import org.fourz.RVNKQuests.data.dto.RewardDTO;
import org.fourz.RVNKQuests.quest.DataDrivenQuest;
import org.fourz.RVNKQuests.quest.Quest;
import org.fourz.RVNKQuests.quest.QuestState;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * {@code /quest debug preflight <quest> [--no-load] [--force]} — checks every precondition a quest
 * needs before a player can complete it (#1867).
 *
 * <p>Replaces a manual console checklist. Preflighting one chain by hand took roughly a dozen
 * round-trips — world state, dimension key, chunk load, block identity, lore-item page count — and
 * still ended on an unanswered question. That is a checklist, so it belongs in code.</p>
 *
 * <h2>Three outcomes, deliberately</h2>
 *
 * <p>{@link Severity#UNVERIFIED} is not a failure. A component whose chunk cannot be read tells us
 * nothing about whether it is correct, and reporting "not readable" as "broken" condemns healthy
 * content — the same distinction {@code PortalService.verify()} draws (#1859). Only
 * {@link Severity#BLOCKER} means a player would actually be stopped.</p>
 *
 * <h2>What it will and will not load</h2>
 *
 * <p>Chunks are loaded on demand and released afterwards if this command loaded them: cheap,
 * local, and fully reversible.</p>
 *
 * <p>Worlds are <b>not</b> activated. A world's lifecycle (RAW -> IMPORTED -> ACTIVE) belongs to
 * RVNKWorlds and is backed by its own database state; forcing one up from here with
 * {@code Bukkit.createWorld} would load the level while leaving RVNKWorlds' record saying otherwise.
 * An inactive world is reported as a blocker with the exact remedy instead.</p>
 *
 * @since 1.1.15
 */
public class QuestPreflightSubCommand extends BaseSubCommand {

    /** How much a finding matters. Order is significant — worst first in the summary. */
    private enum Severity {
        BLOCKER("&c", "BLOCKER"),
        WARNING("&e", "warning"),
        UNVERIFIED("&6", "unverified"),
        OK("&a", "ok");

        final String colour;
        final String label;

        Severity(String colour, String label) {
            this.colour = colour;
            this.label = label;
        }
    }

    /** One line of the report. */
    private record Finding(Severity severity, String subject, String detail) {
    }

    public QuestPreflightSubCommand(RVNKQuests plugin) {
        super(plugin, "preflight", "Check a quest's world/block/reward preconditions",
                "/quest debug preflight <quest> [--no-load] [--force]", "rvnkquests.admin", false);
    }

    @Override
    protected boolean executeSubCommand(CommandSender sender, String[] args) {
        if (!validateArgs(sender, args, 1)) return true;

        String questId = args[0];

        // Loading a chunk is a mutation, however brief. On Dev that is free; on a tier with players
        // in it the operator decided it must be asked for explicitly (#1867).
        // Shared with fire/trace/session (#2093) so one rule governs every tier gate.
        String tier = org.fourz.RVNKQuests.util.ServerTier.resolve();
        boolean devTier = org.fourz.RVNKQuests.util.ServerTier.isDev(tier);
        boolean forced = false;
        boolean suppressed = false;
        for (String arg : args) {
            if (arg.equalsIgnoreCase("--no-load")) suppressed = true;
            if (arg.equalsIgnoreCase("--force")) forced = true;
        }
        boolean allowLoad = !suppressed && (devTier || forced);
        if (!devTier && !forced && !suppressed) {
            // Name the tier. "Not Dev" alone leaves an operator unable to tell a correctly-gated
            // production run from a Dev box whose identity failed to resolve.
            sendMessage(sender, "&7Tier is &e" + (tier == null ? "unknown" : tier)
                + "&7 (not Dev) - reporting readiness without loading chunks."
                + " Add &e--force&7 to load and release them.");
        }

        Optional<Quest> found = plugin.getQuestManager().getQuest(questId);
        if (found.isEmpty()) {
            sendErrorMessage(sender, "No quest registered with id '" + questId + "'.");
            return true;
        }
        if (!(found.get() instanceof DataDrivenQuest quest)) {
            sendErrorMessage(sender, "Quest '" + questId + "' is not data-driven; nothing to preflight.");
            return true;
        }

        List<Finding> findings = new ArrayList<>();
        Map<String, Object> metadata = quest.getDefinition().metadata();

        // Checks that need an asynchronous lookup (RVNKLore for NPC_DIALOGUE has_discovery, #2702)
        // return their findings here; they join the report with the rewards.
        List<java.util.concurrent.CompletableFuture<List<Finding>>> deferred = new ArrayList<>();
        checkComponents(quest.getId(), metadata, findings, allowLoad, deferred);
        checkStateMapping(metadata, findings);
        checkPrerequisites(quest, findings);

        // Rewards come from the repository asynchronously; render the whole report once they land so
        // the output is not interleaved across ticks.
        IQuestRepository repo = plugin.getQuestRepository();
        java.util.concurrent.CompletableFuture<Void> late = java.util.concurrent.CompletableFuture
            .allOf(deferred.toArray(java.util.concurrent.CompletableFuture[]::new)).handle((v, ex) -> null);
        if (repo == null) {
            findings.add(new Finding(Severity.WARNING, "rewards", "repository unavailable - not checked"));
            late.thenRun(() -> Bukkit.getScheduler().runTask(plugin, () -> {
                addDeferred(deferred, findings);
                report(sender, questId, findings);
            }));
            return true;
        }

        repo.findRewards(questId)
            .handle((rewards, ex) -> {
                if (ex != null) {
                    findings.add(new Finding(Severity.WARNING, "rewards", "lookup failed: " + ex));
                } else {
                    checkRewards(rewards, findings);
                }
                return null;
            })
            .thenCombine(late, (a, b) -> null)
            .thenRun(() -> Bukkit.getScheduler().runTask(plugin, () -> {
                addDeferred(deferred, findings);
                report(sender, questId, findings);
            }));

        return true;
    }

    /** Appends the findings of the asynchronous checks; a failed one adds a warning. Main thread. */
    private static void addDeferred(List<java.util.concurrent.CompletableFuture<List<Finding>>> deferred,
                                    List<Finding> findings) {
        for (var f : deferred) {
            try {
                findings.addAll(f.getNow(List.of()));
            } catch (RuntimeException e) {
                findings.add(new Finding(Severity.WARNING, "lookup", "failed: " + e.getMessage()));
            }
        }
    }

    // ── Components ──────────────────────────────────────────────────────────────

    /** Case-insensitive membership — world-name case varies across migrated worlds (#1627). */
    private static boolean containsIgnoreCase(java.util.Set<String> set, String value) {
        for (String item : set) {
            if (item.equalsIgnoreCase(value)) return true;
        }
        return false;
    }

    private void checkComponents(String questId, Map<String, Object> metadata, List<Finding> findings, boolean allowLoad,
                                 List<java.util.concurrent.CompletableFuture<List<Finding>>> deferred) {
        // Declared worlds (#1876) — needed to tell an authoring gap from a runtime failure below.
        java.util.Set<String> declared =
                org.fourz.RVNKQuests.quest.QuestWorldRequirements.declared(metadata);

        Object componentsObj = metadata.get("components");
        if (!(componentsObj instanceof Map<?, ?> components) || components.isEmpty()) {
            findings.add(new Finding(Severity.BLOCKER, "components",
                    "none defined - the quest can never advance"));
            return;
        }

        for (Map.Entry<?, ?> entry : components.entrySet()) {
            String id = String.valueOf(entry.getKey());
            if (!(entry.getValue() instanceof Map<?, ?> config)) {
                findings.add(new Finding(Severity.BLOCKER, id, "malformed component definition"));
                continue;
            }
            checkComponent(id, config, findings, allowLoad, declared);
            String kind = str(config.get("objective_type"));
            if ("NPC_DIALOGUE".equalsIgnoreCase(kind)) {
                checkDialogue(questId, id, config, metadata, findings, deferred);
            }
        }

        // Declared-but-unused costs memory: a declared world is activated whether anything uses it.
        java.util.Set<String> unused =
                org.fourz.RVNKQuests.quest.QuestWorldRequirements.unusedDeclarations(metadata);
        if (!unused.isEmpty()) {
            findings.add(new Finding(Severity.WARNING, "required_worlds",
                    "declared but never referenced (activated for nothing): " + String.join(", ", unused)));
        }
    }

    private void checkComponent(String id, Map<?, ?> config, List<Finding> findings, boolean allowLoad,
                                java.util.Set<String> declaredWorlds) {
        String kindForNpc = str(config.get("type"));
        if (kindForNpc == null) kindForNpc = str(config.get("objective_type"));
        if ("NPC_INTERACT".equalsIgnoreCase(kindForNpc) || "TALK_TO".equalsIgnoreCase(kindForNpc)
                || "DELIVER".equalsIgnoreCase(kindForNpc) || "NPC_DIALOGUE".equalsIgnoreCase(kindForNpc)) {
            checkNpcComponent(id, kindForNpc, config, findings);
            return;
        }
        if (kindForNpc != null && kindForNpc.toUpperCase(java.util.Locale.ROOT).startsWith("DUNGEON_")) {
            checkDungeon(id, kindForNpc, str(config.get("dungeon")), findings);
            return;
        }
        if ("SKYSTACK_ASCEND".equalsIgnoreCase(kindForNpc) || "SKYSTACK_DESCEND".equalsIgnoreCase(kindForNpc)) {
            // #2704: the stack must be an RVNKWorlds group with an enabled sky stack (and the layer).
            String msg = org.fourz.RVNKQuests.skystack.SkyStackBridge.describe(str(config.get("stack")),
                    str(config.get("layer")));
            Severity sev = msg.startsWith("ok:") ? Severity.OK
                    : msg.startsWith("unverified:") ? Severity.UNVERIFIED : Severity.BLOCKER;
            findings.add(new Finding(sev, id, kindForNpc + " " + msg.substring(msg.indexOf(':') + 1).trim()));
            return;
        }
        if ("REGION_ENTER".equalsIgnoreCase(kindForNpc)) {
            checkRegion(id, kindForNpc, str(config.get("world")), str(config.get("region")), null, findings);
            return;
        }

        String worldName = str(config.get("world"));
        if (worldName == null) {
            // Not every component is positional (item discovery, kill counts). Nothing to check.
            return;
        }

        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            // Three-way distinction (#1877). "Not active" alone made an authoring gap look like an
            // ops problem: the TFAH Ch1 chain declared nothing at all, and the only hint was a
            // suggestion to run /world load by hand after every restart (#1874).
            boolean isDeclared = containsIgnoreCase(declaredWorlds, worldName);
            String detail = isDeclared
                    ? "world '" + worldName + "' is DECLARED but not active - activation failed, or "
                      + "quests.preload-required-worlds is false. Try: /world load " + worldName
                    : "world '" + worldName + "' is not active and NOT declared - add it to "
                      + "required_worlds so it is activated on load, or run: /world load " + worldName;
            findings.add(new Finding(Severity.BLOCKER, id, detail));
            return;
        }

        Integer x = intOf(config.get("x"));
        Integer y = intOf(config.get("y"));
        Integer z = intOf(config.get("z"));

        // Plenty of components are world-scoped but not positional: LECTERN_BOOK_IN_HAND and
        // ITEM_DISCOVERY match on the item's identity anywhere in the world, and demanding
        // coordinates from them reports a healthy quest as broken. Absent-entirely is fine;
        // PARTIAL coordinates are the real authoring mistake, so those still fail.
        boolean anyCoord = x != null || y != null || z != null;
        boolean allCoords = x != null && y != null && z != null;
        if (!anyCoord) {
            String kind = str(config.get("type"));
            if (kind == null) kind = str(config.get("objective_type"));
            // WORLD_EVENT carries its whole identity in event_type, so "(WORLD_EVENT)" alone tells
            // an operator nothing about which event they are waiting for (#1017).
            String detail = "world-scoped in '" + worldName + "'"
                    + (kind == null ? "" : " (" + kind + ")");
            if ("WORLD_EVENT".equalsIgnoreCase(kind)) {
                String eventType = str(config.get("event_type"));
                String phase = str(config.get("moon_phase"));
                Integer priority = intOf(config.get("priority"));
                detail = "WORLD_EVENT " + (eventType == null ? "NO event_type" : eventType)
                        + " in '" + worldName + "'"
                        + (phase == null ? "" : " phase=" + phase)
                        + " priority=" + (priority == null ? 10 : priority);
            }
            findings.add(new Finding(Severity.OK, id, detail));
            return;
        }
        if (!allCoords) {
            findings.add(new Finding(Severity.BLOCKER, id,
                    "partial coordinates - x/y/z must all be set or all be omitted"));
            return;
        }

        String where = worldName + " " + x + "," + y + "," + z;

        // A block_type component asserts a specific block exists at those coordinates. That is the
        // only claim we can actually falsify here, so it is the only one worth loading a chunk for.
        String blockType = str(config.get("block_type"));
        if (blockType == null) {
            findings.add(new Finding(Severity.OK, id, where));
            return;
        }

        int chunkX = x >> 4;
        int chunkZ = z >> 4;
        boolean wasLoaded = world.isChunkLoaded(chunkX, chunkZ);
        if (!wasLoaded && !allowLoad) {
            // Unverified, never blocker: an unread chunk says nothing about whether the block is
            // right, and reporting "not readable" as "broken" condemns healthy content (#1859).
            findings.add(new Finding(Severity.UNVERIFIED, id,
                    where + " - chunk not loaded, block unchecked"));
            return;
        }
        if (!wasLoaded && !world.loadChunk(chunkX, chunkZ, false)) {
            // false = do not generate. A chunk that has never been generated is not a broken quest.
            findings.add(new Finding(Severity.UNVERIFIED, id,
                    where + " - chunk not generated, block unchecked"));
            return;
        }

        try {
            Block block = world.getBlockAt(x, y, z);
            Material expected = Material.matchMaterial(blockType);
            if (expected == null) {
                findings.add(new Finding(Severity.BLOCKER, id,
                        "block_type '" + blockType + "' is not a known material"));
            } else if (block.getType() == expected) {
                findings.add(new Finding(Severity.OK, id, where + " - " + expected.name() + " present"));
            } else {
                findings.add(new Finding(Severity.BLOCKER, id, where + " - expected " + expected.name()
                        + ", found " + block.getType().name()));
            }
        } finally {
            // Only release what we loaded; never unload a chunk a player is standing in.
            if (!wasLoaded) {
                world.unloadChunk(chunkX, chunkZ, false);
            }
        }
    }

    // ── State machine ───────────────────────────────────────────────────────────

    /**
     * A component that no state maps to registers zero listeners and silently never fires — the
     * failure mode behind more than one "the quest loads but does nothing" report.
     */
    private void checkStateMapping(Map<String, Object> metadata, List<Finding> findings) {
        Object mappingObj = metadata.get("state_mapping");
        if (!(mappingObj instanceof Map<?, ?> mapping) || mapping.isEmpty()) {
            findings.add(new Finding(Severity.BLOCKER, "state_mapping",
                    "missing - components register no listeners and the quest never advances"));
            return;
        }

        List<String> mapped = new ArrayList<>();
        for (Object value : mapping.values()) {
            if (value instanceof List<?> list) {
                for (Object item : list) mapped.add(String.valueOf(item));
            } else if (value != null) {
                mapped.add(String.valueOf(value));
            }
        }

        Object componentsObj = metadata.get("components");
        if (componentsObj instanceof Map<?, ?> components) {
            for (Object key : components.keySet()) {
                String id = String.valueOf(key);
                if (!mapped.contains(id)) {
                    findings.add(new Finding(Severity.BLOCKER, "state_mapping",
                            "component '" + id + "' is in no state - it will never fire"));
                }
            }
        }

        for (Object key : mapping.keySet()) {
            String state = String.valueOf(key);
            if (!isValidState(state)) {
                findings.add(new Finding(Severity.BLOCKER, "state_mapping",
                        "'" + state + "' is not a QuestState"));
            }
        }
    }

    private void checkPrerequisites(DataDrivenQuest quest, List<Finding> findings) {
        Object perm = quest.getDefinition().metadata().get("required_permission");
        if (perm != null && !perm.toString().isBlank()) {
            findings.add(new Finding(Severity.OK, "permission",
                    "start requires " + perm + " (#2353)"));
        }
        for (String prereq : quest.getDefinition().prerequisites() == null
                ? List.<String>of() : quest.getDefinition().prerequisites()) {
            if (plugin.getQuestManager().getQuest(prereq).isEmpty()) {
                findings.add(new Finding(Severity.BLOCKER, "prereq",
                        "'" + prereq + "' is not registered - this quest can never start"));
            } else {
                findings.add(new Finding(Severity.OK, "prereq", prereq));
            }
        }
    }

    // ── Rewards ─────────────────────────────────────────────────────────────────

    /**
     * Reports what each reward would actually grant, not its raw fields.
     *
     * <p>EXPERIENCE reads {@code value} as the mode and {@code amount} as the quantity. A quest
     * shipped with {@code value: '800'} / {@code amount: 1} and granted <b>one</b> experience point
     * while its text promised 800; the raw fields looked plausible and nothing surfaced it.</p>
     */
    private void checkRewards(List<RewardDTO> rewards, List<Finding> findings) {
        if (rewards == null || rewards.isEmpty()) {
            findings.add(new Finding(Severity.WARNING, "rewards", "none configured"));
            return;
        }

        for (RewardDTO reward : rewards) {
            String type = String.valueOf(reward.type());
            String value = reward.value();
            int amount = reward.amount();

            if ("DUNGEON_RESET".equals(type)) {
                checkDungeon("reward " + reward.rewardId(), type, value, findings);
                continue;
            }

            if ("REGION_FLAG".equals(type)) {
                Map<String, String> meta = reward.metadata();
                if (meta.get("flag_value") == null || meta.get("flag_value").isBlank()) {
                    findings.add(new Finding(Severity.BLOCKER, "reward " + reward.rewardId(),
                            "REGION_FLAG has no metadata.flag_value (use 'clear' to remove the flag)"));
                    continue;
                }
                checkRegion("reward " + reward.rewardId(), type, meta.get("world"), value,
                        meta.get("flag") == null ? "" : meta.get("flag"), findings);
                continue;
            }

            if ("EXPERIENCE".equals(type)) {
                boolean numericMode = value != null && value.chars().allMatch(Character::isDigit);
                if (numericMode) {
                    findings.add(new Finding(Severity.BLOCKER, "reward " + reward.rewardId(),
                            "grants " + amount + " xp, not " + value
                                    + " - value is the mode (points|levels), amount is the quantity"));
                } else {
                    findings.add(new Finding(Severity.OK, "reward " + reward.rewardId(),
                            amount + " " + (value == null ? "points" : value)));
                }
                continue;
            }

            findings.add(new Finding(Severity.OK, "reward " + reward.rewardId(),
                    type + " " + (value == null ? "" : value) + (amount > 1 ? " x" + amount : "")));
        }
    }

    // ── Report ──────────────────────────────────────────────────────────────────

    private void report(CommandSender sender, String questId, List<Finding> findings) {
        sendMessage(sender, "&6=== preflight &f" + questId + " &6===");

        Map<Severity, Integer> counts = new LinkedHashMap<>();
        for (Finding f : findings) {
            counts.merge(f.severity(), 1, Integer::sum);
            sendMessage(sender, "  " + f.severity().colour + pad(f.severity().label) + "&7"
                    + pad2(f.subject()) + "&f" + f.detail());
        }

        int blockers = counts.getOrDefault(Severity.BLOCKER, 0);
        int warnings = counts.getOrDefault(Severity.WARNING, 0);
        int unverified = counts.getOrDefault(Severity.UNVERIFIED, 0);

        String summary = blockers + " blocker" + (blockers == 1 ? "" : "s")
                + ", " + warnings + " warning" + (warnings == 1 ? "" : "s")
                + ", " + unverified + " unverified";
        sendMessage(sender, (blockers > 0 ? "&c" : warnings > 0 ? "&e" : "&a") + summary);

        if (unverified > 0) {
            sendMessage(sender, "&7  unverified = could not be read (chunk unloaded or ungenerated),"
                    + " not known to be broken");
        }
    }

    // ── Helpers ─────────────────────────────────────────────────────────────────

    private static String pad(String s) {
        return String.format("%-11s", s);
    }

    private static String pad2(String s) {
        return String.format("%-18s", s.length() > 17 ? s.substring(0, 17) : s);
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static Integer intOf(Object o) {
        if (o instanceof Number n) return n.intValue();
        if (o == null) return null;
        try {
            return (int) Double.parseDouble(String.valueOf(o));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static boolean isValidState(String name) {
        for (QuestState state : QuestState.values()) {
            if (state.name().equalsIgnoreCase(name)) return true;
        }
        return false;
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length <= 1) {
            String partial = args.length == 1 ? args[0].toLowerCase(Locale.ROOT) : "";
            for (Quest quest : plugin.getQuestManager().getAllQuests()) {
                if (quest.getId().toLowerCase(Locale.ROOT).startsWith(partial)) out.add(quest.getId());
            }
        } else if (args.length == 2) {
            String partial = args[1].toLowerCase(Locale.ROOT);
            if ("--no-load".startsWith(partial)) out.add("--no-load");
            if ("--force".startsWith(partial)) out.add("--force");
        }
        return out;
    }

    /**
     * NPC_INTERACT / TALK_TO (#2214): the key must be well-formed and carried by an NPC. Runs on
     * the command thread (main), which is where INpcService lookups must happen.
     */
    /**
     * #2702: the conversation's own checks (design 6.2) - one state only, reachable nodes, a way out,
     * named quests loaded, an economy for currency, one conversation per NPC, and the lore entries
     * every {@code has_discovery} names (looked up in RVNKLore, so deferred).
     */
    private void checkDialogue(String questId, String id, Map<?, ?> config, Map<String, Object> metadata,
                               List<Finding> findings,
                               List<java.util.concurrent.CompletableFuture<List<Finding>>> deferred) {
        Map<?, ?> mapping = metadata.get("state_mapping") instanceof Map<?, ?> m ? m : Map.of();
        List<org.fourz.RVNKQuests.dialogue.DialoguePreflight.Finding> result =
            org.fourz.RVNKQuests.dialogue.DialoguePreflight.check(questId, id, config, mapping,
                new org.fourz.RVNKQuests.dialogue.DialoguePreflight.Lookups() {
                    @Override
                    public boolean questLoaded(String other) {
                        return plugin.getQuestManager().getQuest(other).isPresent();
                    }

                    @Override
                    public List<String> otherDialogueQuests(String npcKey) {
                        return dialogueQuestsOn(npcKey, questId);
                    }

                    @Override
                    public boolean economyAvailable() {
                        return org.fourz.RVNKQuests.service.reward.EconomyAccess.isAvailable();
                    }
                });
        for (var f : result) {
            Severity sev = switch (f.level()) {
                case BLOCKER -> Severity.BLOCKER;
                case WARNING -> Severity.WARNING;
                case OK -> Severity.OK;
            };
            findings.add(new Finding(sev, id, f.detail()));
        }

        QuestState state = QuestState.QUEST_ACTIVE;
        List<String> buckets = new ArrayList<>();
        for (Map.Entry<?, ?> e : mapping.entrySet()) {
            if (e.getValue() instanceof List<?> list && list.stream().anyMatch(i -> id.equals(String.valueOf(i)))) {
                buckets.add(String.valueOf(e.getKey()));
            }
        }
        if (!buckets.isEmpty() && isValidState(buckets.get(0))) {
            state = QuestState.valueOf(buckets.get(0).toUpperCase(Locale.ROOT));
        }
        for (String loreId : org.fourz.RVNKQuests.dialogue.DialoguePreflight.loreIds(config, state)) {
            deferred.add(loreCheck(id, loreId));
        }
    }

    /** Quests other than {@code questId} with an NPC_DIALOGUE on the key. */
    private List<String> dialogueQuestsOn(String npcKey, String questId) {
        List<String> out = new ArrayList<>();
        for (Quest q : plugin.getQuestManager().getAllQuests()) {
            if (q.getId().equals(questId) || !(q instanceof DataDrivenQuest dq)) continue;
            Object comps = dq.getDefinition().metadata().get("components");
            if (!(comps instanceof Map<?, ?> components)) continue;
            for (Object c : components.values()) {
                if (c instanceof Map<?, ?> cfg && "NPC_DIALOGUE".equalsIgnoreCase(str(cfg.get("objective_type")))
                        && org.fourz.RVNKQuests.npc.NpcKeyRules.matches(npcKey, str(cfg.get("npc_key")))) {
                    out.add(q.getId());
                    break;
                }
            }
        }
        return out;
    }

    /** has_discovery: the lore entry must exist in RVNKLore (by entry UUID, else by name). */
    private java.util.concurrent.CompletableFuture<List<Finding>> loreCheck(String id, String loreId) {
        org.fourz.RVNKQuests.integration.ILoreIntegration lore = plugin.getLoreIntegration();
        if (lore == null || !lore.isLoreAvailable()) {
            return java.util.concurrent.CompletableFuture.completedFuture(List.of(new Finding(Severity.UNVERIFIED, id,
                    "has_discovery '" + loreId + "' - RVNKLore not available, entry unchecked")));
        }
        java.util.concurrent.CompletableFuture<? extends Optional<?>> lookup;
        try {
            java.util.UUID uuid = java.util.UUID.fromString(loreId);
            lookup = lore.getLoreById(uuid);
        } catch (IllegalArgumentException notUuid) {
            lookup = lore.getLoreByName(loreId);
        }
        return lookup.handle((found, ex) -> {
            if (ex != null) {
                return List.of(new Finding(Severity.UNVERIFIED, id, "has_discovery '" + loreId + "' - lookup failed: "
                        + ex.getMessage()));
            }
            return List.of(found != null && found.isPresent()
                    ? new Finding(Severity.OK, id, "has_discovery '" + loreId + "' found in RVNKLore")
                    : new Finding(Severity.WARNING, id, "has_discovery '" + loreId
                        + "' is not an RVNKLore entry - that reply never shows"));
        });
    }

    /** #2371: the named dungeon must exist on this server, and the RVNKCore contract must be present. */
    private void checkDungeon(String id, String kind, String dungeon, List<Finding> findings) {
        if (dungeon == null || dungeon.isBlank()) {
            findings.add(new Finding(Severity.BLOCKER, id, kind + " has no dungeon id"));
            return;
        }
        if (!org.fourz.RVNKQuests.dungeon.DungeonApi.isPresent()) {
            findings.add(new Finding(Severity.BLOCKER, id, kind + " needs RVNKCore 1.5.112-alpha+ (dungeon contract)"));
            return;
        }
        String msg = org.fourz.RVNKQuests.dungeon.DungeonPreflight.describe(dungeon.trim());
        findings.add(new Finding(msg.startsWith("ok:") ? Severity.OK : Severity.BLOCKER, id,
                kind + " " + msg.substring(msg.indexOf(':') + 1).trim()));
    }

    /**
     * #2703: the region must exist in the world, with WorldGuard behind RVNKCore's region tool. For a
     * REGION_FLAG reward ({@code flag} non-null) the flag must be a registered WorldGuard flag too.
     */
    private void checkRegion(String id, String kind, String world, String region, String flag,
                             List<Finding> findings) {
        if (world == null || world.isBlank() || region == null || region.isBlank()) {
            findings.add(new Finding(Severity.BLOCKER, id, kind + " needs both a world and a region id"));
            return;
        }
        if (flag != null && flag.isBlank()) {
            findings.add(new Finding(Severity.BLOCKER, id, kind + " has no metadata.flag"));
            return;
        }
        if (!org.fourz.RVNKQuests.region.RegionApi.isPresent()) {
            findings.add(new Finding(Severity.BLOCKER, id, kind + " needs RVNKCore 1.5.100-alpha+ (region tool)"));
            return;
        }
        String msg = org.fourz.RVNKQuests.region.RegionLookup.describe(world.trim(),
                region.trim().toLowerCase(Locale.ROOT), flag);
        findings.add(new Finding(msg.startsWith("ok:") ? Severity.OK : Severity.BLOCKER, id,
                kind + " " + msg.substring(msg.indexOf(':') + 1).trim()));
    }

    private void checkNpcComponent(String id, String kind, Map<?, ?> config, List<Finding> findings) {
        String raw = str(config.get("npc_key"));
        if (!org.fourz.RVNKQuests.npc.NpcKeyRules.isValid(raw)) {
            findings.add(new Finding(Severity.BLOCKER, id, kind + " npc_key "
                    + (raw == null ? "missing" : "'" + raw + "' invalid")
                    + " - needs " + org.fourz.RVNKQuests.npc.NpcKeyRules.KEY_FORMAT));
            return;
        }
        String key = org.fourz.RVNKQuests.npc.NpcKeyRules.normalize(raw);
        if (!org.fourz.RVNKQuests.npc.NpcApi.isPresent()) {
            findings.add(new Finding(Severity.BLOCKER, id,
                    kind + " needs RVNKCore 1.5.99-alpha+ (NPC bridge) - npc '" + key + "' unchecked"));
            return;
        }
        org.fourz.rvnkcore.api.service.INpcService npcs =
                org.fourz.rvnkcore.RVNKCore.getServiceSafe(org.fourz.rvnkcore.api.service.INpcService.class);
        if (npcs == null || !npcs.isAvailable()) {
            findings.add(new Finding(Severity.UNVERIFIED, id,
                    kind + " npc '" + key + "' - no NPC provider (is Citizens installed?)"));
            return;
        }
        java.util.Optional<org.fourz.rvnkcore.api.model.NpcRef> ref = npcs.findByKey(key);
        if (ref.isEmpty()) {
            findings.add(new Finding(Severity.BLOCKER, id, kind + " npc '" + key
                    + "' is not tagged - /rvnk npc tag " + key + " <npcId>"));
            return;
        }
        org.fourz.rvnkcore.api.model.NpcRef npc = ref.get();
        findings.add(new Finding(npc.isSpawned() ? Severity.OK : Severity.WARNING, id,
                kind + " npc '" + key + "' = " + npc.getDisplayName()
                        + (npc.getWorld() == null ? "" : " in '" + npc.getWorld() + "'")
                        + (npc.isSpawned() ? "" : " (NOT spawned)")));
    }
}
