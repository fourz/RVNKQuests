package org.fourz.RVNKQuests.quest;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.fourz.RVNKQuests.RVNKQuests;
import org.fourz.RVNKQuests.data.dto.QuestDTO;
import org.fourz.RVNKQuests.data.dto.RewardDTO;
import org.fourz.RVNKQuests.factory.QuestComponentFactory;
import org.fourz.RVNKQuests.service.IJournalService;
import org.fourz.RVNKQuests.service.IRewardService;
import org.fourz.rvnkcore.util.log.LogManager;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A quest driven entirely by metadata from a QuestDTO definition.
 * Replaces hardcoded quest classes with a generic, data-driven implementation.
 *
 * <p>Components (triggers, objectives) are created by {@link QuestComponentFactory}
 * based on the quest's metadata. Inter-component communication happens via the
 * shared {@code runtimeContext} map.</p>
 */
public class DataDrivenQuest extends AbstractQuest {

    private final QuestDTO definition;
    private final QuestComponentFactory componentFactory;

    /** Shared runtime context for inter-component state (e.g., spawned entity refs). */
    private final Map<String, Object> runtimeContext = new ConcurrentHashMap<>();

    /** Cached listeners per state, created during initialize(). */
    private final Map<QuestState, List<Listener>> stateListeners = new EnumMap<>(QuestState.class);

    /** Parsed from the {@code notify} metadata block (#2266); the definition is immutable. */
    private final QuestNotifyPolicy notifyPolicy;

    /** Each component's {@code on_advance} rewards, sorted by reward_id (#2267). Absent = none. */
    private final Map<String, List<RewardDTO>> onAdvanceRewards;

    /** Problems found while reading notify / on_advance / once / waypoint, logged at initialize. */
    private final List<String> engineKeyProblems = new ArrayList<>();

    /** Each component's waypoint (#2264), authored or derived by {@code waypoints: auto}. */
    private final Map<String, org.fourz.RVNKQuests.waypoint.Waypoint> waypoints;

    /** The waypoints active in each state, precomputed so the tick task never walks metadata (#2264). */
    private final Map<QuestState, List<org.fourz.RVNKQuests.waypoint.Waypoint>> waypointSets;

    public DataDrivenQuest(RVNKQuests plugin, QuestDTO definition) {
        super(plugin, definition.questId(), definition.name());
        this.definition = definition;
        this.componentFactory = new QuestComponentFactory(plugin, this);
        this.notifyPolicy = QuestNotifyPolicy.fromMetadata(definition.metadata());
        this.onAdvanceRewards = parseOnAdvance(definition.metadata(), engineKeyProblems);
        engineKeyProblems.addAll(QuestNotifyPolicy.problems(definition.metadata()));
        this.waypoints = org.fourz.RVNKQuests.waypoint.WaypointParser.parseAll(definition.metadata(), engineKeyProblems);
        this.waypointSets = org.fourz.RVNKQuests.waypoint.WaypointResolver.activeSets(definition.metadata(), waypoints);
        for (RewardDTO reward : definition.rewards()) {
            String once = reward.metadata().get(org.fourz.RVNKQuests.service.OnceRewards.METADATA_KEY);
            if (once != null && !org.fourz.RVNKQuests.service.OnceRewards.isOnceServer(reward)) {
                engineKeyProblems.add("reward '" + reward.rewardId() + "' once '" + once
                    + "' is not 'server' - ignored, fires on every completion");
            }
        }
    }

    /** Reads every component's {@code on_advance} list. */
    private static Map<String, List<RewardDTO>> parseOnAdvance(Map<String, Object> metadata, List<String> problems) {
        Map<String, List<RewardDTO>> out = new LinkedHashMap<>();
        if (metadata == null || !(metadata.get("components") instanceof Map<?, ?> components)) {
            return out;
        }
        for (Map.Entry<?, ?> e : components.entrySet()) {
            if (!(e.getValue() instanceof Map<?, ?> config)) continue;
            Object raw = config.get(org.fourz.RVNKQuests.reward.OnAdvanceRewards.CONFIG_KEY);
            if (raw == null) continue;
            String componentId = String.valueOf(e.getKey());
            List<RewardDTO> rewards = org.fourz.RVNKQuests.reward.OnAdvanceRewards.parse(componentId, raw, problems);
            if (!rewards.isEmpty()) {
                out.put(componentId, List.copyOf(rewards));
            }
        }
        return out;
    }

