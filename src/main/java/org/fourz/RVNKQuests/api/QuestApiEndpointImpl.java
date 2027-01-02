package org.fourz.RVNKQuests.api;

import org.fourz.RVNKQuests.RVNKQuests;
import org.fourz.RVNKQuests.data.IQuestRepository;
import org.fourz.RVNKQuests.data.dto.ObjectiveDTO;
import org.fourz.RVNKQuests.data.dto.QuestDTO;
import org.fourz.RVNKQuests.data.dto.QuestObjectiveProgressDTO;
import org.fourz.RVNKQuests.data.dto.QuestProgressDTO;
import org.fourz.RVNKQuests.data.dto.RewardDTO;
import org.fourz.RVNKQuests.schema.ComponentSpec;
import org.fourz.RVNKQuests.schema.QuestSchemaRegistry;
import org.fourz.RVNKQuests.service.IQuestProgressService;
import org.fourz.RVNKQuests.validate.QuestBodyParser;
import org.fourz.RVNKQuests.validate.QuestStructureChecks;
import org.fourz.RVNKQuests.validate.QuestValidationService;
import org.fourz.rvnkcore.api.model.response.ApiResponse;
import org.fourz.rvnkcore.api.service.IQuestsApiService;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * REST endpoint implementation for RVNKQuests (#2043) — the plugin half of the
 * Quests API. RVNKCore's QuestsController routes {@code /api/quests/*} here once
 * this class is registered against {@link IQuestsApiService} in ServiceRegistry.
 *
 * <p>Read surface only: definitions, one definition, player progress, the component schema and
 * the dry-run validate of the Quest Maker (#2887). Nothing here writes a quest.
 * The {@code assignQuest} default (NOT_SUPPORTED) is deliberately not overridden —
 * assignment crosses the quest state machine and lands separately (#2042 notes).</p>
 *
 * <p>All data comes from the existing repositories/services, never raw SQL, and
 * every method returns without touching the main thread. DTOs are flattened to
 * plain maps so serialization never depends on Gson's record or Instant handling.</p>
 */
public class QuestApiEndpointImpl implements IQuestsApiService {

    private static final int DEFAULT_LIMIT = 50;
    private static final int MAX_LIMIT = 200;

    private final RVNKQuests plugin;
    private final QuestValidationService validation;
    /** One validate at a time per server (#2887): a preflight reads chunks on the main thread. */
    private final java.util.concurrent.atomic.AtomicBoolean validateBusy =
        new java.util.concurrent.atomic.AtomicBoolean();

    public QuestApiEndpointImpl(RVNKQuests plugin) {
        this.plugin = plugin;
        this.validation = new QuestValidationService(plugin);
    }

    // ── IQuestsApiService ────────────────────────────────────────────────────

    @Override
    public CompletableFuture<ApiResponse<?>> getQuests(Map<String, String> params) {
        IQuestRepository repo = plugin.getQuestRepository();
        if (repo == null) {
            return unavailable("quest repository");
        }
        String category = params.get("category");
        int page = parseIntOrDefault(params.get("page"), 1);
        int limit = clamp(parseIntOrDefault(params.get("limit"), DEFAULT_LIMIT), 1, MAX_LIMIT);

        CompletableFuture<List<QuestDTO>> source =
            (category != null && !category.isBlank())
                ? repo.findByCategory(category)
                : repo.findAll();

        boolean summary = "summary".equalsIgnoreCase(params.get("view"));
        return source.<Map<String, Instant>, ApiResponse<?>>thenCombine(stored(repo), (quests, changed) -> {
            int total = quests.size();
            int from = Math.min((page - 1) * limit, total);
            int to = Math.min(from + limit, total);
            List<Map<String, Object>> out = new ArrayList<>();
            for (QuestDTO q : quests.subList(from, to)) {
                out.add(listItem(q, summary, changed));
            }
            return (ApiResponse<?>) ApiResponse.success((Object) out, page, limit, total);
        }).exceptionally(this::internalError);
    }

    /**
     * Reads which quests are stored and when each changed, and gives the quest manager the fresh id
     * set, so the prerequisite check can tell "switched off" from "not a quest" (#2904). A failed
     * read gives an empty map: the fields are then null and the check is as strict as before.
     */
    private CompletableFuture<Map<String, Instant>> stored(IQuestRepository repo) {
        return repo.findLastModified().exceptionally(ex -> Map.of()).thenApply(changed -> {
            if (!changed.isEmpty() && plugin.getQuestManager() != null) {
                plugin.getQuestManager().setStoredQuestIds(changed.keySet());
            }
            return changed;
        });
    }

    /**
     * {@code enabled}: the switch {@code quests.<id>.enable} of the server config (true when the
     * config does not name the quest). {@code loaded}: the quest manager holds the quest, so players
     * can play it. A quest that is not enabled is never loaded at start-up (#2904).
     */
    private void putServerState(Map<String, Object> out, String questId, Map<String, Instant> changed) {
        out.put("enabled", plugin.getConfigManager() == null || plugin.getConfigManager().isQuestEnabled(questId));
        out.put("loaded", plugin.getQuestManager() != null && plugin.getQuestManager().getQuest(questId).isPresent());
        out.put("lastModified", iso(changed.get(questId)));
    }

    /**
     * One item of {@code GET /quests} (#2887). It keeps the fields of before and adds chain, chapter,
     * the counts, {@code valid} (the structure check only: no component is built, no world is read)
     * and the version. {@code view=summary} leaves out the two large fields.
     */
    private Map<String, Object> listItem(QuestDTO q, boolean summary, Map<String, Instant> changed) {
        Map<String, Object> out = questSummary(q);
        if (summary) {
            out.remove("metadata");
            out.remove("description");
        }
        Map<String, Object> metadata = q.metadata();
        Object chain = metadata.get("chain");
        out.put("chain", chain == null ? null : String.valueOf(chain));
        out.put("chapter", metadata.get("chapter") instanceof Number n ? (Object) n.intValue() : null);
        out.put("componentCount", metadata.get("components") instanceof Map<?, ?> c ? c.size() : 0);
        out.put("rewardCount", q.rewards().size());
        boolean valid;
        try {
            valid = QuestStructureChecks.isValid(QuestStructureChecks.check(q, validation.serverLookups()));
        } catch (RuntimeException e) {
            plugin.getLogger().warning("Quest API: structure check of '" + q.questId() + "' failed: " + e);
            valid = false;
        }
        out.put("valid", valid);
        out.put("version", QuestVersion.of(q));
        putServerState(out, q.questId(), changed);
        return out;
    }

    @Override
    public CompletableFuture<ApiResponse<?>> getQuestById(String questId) {
        IQuestRepository repo = plugin.getQuestRepository();
        if (repo == null) {
            return unavailable("quest repository");
        }
        return repo.findById(questId).thenCompose(opt -> {
            if (opt.isEmpty()) {
                return CompletableFuture.completedFuture(
                    ApiResponse.error("NOT_FOUND", "No quest with id '" + questId + "'"));
            }
            QuestDTO quest = opt.get();
            // findById may not hydrate the child lists; fetch them explicitly.
            CompletableFuture<List<ObjectiveDTO>> objectives = repo.findObjectives(questId);
            CompletableFuture<List<RewardDTO>> rewards = repo.findRewards(questId);
            CompletableFuture<Map<String, Instant>> changed = stored(repo);
            return changed.thenCompose(times -> objectives.thenCombine(rewards, (objs, rews) -> {
                Map<String, Object> out = questSummary(quest);
                // #2904: the time of the last change, null when the table has none. The version is
                // the lock of the write step, not this time.
                putServerState(out, questId, times);
                out.put("version", QuestVersion.of(quest.withObjectives(objs).withRewards(rews)));
                out.put("objectives", objs.stream().map(this::objective).toList());
                out.put("rewards", rews.stream().map(this::reward).toList());
                return (ApiResponse<?>) ApiResponse.success(out);
            }));
        }).exceptionally(this::internalError);
    }

    @Override
    public CompletableFuture<ApiResponse<?>> getPlayerProgress(String playerUuid) {
        IQuestProgressService progress = plugin.getQuestProgressService();
        if (progress == null) {
            return unavailable("quest progress service");
        }
        UUID uuid;
        try {
            uuid = UUID.fromString(playerUuid);
        } catch (IllegalArgumentException e) {
            return CompletableFuture.completedFuture(
                ApiResponse.error("INVALID_REQUEST", "Not a UUID: '" + playerUuid + "'"));
        }
        return progress.getAllProgress(uuid).<ApiResponse<?>>thenCompose(records -> {
            List<CompletableFuture<Map<String, Object>>> rows = new ArrayList<>();
            for (QuestProgressDTO rec : records) {
                rows.add(progress.getAllObjectives(uuid, rec.questId())
                    .thenApply(objs -> {
                        Map<String, Object> row = progressRow(rec);
                        row.put("objectives", objs.stream().map(this::objectiveProgress).toList());
                        return row;
                    }));
            }
            return CompletableFuture.allOf(rows.toArray(new CompletableFuture[0]))
                .thenApply(ignored -> {
                    List<Map<String, Object>> out = rows.stream().map(CompletableFuture::join).toList();
                    Map<String, Object> body = new LinkedHashMap<>();
                    body.put("playerUuid", uuid.toString());
                    body.put("quests", out);
                    return (ApiResponse<?>) ApiResponse.success(body);
                });
        }).exceptionally(this::internalError);
    }

    // ── Quest Maker step 1 (#2887): schema and dry-run validate ─────────────────────────────────

    @Override
    public CompletableFuture<ApiResponse<?>> getSchema() {
        try {
            String version = plugin.getDescription().getVersion();
            return CompletableFuture.completedFuture(ApiResponse.success(
                QuestSchemaRegistry.toSchema(version, ComponentSpec.Requirement::isMetOnThisServer)));
        } catch (RuntimeException e) {
            return CompletableFuture.completedFuture(internalError(e));
        }
    }

    /**
     * {@code POST /api/quests/validate}. Body: {@code {"questId": "..."}} for the stored quest, or
     * {@code {"quest": {...}}} in the shape of {@code GET /quests/{id}}; optional {@code "preflight": true}
     * for the world checks. A dry run: it writes nothing (see {@link QuestValidationService}).
     * One check runs at a time; a second call meanwhile answers BUSY.
     */
    @Override
    public CompletableFuture<ApiResponse<?>> validateQuest(String requestBody) {
        IQuestRepository repo = plugin.getQuestRepository();
        if (repo == null) {
            return unavailable("quest repository");
        }
        Map<?, ?> body;
        try {
            body = new com.google.gson.Gson().fromJson(requestBody, Map.class);
        } catch (RuntimeException e) {
            body = null;
        }
        if (body == null) {
            return badBody("The body is not a JSON object.");
        }
        Object questIdRaw = body.get("questId");
        Object questRaw = body.get("quest");
        if ((questIdRaw == null) == (questRaw == null)) {
            return badBody("Give exactly one of 'questId' (the stored quest) or 'quest' (a definition).");
        }
        boolean preflight = Boolean.TRUE.equals(body.get("preflight"))
            || "true".equalsIgnoreCase(String.valueOf(body.get("preflight")));

        CompletableFuture<java.util.Optional<QuestDTO>> source;
        if (questRaw != null) {
            if (!(questRaw instanceof Map<?, ?> questMap)) {
                return badBody("'quest' must be an object.");
            }
            try {
                source = CompletableFuture.completedFuture(java.util.Optional.of(QuestBodyParser.parse(questMap)));
            } catch (IllegalArgumentException e) {
                return badBody(e.getMessage());
            }
        } else {
            String questId = String.valueOf(questIdRaw);
            source = repo.findById(questId).thenCompose(opt -> {
                if (opt.isEmpty()) {
                    return CompletableFuture.completedFuture(java.util.Optional.<QuestDTO>empty());
                }
                // findById may not hydrate the child lists; fetch them explicitly.
                return repo.findObjectives(questId).thenCombine(repo.findRewards(questId),
                    (objs, rews) -> java.util.Optional.of(opt.get().withObjectives(objs).withRewards(rews)));
            });
        }

        if (!validateBusy.compareAndSet(false, true)) {
            return CompletableFuture.completedFuture(
                ApiResponse.error("BUSY", "Another quest validation is running on this server. Try again."));
        }
        return stored(repo).thenCompose(ids -> source).<ApiResponse<?>>thenCompose(opt -> {
            if (opt.isEmpty()) {
                return CompletableFuture.completedFuture(
                    ApiResponse.error("NOT_FOUND", "No quest with id '" + questIdRaw + "'"));
            }
            // A REST preflight may load a chunk to read a block; the service releases what it loaded.
            return validation.validate(opt.get(), preflight, true)
                .thenApply(report -> (ApiResponse<?>) ApiResponse.success(report.toMap()));
        }).exceptionally(this::internalError).whenComplete((r, ex) -> validateBusy.set(false));
    }

    private static CompletableFuture<ApiResponse<?>> badBody(String message) {
        return CompletableFuture.completedFuture(ApiResponse.error("VALIDATION_FAILED", message));
    }

    // ── DTO flattening ───────────────────────────────────────────────────────

    private Map<String, Object> questSummary(QuestDTO q) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("questId", q.questId());
        out.put("name", q.name());
        out.put("description", q.description());
        out.put("category", q.category());
        out.put("repeatable", q.repeatable());
        out.put("cooldownMinutes", q.cooldownMinutes());
        out.put("prerequisites", q.prerequisites());
        out.put("createdAt", iso(q.createdAt()));
        out.put("metadata", q.metadata());
        return out;
    }

    private Map<String, Object> objective(ObjectiveDTO o) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("objectiveId", o.objectiveId());
        out.put("type", o.type() != null ? o.type().name() : null);
        out.put("target", o.target());
        out.put("requiredAmount", o.requiredAmount());
        out.put("description", o.description());
        out.put("order", o.order());
        out.put("metadata", new LinkedHashMap<>(o.metadata()));
        return out;
    }

    private Map<String, Object> reward(RewardDTO r) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("rewardId", r.rewardId());
        out.put("type", r.type() != null ? r.type().name() : null);
        out.put("value", r.value());
        out.put("amount", r.amount());
        out.put("description", r.description());
        // #2887: once, loreId, pool_id, displayName and mode live here; before, they could not be read.
        out.put("metadata", new LinkedHashMap<>(r.metadata()));
        return out;
    }

    private Map<String, Object> progressRow(QuestProgressDTO rec) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("questId", rec.questId());
        out.put("state", rec.state() != null ? rec.state().name() : null);
        out.put("pathChoice", rec.pathChoice());
        out.put("startedAt", iso(rec.startedAt()));
        out.put("completedAt", iso(rec.completedAt()));
        return out;
    }

    private Map<String, Object> objectiveProgress(QuestObjectiveProgressDTO o) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("objectiveId", o.objectiveId());
        out.put("progressCount", o.progressCount());
        out.put("targetCount", o.targetCount());
        out.put("completed", o.completed());
        out.put("completedAt", iso(o.completedAt()));
        return out;
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private static String iso(Instant t) {
        return t == null ? null : t.toString();
    }

    private static int parseIntOrDefault(String value, int fallback) {
        if (value == null) return fallback;
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    /**
     * {@code POST /api/quests/guide} (#2591): the same control as {@code /quest guide}. The body is parsed here;
     * the players are found and changed on the main thread.
     */
    @Override
    public CompletableFuture<ApiResponse<?>> guide(String requestBody) {
        org.fourz.RVNKQuests.waypoint.WaypointService svc = plugin.getWaypointService();
        if (svc == null) {
            return unavailable("waypoint service");
        }
        org.fourz.RVNKQuests.waypoint.GuideRequest req;
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> body = new com.google.gson.Gson().fromJson(requestBody, Map.class);
            req = org.fourz.RVNKQuests.waypoint.GuideRequest.fromMap(body);
        } catch (RuntimeException e) {
            req = null;
        }
        if (req == null) {
            return CompletableFuture.completedFuture(ApiResponse.error("INVALID_REQUEST", "The body is not a JSON object."));
        }
        if (req.isError()) {
            return CompletableFuture.completedFuture(ApiResponse.error("INVALID_REQUEST", req.error()));
        }
        CompletableFuture<ApiResponse<?>> out = new CompletableFuture<>();
        org.fourz.RVNKQuests.waypoint.GuideRequest r = req;
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            try {
                org.fourz.RVNKQuests.waypoint.GuideControl.Outcome o =
                    org.fourz.RVNKQuests.waypoint.GuideControl.apply(r, svc, plugin.getServer());
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("ok", o.ok());
                data.put("results", o.lines());
                out.complete(ApiResponse.success(data));
            } catch (RuntimeException e) {
                out.complete(internalError(e));
            }
        });
        return out;
    }

    private CompletableFuture<ApiResponse<?>> unavailable(String what) {
        return CompletableFuture.completedFuture(
            ApiResponse.error("INTERNAL_ERROR", "RVNKQuests " + what + " is not initialised"));
    }

    private ApiResponse<?> internalError(Throwable t) {
        plugin.getLogger().warning("Quest API request failed: " + t.getMessage());
        return ApiResponse.error("INTERNAL_ERROR", "Quest data lookup failed");
    }
}
