package org.fourz.RVNKQuests.validate;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.fourz.RVNKQuests.RVNKQuests;
import org.fourz.RVNKQuests.data.dto.QuestDTO;
import org.fourz.RVNKQuests.data.dto.RewardDTO;
import org.fourz.RVNKQuests.data.dto.RewardType;
import org.fourz.RVNKQuests.quest.DataDrivenQuest;
import org.fourz.RVNKQuests.quest.Quest;
import org.fourz.RVNKQuests.quest.QuestState;
import org.fourz.RVNKQuests.quest.QuestWorldRequirements;
import org.fourz.RVNKQuests.schema.ComponentSpec.Requirement;
import org.fourz.RVNKQuests.validate.QuestFinding.Code;
import org.fourz.RVNKQuests.validate.QuestFinding.Severity;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * The one check of a quest definition (#2887). {@code POST /quests/validate}, {@code /quest validate}
 * and {@code /quest debug preflight} all call it, so they report the same findings.
 *
 * <h2>Two depths</h2>
 * <ul>
 *   <li><b>Quick</b>: {@link QuestStructureChecks} (keys, state mapping, path to COMPLETED,
 *       prerequisites, rewards) and a dry build of every component with the real factory.</li>
 *   <li><b>Preflight</b>: also the world checks that {@code /quest debug preflight} did alone before:
 *       world active, block identity, NPC tagged, dungeon, region, sky stack, dialogue.</li>
 * </ul>
 *
 * <h2>What it never does</h2>
 * <p>It registers no listener and changes no loaded quest: the components are built on a throw-away
 * {@link DataDrivenQuest} that is never given to the quest manager. It activates no world. With
 * {@code allowChunkLoad} it loads a chunk to read one block and releases every chunk it loaded.</p>
 */
public final class QuestValidationService {

    /** The result of one check. */
    public record Report(String questId, boolean preflight, List<QuestFinding> findings) {

        public boolean valid() {
            return QuestStructureChecks.isValid(findings);
        }

        public int count(Severity severity) {
            int n = 0;
            for (QuestFinding f : findings) {
                if (f.severity() == severity) n++;
            }
            return n;
        }

        /** The JSON shape of the contract (section 4). */
        public Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("questId", questId);
            out.put("valid", valid());
            out.put("preflight", preflight);
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("blocker", count(Severity.BLOCKER));
            summary.put("warning", count(Severity.WARNING));
            summary.put("unverified", count(Severity.UNVERIFIED));
            summary.put("ok", count(Severity.OK));
            out.put("summary", summary);
            List<Map<String, Object>> list = new ArrayList<>();
            for (QuestFinding f : findings) {
                list.add(f.toMap());
            }
            out.put("findings", list);
            return out;
        }
    }

    private final RVNKQuests plugin;

    public QuestValidationService(RVNKQuests plugin) {
        this.plugin = plugin;
    }

    /** Lookups against the running server: loaded quests, and what RVNKCore and RVNKWorlds provide. */
    public QuestStructureChecks.Lookups serverLookups() {
        return new QuestStructureChecks.Lookups() {
            @Override
            public boolean questExists(String questId) {
                return plugin.getQuestManager() == null || plugin.getQuestManager().getQuest(questId).isPresent();
            }

            @Override
            public boolean questStored(String questId) {
                return questExists(questId) || plugin.getQuestManager().isStoredQuest(questId);
            }

            @Override
            public boolean available(Requirement requirement) {
                return requirement.isMetOnThisServer();
            }
        };
    }

    /**
     * Checks a definition.
     *
     * @param quest          the definition, with its rewards and journal rows
     * @param preflight      true to run the world checks too
     * @param allowChunkLoad with preflight: true to load (and release) a chunk to read a block
     * @return the report; the future completes on the main thread or on an RVNKLore thread
     */
    public CompletableFuture<Report> validate(QuestDTO quest, boolean preflight, boolean allowChunkLoad) {
        CompletableFuture<Report> result = new CompletableFuture<>();
        Runnable work = () -> {
            try {
                List<QuestFinding> findings = new ArrayList<>(QuestStructureChecks.check(quest, serverLookups()));
                List<CompletableFuture<List<QuestFinding>>> deferred = new ArrayList<>();
                dryBuild(quest, findings);
                if (preflight) {
                    preflight(quest, findings, allowChunkLoad, deferred);
                }
                addOkLines(quest, findings);
                CompletableFuture.allOf(deferred.toArray(CompletableFuture[]::new)).whenComplete((v, ex) -> {
                    for (CompletableFuture<List<QuestFinding>> f : deferred) {
                        try {
                            findings.addAll(f.getNow(List.of()));
                        } catch (RuntimeException e) {
                            findings.add(QuestFinding.warning(QuestFinding.SCOPE_QUEST, null, null, Code.NOT_CHECKED,
                                "a lookup failed: " + e.getMessage()));
                        }
                    }
                    result.complete(new Report(quest.questId(), preflight, List.copyOf(findings)));
                });
            } catch (RuntimeException e) {
                result.completeExceptionally(e);
            }
        };
        // Components and worlds are read on the main thread: INpcService lookups, chunk reads and the
        // component constructors all expect it.
        if (Bukkit.isPrimaryThread()) {
            work.run();
        } else {
            Bukkit.getScheduler().runTask(plugin, work);
        }
        return result;
    }

    // ── dry build ───────────────────────────────────────────────────────────────────────────────

    /**
     * Builds every component once with the real factory, on a quest object that nothing else holds.
     * A component that already has a blocker is not built again: its defect is known.
     */
    private void dryBuild(QuestDTO quest, List<QuestFinding> findings) {
        if (!(quest.metadata().get("components") instanceof Map<?, ?> components)) return;
        Set<String> blocked = new HashSet<>();
        for (QuestFinding f : findings) {
            if (f.severity() == Severity.BLOCKER && QuestFinding.SCOPE_COMPONENT.equals(f.scope())
                    && f.component() != null) {
                blocked.add(f.component());
            }
        }
        DataDrivenQuest scratch = new DataDrivenQuest(plugin, quest);
        for (Map.Entry<?, ?> entry : components.entrySet()) {
            String id = String.valueOf(entry.getKey());
            if (blocked.contains(id) || !(entry.getValue() instanceof Map<?, ?> raw)) continue;
            Map<String, Object> config = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : raw.entrySet()) {
                config.put(String.valueOf(e.getKey()), e.getValue());
            }
            String problem = scratch.dryBuildComponent(id, config);
            if (problem != null) {
                findings.add(QuestFinding.blocker(QuestFinding.SCOPE_COMPONENT, id,
                    problem.contains("npc_key") ? "npc_key" : null, Code.CONSTRUCTION_FAILED, problem));
            }
        }
    }

    /** One OK line for each component that has no finding, so the report names everything it checked. */
    private static void addOkLines(QuestDTO quest, List<QuestFinding> findings) {
        if (!(quest.metadata().get("components") instanceof Map<?, ?> components)) return;
        Set<String> named = new HashSet<>();
        for (QuestFinding f : findings) {
            if (f.component() != null && !QuestFinding.SCOPE_REWARD.equals(f.scope())) named.add(f.component());
        }
        for (Map.Entry<?, ?> entry : components.entrySet()) {
            String id = String.valueOf(entry.getKey());
            if (named.contains(id) || !(entry.getValue() instanceof Map<?, ?> config)) continue;
            String kind = str(config.get("type")) != null ? str(config.get("type")) : str(config.get("objective_type"));
            findings.add(QuestFinding.ok(QuestFinding.SCOPE_COMPONENT, id, kind + " builds"));
        }
    }

    // ── preflight: the world checks ─────────────────────────────────────────────────────────────

    private void preflight(QuestDTO quest, List<QuestFinding> findings, boolean allowLoad,
                           List<CompletableFuture<List<QuestFinding>>> deferred) {
        Map<String, Object> metadata = quest.metadata();
        Set<String> declared = QuestWorldRequirements.declared(metadata);
        Set<String> unknownWorlds = new HashSet<>();
        if (metadata.get("components") instanceof Map<?, ?> components) {
            for (Map.Entry<?, ?> entry : components.entrySet()) {
                String id = String.valueOf(entry.getKey());
                if (!(entry.getValue() instanceof Map<?, ?> config)) continue;
                checkComponent(id, config, findings, allowLoad, declared, unknownWorlds);
                if ("NPC_DIALOGUE".equalsIgnoreCase(str(config.get("objective_type")))) {
                    checkDialogue(quest.questId(), id, config, metadata, findings, deferred);
                }
            }
        }
        // A world that is not there gets one finding, WORLD_UNKNOWN on its component. The quick check's
        // "not declared" warning for the same world says less, so it goes.
        findings.removeIf(f -> Code.WORLD_NOT_DECLARED.equals(f.code())
            && unknownWorlds.stream().anyMatch(w -> f.message().startsWith("world '" + w + "'")));
        Object perm = metadata.get("required_permission");
        if (perm != null && !perm.toString().isBlank()) {
            findings.add(QuestFinding.ok(QuestFinding.SCOPE_QUEST, null, "start requires " + perm));
        }
        for (RewardDTO reward : quest.rewards()) {
            if (reward.type() == RewardType.DUNGEON_RESET) {
                checkDungeon(QuestFinding.SCOPE_REWARD, reward.rewardId(), "DUNGEON_RESET", reward.value(), findings);
            } else if (reward.type() == RewardType.REGION_FLAG) {
                Map<String, String> meta = reward.metadata();
                checkRegion(QuestFinding.SCOPE_REWARD, reward.rewardId(), "REGION_FLAG", meta.get("world"),
                    reward.value(), meta.get("flag") == null ? "" : meta.get("flag"), findings);
            }
        }
    }

    private void checkComponent(String id, Map<?, ?> config, List<QuestFinding> findings, boolean allowLoad,
                                Set<String> declaredWorlds, Set<String> unknownWorlds) {
        String kind = str(config.get("type"));
        if (kind == null) kind = str(config.get("objective_type"));
        if (kind == null) return;
        String upper = kind.toUpperCase(Locale.ROOT);
        if (upper.equals("NPC_INTERACT") || upper.equals("TALK_TO") || upper.equals("DELIVER")
                || upper.equals("NPC_DIALOGUE")) {
            checkNpc(id, kind, config, findings);
            return;
        }
        if (upper.startsWith("DUNGEON_")) {
            checkDungeon(QuestFinding.SCOPE_COMPONENT, id, kind, str(config.get("dungeon")), findings);
            return;
        }
        if (upper.equals("SKYSTACK_ASCEND") || upper.equals("SKYSTACK_DESCEND")) {
            String msg = org.fourz.RVNKQuests.skystack.SkyStackBridge.describe(str(config.get("stack")),
                str(config.get("layer")));
            String detail = kind + " " + msg.substring(msg.indexOf(':') + 1).trim();
            if (msg.startsWith("ok:")) {
                findings.add(QuestFinding.ok(QuestFinding.SCOPE_COMPONENT, id, detail));
            } else if (msg.startsWith("unverified:")) {
                findings.add(QuestFinding.unverified(QuestFinding.SCOPE_COMPONENT, id, "stack", Code.SKYSTACK_UNKNOWN,
                    detail));
            } else {
                findings.add(QuestFinding.blocker(QuestFinding.SCOPE_COMPONENT, id, "stack", Code.SKYSTACK_UNKNOWN,
                    detail));
            }
            return;
        }
        if (upper.equals("REGION_ENTER")) {
            checkRegion(QuestFinding.SCOPE_COMPONENT, id, kind, str(config.get("world")), str(config.get("region")),
                null, findings);
            return;
        }

        String worldName = str(config.get("world"));
        if (worldName == null) {
            return; // not positional (item discovery, kill counts): nothing to check in a world
        }
        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            // A declared world that is down is an activation problem; an undeclared one is an authoring gap
            // or a wrong name (#1877).
            boolean isDeclared = containsIgnoreCase(declaredWorlds, worldName);
            if (!isDeclared) unknownWorlds.add(worldName);
            findings.add(isDeclared
                ? QuestFinding.blocker(QuestFinding.SCOPE_COMPONENT, id, "world", Code.WORLD_NOT_ACTIVE,
                    "world '" + worldName + "' is DECLARED but not active - activation failed, or "
                        + "quests.preload-required-worlds is false. Try: /world load " + worldName)
                : QuestFinding.blocker(QuestFinding.SCOPE_COMPONENT, id, "world", Code.WORLD_UNKNOWN,
                    "world '" + worldName + "' is not active and NOT declared - check the name, then add it "
                        + "to required_worlds so it is activated on load, or run: /world load " + worldName));
            return;
        }

        Integer x = intOf(config.get("x"));
        Integer y = intOf(config.get("y"));
        Integer z = intOf(config.get("z"));
        if (x == null && y == null && z == null) {
            String detail = "world-scoped in '" + worldName + "' (" + kind + ")";
            if (upper.equals("WORLD_EVENT")) {
                String eventType = str(config.get("event_type"));
                String phase = str(config.get("moon_phase"));
                Integer priority = intOf(config.get("priority"));
                detail = "WORLD_EVENT " + (eventType == null ? "NO event_type" : eventType) + " in '" + worldName
                    + "'" + (phase == null ? "" : " phase=" + phase) + " priority=" + (priority == null ? 10 : priority);
            }
            findings.add(QuestFinding.ok(QuestFinding.SCOPE_COMPONENT, id, detail));
            return;
        }
        if (x == null || y == null || z == null) {
            return; // partial coordinates: QuestStructureChecks reported it
        }
        String where = worldName + " " + x + "," + y + "," + z;

        // A block_type names one block at one place. It is the only claim a chunk read can disprove.
        String blockType = str(config.get("block_type"));
        if (blockType == null) {
            findings.add(QuestFinding.ok(QuestFinding.SCOPE_COMPONENT, id, where));
            return;
        }
        int chunkX = x >> 4;
        int chunkZ = z >> 4;
        boolean wasLoaded = world.isChunkLoaded(chunkX, chunkZ);
        if (!wasLoaded && !allowLoad) {
            findings.add(QuestFinding.unverified(QuestFinding.SCOPE_COMPONENT, id, "block_type",
                Code.CHUNK_NOT_READABLE, where + " - chunk not loaded, block unchecked"));
            return;
        }
        if (!wasLoaded && !world.loadChunk(chunkX, chunkZ, false)) {
            // false = do not generate. A chunk that was never generated is not a broken quest.
            findings.add(QuestFinding.unverified(QuestFinding.SCOPE_COMPONENT, id, "block_type",
                Code.CHUNK_NOT_READABLE, where + " - chunk not generated, block unchecked"));
            return;
        }
        try {
            Block block = world.getBlockAt(x, y, z);
            Material expected = Material.matchMaterial(blockType);
            if (expected == null) {
                findings.add(QuestFinding.blocker(QuestFinding.SCOPE_COMPONENT, id, "block_type", Code.BAD_VALUE,
                    "block_type '" + blockType + "' is not a known material"));
            } else if (block.getType() == expected) {
                findings.add(QuestFinding.ok(QuestFinding.SCOPE_COMPONENT, id, where + " - " + expected.name()
                    + " present"));
            } else {
                findings.add(QuestFinding.blocker(QuestFinding.SCOPE_COMPONENT, id, "block_type", Code.BLOCK_MISMATCH,
                    where + " - expected " + expected.name() + ", found " + block.getType().name()));
            }
        } finally {
            if (!wasLoaded) {
                world.unloadChunk(chunkX, chunkZ, false); // release only what this check loaded
            }
        }
    }

    /** The key must be well-formed and carried by an NPC (#2214). Main thread: INpcService needs it. */
    private void checkNpc(String id, String kind, Map<?, ?> config, List<QuestFinding> findings) {
        String raw = str(config.get("npc_key"));
        if (!org.fourz.RVNKQuests.npc.NpcKeyRules.isValid(raw)) {
            return; // missing or malformed: the structure check or the dry build reported it
        }
        String key = org.fourz.RVNKQuests.npc.NpcKeyRules.normalize(raw);
        if (!org.fourz.RVNKQuests.npc.NpcApi.isPresent()) {
            return; // TYPE_NOT_AVAILABLE is already reported
        }
        org.fourz.rvnkcore.api.service.INpcService npcs =
            org.fourz.rvnkcore.RVNKCore.getServiceSafe(org.fourz.rvnkcore.api.service.INpcService.class);
        if (npcs == null || !npcs.isAvailable()) {
            findings.add(QuestFinding.unverified(QuestFinding.SCOPE_COMPONENT, id, "npc_key", Code.NPC_KEY_UNKNOWN,
                kind + " npc '" + key + "' - no NPC provider (is Citizens installed?)"));
            return;
        }
        Optional<org.fourz.rvnkcore.api.model.NpcRef> ref = npcs.findByKey(key);
        if (ref.isEmpty()) {
            findings.add(QuestFinding.blocker(QuestFinding.SCOPE_COMPONENT, id, "npc_key", Code.NPC_KEY_UNKNOWN,
                kind + " npc '" + key + "' is not tagged - /rvnk npc tag " + key + " <npcId>"));
            return;
        }
        org.fourz.rvnkcore.api.model.NpcRef npc = ref.get();
        String detail = kind + " npc '" + key + "' = " + npc.getDisplayName()
            + (npc.getWorld() == null ? "" : " in '" + npc.getWorld() + "'")
            + (npc.isSpawned() ? "" : " (NOT spawned)");
        findings.add(npc.isSpawned()
            ? QuestFinding.ok(QuestFinding.SCOPE_COMPONENT, id, detail)
            : QuestFinding.warning(QuestFinding.SCOPE_COMPONENT, id, "npc_key", Code.NPC_KEY_UNKNOWN, detail));
    }

    /** The named dungeon must exist on this server (#2371). */
    private void checkDungeon(String scope, String id, String kind, String dungeon, List<QuestFinding> findings) {
        if (dungeon == null || dungeon.isBlank()) {
            return; // the structure check reported the missing id
        }
        if (!org.fourz.RVNKQuests.dungeon.DungeonApi.isPresent()) {
            findings.add(QuestFinding.blocker(scope, id, "dungeon", Code.TYPE_NOT_AVAILABLE,
                kind + " needs RVNKCore 1.5.112-alpha+ (dungeon contract)"));
            return;
        }
        String msg = org.fourz.RVNKQuests.dungeon.DungeonPreflight.describe(dungeon.trim());
        String detail = kind + " " + msg.substring(msg.indexOf(':') + 1).trim();
        findings.add(msg.startsWith("ok:")
            ? QuestFinding.ok(scope, id, detail)
            : QuestFinding.blocker(scope, id, "dungeon", Code.DUNGEON_UNKNOWN, detail));
    }

    /**
     * The region must exist in the world (#2703). For a REGION_FLAG reward ({@code flag} not null) the
     * flag must be a registered WorldGuard flag too.
     */
    private void checkRegion(String scope, String id, String kind, String world, String region, String flag,
                             List<QuestFinding> findings) {
        if (world == null || world.isBlank() || region == null || region.isBlank()) {
            if (QuestFinding.SCOPE_REWARD.equals(scope)) {
                findings.add(QuestFinding.blocker(scope, id, "world", Code.REWARD_BAD,
                    kind + " needs both a world and a region id"));
            }
            return; // for a component the structure check reported the missing key
        }
        if (flag != null && flag.isBlank()) {
            return; // REWARD_BAD for metadata.flag is already reported
        }
        if (!org.fourz.RVNKQuests.region.RegionApi.isPresent()) {
            findings.add(QuestFinding.blocker(scope, id, "region", Code.TYPE_NOT_AVAILABLE,
                kind + " needs RVNKCore 1.5.100-alpha+ (region tool)"));
            return;
        }
        String msg = org.fourz.RVNKQuests.region.RegionLookup.describe(world.trim(),
            region.trim().toLowerCase(Locale.ROOT), flag);
        String detail = kind + " " + msg.substring(msg.indexOf(':') + 1).trim();
        findings.add(msg.startsWith("ok:")
            ? QuestFinding.ok(scope, id, detail)
            : QuestFinding.blocker(scope, id, "region", Code.REGION_UNKNOWN, detail));
    }

    /**
     * The conversation's own checks (#2702): reachable nodes, a way out, named quests loaded, an economy
     * for currency, one conversation per NPC, and the lore entries every {@code has_discovery} names
     * (looked up in RVNKLore, so deferred).
     */
    private void checkDialogue(String questId, String id, Map<?, ?> config, Map<String, Object> metadata,
                               List<QuestFinding> findings,
                               List<CompletableFuture<List<QuestFinding>>> deferred) {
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
            switch (f.level()) {
                case BLOCKER -> findings.add(QuestFinding.blocker(QuestFinding.SCOPE_COMPONENT, id, "nodes",
                    Code.DIALOGUE_BAD, f.detail()));
                case WARNING -> findings.add(QuestFinding.warning(QuestFinding.SCOPE_COMPONENT, id, "nodes",
                    Code.DIALOGUE_BAD, f.detail()));
                case OK -> findings.add(QuestFinding.ok(QuestFinding.SCOPE_COMPONENT, id, f.detail()));
            }
        }

        QuestState state = QuestState.QUEST_ACTIVE;
        for (Map.Entry<?, ?> e : mapping.entrySet()) {
            if (e.getValue() instanceof List<?> list && list.stream().anyMatch(i -> id.equals(String.valueOf(i)))) {
                try {
                    state = QuestState.valueOf(String.valueOf(e.getKey()).toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException ignored) {
                    // a bad state name is reported by the structure check
                }
                break;
            }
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
            if (!(dq.getDefinition().metadata().get("components") instanceof Map<?, ?> components)) continue;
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
    private CompletableFuture<List<QuestFinding>> loreCheck(String id, String loreId) {
        org.fourz.RVNKQuests.integration.ILoreIntegration lore = plugin.getLoreIntegration();
        if (lore == null || !lore.isLoreAvailable()) {
            return CompletableFuture.completedFuture(List.of(QuestFinding.unverified(QuestFinding.SCOPE_COMPONENT, id,
                "nodes", Code.LORE_ENTRY_UNKNOWN,
                "has_discovery '" + loreId + "' - RVNKLore not available, entry unchecked")));
        }
        CompletableFuture<? extends Optional<?>> lookup;
        try {
            lookup = lore.getLoreById(java.util.UUID.fromString(loreId));
        } catch (IllegalArgumentException notUuid) {
            lookup = lore.getLoreByName(loreId);
        }
        return lookup.handle((found, ex) -> {
            if (ex != null) {
                return List.of(QuestFinding.unverified(QuestFinding.SCOPE_COMPONENT, id, "nodes",
                    Code.LORE_ENTRY_UNKNOWN, "has_discovery '" + loreId + "' - lookup failed: " + ex.getMessage()));
            }
            return List.of(found != null && found.isPresent()
                ? QuestFinding.ok(QuestFinding.SCOPE_COMPONENT, id, "has_discovery '" + loreId + "' found in RVNKLore")
                : QuestFinding.warning(QuestFinding.SCOPE_COMPONENT, id, "nodes", Code.LORE_ENTRY_UNKNOWN,
                    "has_discovery '" + loreId + "' is not an RVNKLore entry - that reply never shows"));
        });
    }

    // ── helpers ─────────────────────────────────────────────────────────────────────────────────

    /** Case-insensitive: world-name case varies across migrated worlds (#1627). */
    private static boolean containsIgnoreCase(Set<String> set, String value) {
        for (String item : set) {
            if (item.equalsIgnoreCase(value)) return true;
        }
        return false;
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
}