    @Override
    public QuestNotifyPolicy getNotifyPolicy() {
        return notifyPolicy;
    }

    /** True when any state of this quest has a component with a waypoint (#2264). */
    public boolean hasWaypoints() {
        return !waypointSets.isEmpty();
    }

    /** Every component's waypoint, by component id (#2264). Immutable. */
    public Map<String, org.fourz.RVNKQuests.waypoint.Waypoint> getWaypoints() {
        return waypoints;
    }

    /**
     * The waypoints of the components active in {@code state}, in state_mapping order (#2264).
     * Immutable and cheap: computed once when the quest loads.
     */
    public List<org.fourz.RVNKQuests.waypoint.Waypoint> getActiveWaypoints(QuestState state) {
        if (state == null) return List.of();
        List<org.fourz.RVNKQuests.waypoint.Waypoint> set = waypointSets.get(state);
        return set != null ? set : List.of();
    }

    /**
     * Author-facing problems with {@code notify}, {@code on_advance}, {@code once} (#2266-#2268) and
     * {@code waypoint} (#2264).
     * None of them stops the quest loading; each falls back to the old behaviour.
     */
    public List<String> getEngineKeyProblems() {
        return List.copyOf(engineKeyProblems);
    }

    /**
     * The {@code on_advance} rewards of a component, sorted by reward_id (#2267).
     *
     * @param componentId the component id, any case
     * @return the rewards; empty when the component has none
     */
    public List<RewardDTO> getOnAdvanceRewards(String componentId) {
        if (componentId == null) return List.of();
        List<RewardDTO> exact = onAdvanceRewards.get(componentId);
        if (exact != null) return exact;
        for (Map.Entry<String, List<RewardDTO>> e : onAdvanceRewards.entrySet()) {
            if (e.getKey().equalsIgnoreCase(componentId)) return e.getValue();
        }
        return List.of();
    }

    /** The component id a live listener was built for, or null (#2702). */
    public String componentIdOf(Listener component) {
        return componentFactory.componentIdOf(component);
    }

    /** The live component built for this id, or null (#2702). */
    public Listener getComponent(String componentId) {
        return componentFactory.getCachedComponent(componentId);
    }

    /**
     * The commit hook for a live component listener, or null when it has no {@code on_advance}
     * (#2267). Components pass it to
     * {@link #tryAdvanceStateForPlayer(UUID, QuestState, org.fourz.RVNKQuests.party.PartyBeatContext, java.util.function.Consumer)}
     * through {@link ComponentAdvance}.
     */
    public java.util.function.Consumer<UUID> onAdvanceHook(Listener component) {
        return onAdvanceHook(componentFactory.componentIdOf(component));
    }

    /**
     * The commit hook for a component id, or null when it has no {@code on_advance} (#2267).
     *
     * <p>The hook runs once for each player whose advance on this component committed. It hops to
     * the main thread, claims any {@code once: server} entries, and delivers the rest through the
     * reward service, in reward_id order. An offline player gets nothing, and it is logged.</p>
     */
    public java.util.function.Consumer<UUID> onAdvanceHook(String componentId) {
        List<RewardDTO> rewards = getOnAdvanceRewards(componentId);
        if (rewards.isEmpty()) return null;
        String id = componentId;
        return playerUuid -> runOnMain(() -> deliverOnAdvance(id, playerUuid, rewards));
    }

    /**
     * The beat line for party members, or null when the component has no {@code advance_message} (#2418).
     *
     * <p>The firer hears the line through the component's own {@code AdvanceFeedback.notifyIfCommitted}. A member
     * whose state moved with the party used to hear nothing. This hook runs per committed player, like
     * {@link #onAdvanceHook(Listener)}, skips the firer, and sends the same line on the main thread.</p>
     */
    public java.util.function.Consumer<UUID> memberFeedbackHook(Listener component, UUID firer) {
        return memberFeedbackHook(componentFactory.componentIdOf(component), firer);
    }

    /** {@link #memberFeedbackHook(Listener, UUID)} by component id. */
    public java.util.function.Consumer<UUID> memberFeedbackHook(String componentId, UUID firer) {
        Map<String, Object> config = componentConfig(componentId);
        if (config == null) return null;
        org.fourz.RVNKQuests.util.AdvanceFeedback feedback = org.fourz.RVNKQuests.util.AdvanceFeedback.from(config);
        if (!feedback.isConfigured()) return null;
        return member -> {
            if (member.equals(firer)) return;
            runOnMain(() -> feedback.notifyAdvanced(plugin.getServer().getPlayer(member)));
        };
    }

    /**
     * The actionbar reach line for a live component listener's advance to {@code target}, or null
     * when none applies (#2440). See {@link #objectiveReachHook(String, QuestState)}.
     */
    public java.util.function.Consumer<UUID> objectiveReachHook(Listener component, QuestState target) {
        return objectiveReachHook(componentFactory.componentIdOf(component), target);
    }

    /**
     * The actionbar reach line, {@code ✓ Reached: <label>}, for each player whose advance on this
     * component commits (#2440). Null when {@code notify.objective_reach} is false or the advance is
     * not a reach beat ({@link #isReachBeat}). Runs per committed player (firer and party members),
     * never for a refused advance.
     */
    public java.util.function.Consumer<UUID> objectiveReachHook(String componentId, QuestState target) {
        if (!notifyPolicy.objectiveReach() || componentId == null) return null;
        Map<String, Object> config = componentConfig(componentId);
        if (config == null) return null;
        org.fourz.RVNKQuests.waypoint.Waypoint wp = waypointOf(componentId);
        if (!isReachBeat(config, wp != null, isStartComponent(componentId), target)) return null;
        String label = reachLabel(componentId, config, wp);
        String key = questId + "/" + componentId.toLowerCase(Locale.ROOT);
        return member -> runOnMain(() -> {
            AdvanceActionbar bar = plugin.getAdvanceActionbar();
            if (bar != null) bar.reached(plugin.getServer().getPlayer(member), key, label);
        });
    }

    /**
     * Whether an advance to {@code target} by this component is a reach beat (#2440): a mid-quest
     * beat that takes the player to a place.
     *
     * <ul>
     *   <li>Not a start: the component is not active in NOT_STARTED. The {@code state_mapping}
     *       bucket decides, as it does for the component's gate; the start popup covers a start.</li>
     *   <li>Not the end: {@code target} is TRIGGER_FOUND, QUEST_ACTIVE or OBJECTIVE_FOUND. The
     *       completion popup covers COMPLETED.</li>
     *   <li>A place: the component has a waypoint, or is a {@code REACH} objective or a
     *       {@code LOCATION_PROXIMITY} trigger.</li>
     * </ul>
     */
    static boolean isReachBeat(Map<String, Object> config, boolean hasWaypoint, boolean startComponent,
                               QuestState target) {
        if (config == null || startComponent) return false;
        if (target != QuestState.TRIGGER_FOUND && target != QuestState.QUEST_ACTIVE
                && target != QuestState.OBJECTIVE_FOUND) {
            return false;
        }
        return hasWaypoint
                || "REACH".equalsIgnoreCase(QuestComponentFactory.getStringConfig(config, "objective_type", null))
                || "LOCATION_PROXIMITY".equalsIgnoreCase(QuestComponentFactory.getStringConfig(config, "type", null));
    }

    /**
     * True when the component is listed under NOT_STARTED in {@code state_mapping}, or, when it is
     * not mapped at all, when its own {@code required_state} is NOT_STARTED (a trigger's default).
     */
    boolean isStartComponent(String componentId) {
        Map<String, Object> metadata = definition.metadata();
        boolean mapped = false;
        if (metadata != null && metadata.get("state_mapping") instanceof Map<?, ?> mapping) {
            for (Map.Entry<?, ?> e : mapping.entrySet()) {
                if (!(e.getValue() instanceof List<?> ids)) continue;
                for (Object id : ids) {
                    if (!String.valueOf(id).equalsIgnoreCase(componentId)) continue;
                    mapped = true;
                    if ("NOT_STARTED".equalsIgnoreCase(String.valueOf(e.getKey()))) return true;
                }
            }
        }
        if (mapped) return false;
        Map<String, Object> config = componentConfig(componentId);
        if (config == null) return false;
        String fallback = QuestComponentFactory.getStringConfig(config, "objective_type", null) != null
                ? "QUEST_ACTIVE" : "NOT_STARTED";
        return "NOT_STARTED".equalsIgnoreCase(
                QuestComponentFactory.getStringConfig(config, "required_state", fallback).trim());
    }

    /** Waypoint label (when authored), else description, else a readable id (#2440). */
    private static String reachLabel(String componentId, Map<String, Object> config,
                                     org.fourz.RVNKQuests.waypoint.Waypoint wp) {
        // A waypoint with no label of its own carries the description, then the raw id; skip the raw id.
        String wpLabel = wp == null || wp.label().equalsIgnoreCase(componentId) ? null : wp.label();
        return AdvanceActionbar.reachLabel(wpLabel,
                QuestComponentFactory.getStringConfig(config, "description", null), componentId);
    }

    /** A component's waypoint by id, any case, or null. */
    private org.fourz.RVNKQuests.waypoint.Waypoint waypointOf(String componentId) {
        org.fourz.RVNKQuests.waypoint.Waypoint exact = waypoints.get(componentId);
        if (exact != null) return exact;
        for (Map.Entry<String, org.fourz.RVNKQuests.waypoint.Waypoint> e : waypoints.entrySet()) {
            if (e.getKey().equalsIgnoreCase(componentId)) return e.getValue();
        }
        return null;
    }

    /** A component's config block by id (case-insensitive, as fire does), or null. */
    @SuppressWarnings("unchecked")
    Map<String, Object> componentConfig(String componentId) {
        if (componentId == null || definition.metadata() == null) return null;
        if (!(definition.metadata().get("components") instanceof Map<?, ?> components)) return null;
        Object exact = components.get(componentId);
        if (exact instanceof Map<?, ?> m) return (Map<String, Object>) m;
        for (Map.Entry<?, ?> e : components.entrySet()) {
            if (String.valueOf(e.getKey()).equalsIgnoreCase(componentId) && e.getValue() instanceof Map<?, ?> m) {
                return (Map<String, Object>) m;
            }
        }
        return null;
    }

    private void runOnMain(Runnable task) {
        try {
            plugin.getServer().getScheduler().runTask(plugin, task);
        } catch (RuntimeException e) {
            // The scheduler refuses tasks while the plugin disables.
            logger.warning("on_advance for quest " + questId + " not run - scheduler unavailable: " + e.getMessage());
        }
    }

    private void deliverOnAdvance(String componentId, UUID playerUuid, List<RewardDTO> rewards) {
        Player player = plugin.getServer().getPlayer(playerUuid);
        if (player == null) {
            logger.warning("on_advance for quest " + questId + " component " + componentId
                + " skipped - player " + playerUuid + " went offline after the advance committed");
            return;
        }
        IRewardService rewardService = plugin.getRewardService();
        if (rewardService == null) {
            logger.warning("on_advance for quest " + questId + " component " + componentId
                + " skipped - reward service unavailable");
            return;
        }
        org.fourz.RVNKQuests.service.OnceRewards.claimAndFilter(plugin.getOnceRewardStore(), questId,
                componentId, playerUuid, rewards, logger::warning)
            .thenAccept(toDeliver -> {
                if (toDeliver.isEmpty()) return;
                runOnMain(() -> rewardService.deliverRewards(playerUuid, questId, toDeliver, true)
                    .thenAccept(result -> {
                        logger.debug("on_advance " + questId + "/" + componentId + " for " + player.getName()
                            + ": " + result.successCount() + " delivered, " + result.failureCount() + " failed");
                        announceRewards(componentId, playerUuid, result, toDeliver);
                        if (result.successCount() > 0) {
                            IJournalService journal = plugin.getJournalService();
                            if (journal != null && journal.isAvailable()) {
                                journal.recordRewardClaimed(playerUuid, questId,
                                    "on_advance " + componentId + ": " + result.successCount() + " reward(s) delivered");
                            }
                        }
                    })
                    .exceptionally(ex -> {
                        logger.error("on_advance delivery failed for " + player.getName() + " on quest "
                            + questId + " component " + componentId,
                            ex instanceof Exception x ? x : new RuntimeException(ex));
                        return null;
                    }));
            });
    }

    /**
     * The actionbar summary of delivered {@code on_advance} rewards (#2440), unless
     * {@code notify.advance_rewards} is false or nothing was delivered.
     */
    private void announceRewards(String componentId, UUID playerUuid, IRewardService.BatchRewardResult result,
                                 List<RewardDTO> attempted) {
        if (!notifyPolicy.advanceRewards()) return;
        String summary = AdvanceActionbar.rewardSummary(deliveredRewards(result, attempted));
        if (summary == null) return;
        String key = questId + "/" + componentId.toLowerCase(Locale.ROOT);
        runOnMain(() -> {
            AdvanceActionbar bar = plugin.getAdvanceActionbar();
            if (bar != null) bar.rewarded(plugin.getServer().getPlayer(playerUuid), key, summary);
        });
    }

    /**
     * The rewards a batch delivered: the successful results, or, when the result lists none but
     * counts every attempt a success, the attempted list.
     */
    static List<RewardDTO> deliveredRewards(IRewardService.BatchRewardResult result, List<RewardDTO> attempted) {
        if (result == null || result.successCount() <= 0) return List.of();
        List<RewardDTO> ok = new ArrayList<>();
        for (IRewardService.RewardDeliveryResult r : result.getSuccessfulResults()) ok.add(r.reward());
        if (!ok.isEmpty()) return ok;
        if (attempted != null && result.successCount() >= attempted.size()) return attempted;
        // Counted but not listed: say something rather than nothing.
        List<RewardDTO> unnamed = new ArrayList<>();
        for (int i = 0; i < result.successCount(); i++) {
            unnamed.add(new RewardDTO("delivered_" + i, org.fourz.RVNKQuests.data.dto.RewardType.CUSTOM,
                    null, 1, null, null));
        }
        return unnamed;
    }

    /**
     * Gets the quest definition DTO.
     * @return The QuestDTO that defines this quest
     */
    public QuestDTO getDefinition() {
        return definition;
    }

    /** Built on first use; the definition is immutable, so the model never goes stale (#2214). */
    private volatile org.fourz.RVNKQuests.placeholder.QuestStepModel stepModel;

    /**
     * The quest's objective steps for {@code %rvnkquests_*%} placeholders (#2214). Immutable and
     * safe to read from any thread.
     */
    public org.fourz.RVNKQuests.placeholder.QuestStepModel getStepModel() {
        org.fourz.RVNKQuests.placeholder.QuestStepModel model = stepModel;
        if (model == null) {
            model = org.fourz.RVNKQuests.placeholder.QuestStepModel.from(definition);
            stepModel = model;
        }
        return model;
    }

    /**
     * Gets the shared runtime context for inter-component communication.
     * Components can store/retrieve runtime state (e.g., spawned entity references).
     * @return The mutable runtime context map
     */
    public Map<String, Object> getRuntimeContext() {
        return runtimeContext;
    }

    /**
     * Convenience method to put a value in the runtime context.
     */
    public void setContext(String key, Object value) {
        runtimeContext.put(key, value);
    }

    /**
     * Convenience method to get a typed value from the runtime context.
     */
    @SuppressWarnings("unchecked")
    public <T> T getContext(String key, Class<T> type) {
        Object val = runtimeContext.get(key);
        if (val != null && type.isInstance(val)) {
            return (T) val;
        }
        return null;
    }

    @Override
    public void initialize() {
        logger.debug("Initializing data-driven quest: " + questId);

        // Validate state-name references up front — an invalid name (e.g. "TRIGGERED")
        // silently soft-locks the quest: advance_state falls back to TRIGGER_FOUND and
        // a bad state_mapping key never registers its listeners.
        for (String issue : validateStateNames()) {
            logger.warning("Quest " + questId + " has invalid state reference: " + issue);
        }
        for (String issue : engineKeyProblems) {
            logger.warning("Quest " + questId + ": " + issue);
        }

        // Build listeners for each state from the state_mapping metadata
        for (QuestState state : QuestState.values()) {
            try {
                List<Listener> listeners = componentFactory.createListenersForState(state, definition);
                stateListeners.put(state, listeners);
            } catch (Exception e) {
                logger.error("Failed to create listeners for quest " + questId + " state " + state + " - state will have no listeners", e);
                stateListeners.put(state, List.of());
            }
        }

        long statesWithListeners = stateListeners.entrySet().stream()
            .filter(e -> !e.getValue().isEmpty())
            .count();
        logger.debug("Data-driven quest initialized: " + questId +
            " (states with listeners: " + statesWithListeners + ")");
        if (statesWithListeners == 0 && !definition.metadata().isEmpty()) {
            logger.warning("Quest " + questId + " loaded with zero listeners despite having metadata - check component configs and logs above for errors");
        }
    }

    @Override
    public void cleanup() {
        logger.debug("Cleaning up data-driven quest: " + questId);
        stateListeners.clear();
        runtimeContext.clear();
    }

    @Override
    public List<Listener> createListenersForState(QuestState state) {
        List<Listener> listeners = stateListeners.get(state);
        return listeners != null ? new ArrayList<>(listeners) : List.of();
    }

    @Override
    protected boolean onStart(Player player) {
        logger.debug("Quest started for " + player.getName() + ": " + questId);
        return true;
    }

    @Override
    protected boolean onComplete(Player player) {
        logger.debug("Quest completed for " + player.getName() + ": " + questId);

        // Deliver rewards from the quest definition
        List<RewardDTO> rewards = definition.rewards();
        if (!rewards.isEmpty()) {
            IRewardService rewardService = plugin.getRewardService();
            if (rewardService != null && org.fourz.RVNKQuests.service.OnceRewards.anyOnceServer(rewards)) {
                // once: server (#2268): claim first, then deliver what this completion won, in the
                // same order. A quest with no once reward takes the unchanged path below.
                UUID playerUuid = player.getUniqueId();
                org.fourz.RVNKQuests.service.OnceRewards.claimAndFilter(plugin.getOnceRewardStore(), questId,
                        null, playerUuid, rewards, logger::warning)
                    .thenAccept(toDeliver -> {
                        for (RewardDTO r : rewards) {
                            if (org.fourz.RVNKQuests.service.OnceRewards.isOnceServer(r)) {
                                logger.info("once:server reward " + questId + " " + r.rewardId()
                                    + (toDeliver.contains(r) ? " fired by " + player.getName()
                                        : " already fired on this server - skipped for " + player.getName()));
                            }
                        }
                        if (!toDeliver.isEmpty()) {
                            runOnMain(() -> deliverCompletionRewards(player, rewardService, toDeliver));
                        }
                    });
                return true;
            }
            if (rewardService != null) {
                deliverCompletionRewards(player, rewardService, rewards);
            }
        }

        return true;
    }

    /** The unchanged completion delivery: batch, journal on success. */
    private void deliverCompletionRewards(Player player, IRewardService rewardService, List<RewardDTO> rewards) {
        rewardService.deliverRewards(player.getUniqueId(), questId, rewards, true)
            .thenAccept(result -> {
                logger.debug("Rewards delivered for " + player.getName() + " on quest " + questId +
                    ": " + result.successCount() + " successful, " + result.failureCount() + " failed");
                if (result.successCount() > 0) {
                    IJournalService journal = plugin.getJournalService();
                    if (journal != null && journal.isAvailable()) {
                        journal.recordRewardClaimed(player.getUniqueId(), questId,
                            result.successCount() + " reward(s) delivered");
                    }
                }
            })
            .exceptionally(ex -> {
                logger.error("Failed to deliver rewards for " + player.getName() + " on quest " + questId, (Exception) ex);
                return null;
            });
    }

    @Override
    public boolean update(Player player) {
        // Data-driven quests handle progress via their component listeners
        return true;
    }

    @Override
    public Location getStartLocation() {
        // Read from metadata if defined
        Map<String, Object> meta = definition.metadata();
        if (meta.containsKey("start_location")) {
            Object loc = meta.get("start_location");
            if (loc instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> locMap = (Map<String, Object>) loc;
                try {
                    String worldName = (String) locMap.getOrDefault("world", "world");
                    double x = ((Number) locMap.get("x")).doubleValue();
                    double y = ((Number) locMap.get("y")).doubleValue();
                    double z = ((Number) locMap.get("z")).doubleValue();
                    org.bukkit.World world = plugin.getServer().getWorld(worldName);
                    if (world != null) {
                        return new Location(world, x, y, z);
                    }
                } catch (Exception e) {
                    logger.debug("Failed to parse start_location from metadata: " + e.getMessage());
                }
            }
        }
        return null;
    }

    @Override
    public String getStartTrigger() {
        Object trigger = definition.metadata().get("start_trigger");
        return trigger != null ? trigger.toString() : definition.name();
    }

    @Override
    protected List<String> getPrerequisiteQuestIds() {
        return definition.prerequisites();
    }

    /** {@code required_permission} metadata (#2353). */
    @Override
    protected String getRequiredPermission() {
        Object perm = definition.metadata().get("required_permission");
        return perm != null ? perm.toString() : null;
    }

    /** {@code required_permission_message} metadata (#2353). */
    @Override
    protected String getRequiredPermissionMessage() {
        Object msg = definition.metadata().get("required_permission_message");
        return msg != null ? msg.toString() : null;
    }

    /**
     * Builds one component with the real factory and throws it away (#2887). Nothing is cached or
     * registered, so a quest object that only the validation service holds stays invisible to the server.
     *
     * @return null when the config builds; otherwise the reason, as one line
     */
    public String dryBuildComponent(String componentId, Map<String, Object> config) {
        return componentFactory.validateComponentConfig(componentId, config);
    }

    /**
     * Components that threw during listener construction at initialize() time,
     * keyed by component ID → error message. Surfaced by {@code quest validate}.
     */
    public Map<String, String> getComponentFailures() {
        return componentFactory.getComponentFailures();
    }

    /**
     * Validates that every {@code state_mapping} key and every component
     * {@code advance_state} / {@code required_state} value is a real
     * {@link QuestState} name. Invalid names do not error at runtime —
     * {@code advance_state} falls back to TRIGGER_FOUND and unknown state_mapping
     * keys never register listeners — so they must be caught explicitly.
     *
     * @return list of human-readable problems; empty if all state references are valid
     */
    public List<String> validateStateNames() {
        List<String> issues = new ArrayList<>();
        Map<String, Object> metadata = definition.metadata();
        if (metadata == null || metadata.isEmpty()) {
            return issues;
        }

        Object stateMappingObj = metadata.get("state_mapping");
        if (stateMappingObj instanceof Map<?, ?> stateMapping) {
            for (Object key : stateMapping.keySet()) {
                if (!isValidState(String.valueOf(key))) {
                    issues.add("state_mapping key '" + key + "' is not a valid QuestState");
                }
            }
        }

        Object componentsObj = metadata.get("components");
        if (componentsObj instanceof Map<?, ?> components) {
            for (Map.Entry<?, ?> entry : components.entrySet()) {
                if (entry.getValue() instanceof Map<?, ?> config) {
                    checkStateField(config, "advance_state", String.valueOf(entry.getKey()), issues);
                    checkStateField(config, "required_state", String.valueOf(entry.getKey()), issues);
                }
            }
        }

        return issues;
    }

    private void checkStateField(Map<?, ?> config, String field, String componentId, List<String> issues) {
        Object value = config.get(field);
        if (value != null && !isValidState(String.valueOf(value))) {
            issues.add("component '" + componentId + "' " + field + " '" + value + "' is not a valid QuestState");
        }
    }

    private static boolean isValidState(String name) {
        for (QuestState state : QuestState.values()) {
            if (state.name().equals(name)) {
                return true;
            }
        }
        return false;
    }
}
