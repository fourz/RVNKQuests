package org.fourz.RVNKQuests.npc;

import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.fourz.RVNKQuests.quest.DataDrivenQuest;
import org.fourz.RVNKQuests.quest.QuestState;
import org.fourz.rvnkcore.api.event.RvnkNpcInteractEvent;
import org.fourz.rvnkcore.api.service.INpcService;

import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The one RVNKQuests listener that decides what an NPC says (#2214).
 *
 * <h2>Why one central listener</h2>
 *
 * <p>Every {@code NPC_INTERACT} trigger and {@code TALK_TO} objective is its own Bukkit listener,
 * registered like every other quest component. One click on a keyed NPC therefore reaches every
 * component for that key, across every quest. If each sent its own dialogue line, one click on an
 * NPC shared by three quests would print three lines. So components never speak. They report
 * the advance they started with {@link #recordAdvance}, and this listener, at
 * {@link EventPriority#MONITOR} (after every component), sends at most <b>one</b> line for the
 * click.</p>
 *
 * <h2>Which line</h2>
 *
 * <ol>
 *   <li>The advances recorded for the click are awaited. Only an advance whose own result says it
 *       committed counts (#2277); a refused one (the prerequisite gate, or the state already
 *       there or moved) does not, even when the cached state happens to equal its target.</li>
 *   <li>Each committed advance gives a context: {@code done} if it reached COMPLETED, else
 *       {@code offer} for a trigger and {@code active} for an objective. The highest wins:
 *       {@code done} &gt; {@code offer} &gt; {@code active}.</li>
 *   <li>With no committed advance, the fallback looks at every quest with a component for this
 *       key and click: {@code active} if the player has one in progress, else {@code done} if
 *       they completed one. A quest the player has not started gives nothing here, so a click
 *       never advertises a quest the player cannot take yet.</li>
 *   <li>With nothing from the steps above, the {@code locked} rule runs (#2249, see
 *       {@link #resolveLocked}): {@code locked} when a quest with a component for this key and
 *       click is NOT_STARTED for the player and has a prerequisite that is not COMPLETED.</li>
 *   <li>The line is the RVNKLore entry {@code npc_<key>_<context>}. No entry, or no RVNKLore,
 *       means silence; the quest action has already happened either way. For {@code locked} this
 *       is the leak guard: a quest whose NPC has no {@code npc_<key>_locked} entry stays silent.</li>
 *   <li>With nothing at all, a right-click plays {@code npc_<key>_idle} (#2417): a greeting for a
 *       player who has not reached the NPC's quest step, or for an NPC no quest uses. A left-click
 *       stays silent, and no entry means silence.</li>
 * </ol>
 *
 * <p>Priority, highest first: {@code done} &gt; {@code offer} &gt; {@code active} &gt;
 * {@code locked} &gt; {@code idle}.</p>
 *
 * <h2>Key validation</h2>
 *
 * <p>{@link #requestKeyValidation()} runs a debounced check after quests register: every NPC
 * component key is looked up in {@link INpcService}. Unknown keys get a warning naming the quest.
 * When the service is missing or has no NPC plugin behind it, one warning is logged for the
 * plugin's lifetime, not one per component.</p>
 */
public class NpcInteractionCoordinator implements Listener {

    /** Reads one dialogue line; empty when there is no entry or no RVNKLore. */
    @FunctionalInterface
    public interface DialogueSource {
        CompletableFuture<Optional<String>> lookup(String npcKey, String context);
    }

    /**
     * Opens an {@code NPC_DIALOGUE} conversation (#2702). Called on the main thread for a click that
     * committed no advance, when a dialogue component of the NPC matches the player's state.
     */
    @FunctionalInterface
    public interface DialogueOpener {
        /** @return true when a conversation opened (the click then sends no other line) */
        boolean open(Player player, NpcDialogueComponent component, String npcName, org.bukkit.Location npcLocation);
    }

    /** One advance a component started for a click. */
    private record Claim(NpcQuestComponent component, QuestState target, CompletableFuture<Boolean> advance) {}

    private final Supplier<? extends Collection<? extends NpcQuestComponent>> components;
    private final Supplier<INpcService> npcService;
    private final DialogueSource dialogue;
    private final Executor mainThread;
    private final Consumer<Runnable> delayedTask;
    private final Consumer<String> warn;
    private final Consumer<String> debug;

    /** Claims per click. Main thread only: the event and every component handler run there. */
    private final Map<RvnkNpcInteractEvent, List<Claim>> pending = new IdentityHashMap<>();

    /** The first DELIVER wrong-item line per click (#2390). Main thread only. */
    private final Map<RvnkNpcInteractEvent, String> wrongItem = new IdentityHashMap<>();

    /** Set by the plugin once the dialogue engine is up (#2702); null = no conversations. */
    private volatile DialogueOpener dialogueOpener;

    /** One click's identity for the duplicate guard (#2696). */
    private record LastClick(String key, RvnkNpcInteractEvent.ClickType click, long atMs) {}

    /** The last click per player, for the duplicate guard. Main thread only. */
    private final Map<java.util.UUID, LastClick> lastClicks = new java.util.HashMap<>();

    /** 0 = guard off (the default, and what the unit tests use). The plugin sets 250 ms. */
    private volatile long duplicateWindowMs = 0L;

    private volatile java.util.function.LongSupplier clock = System::currentTimeMillis;

    private final AtomicBoolean validationScheduled = new AtomicBoolean(false);
    private final AtomicBoolean unavailableWarned = new AtomicBoolean(false);

    /**
     * @param components  the live NPC components, walked from the quest list on each call
     * @param npcService  RVNKCore's NPC service; may supply null
     * @param dialogue    the RVNKLore dialogue lookup
     * @param mainThread  runs a task on the server thread
     * @param delayedTask runs a task on the server thread a few seconds later (key validation)
     * @param warn        warning log sink
     * @param debug       debug log sink
     */
    public NpcInteractionCoordinator(Supplier<? extends Collection<? extends NpcQuestComponent>> components,
                                     Supplier<INpcService> npcService,
                                     DialogueSource dialogue,
                                     Executor mainThread,
                                     Consumer<Runnable> delayedTask,
                                     Consumer<String> warn,
                                     Consumer<String> debug) {
        this.components = components;
        this.npcService = npcService;
        this.dialogue = dialogue;
        this.mainThread = mainThread;
        this.delayedTask = delayedTask;
        this.warn = warn != null ? warn : msg -> { };
        this.debug = debug != null ? debug : msg -> { };
    }

    /**
     * Turns on the duplicate-click guard (#2696): a second event for the same player, NPC key and
     * click type within {@code windowMs} of the first speaks no line and opens no conversation.
     * One real right-click can reach the server as two events (a client sends a second, off-hand
     * interaction when the first does nothing), and each event used to speak: on RVNK Event,
     * Warden Tolla sent her offer line and then her active line for one click (2026-11-22).
     *
     * @param windowMs the window; 0 turns the guard off
     * @param clock    milliseconds source; null keeps the current one
     */
    public void setDuplicateClickWindow(long windowMs, java.util.function.LongSupplier clock) {
        this.duplicateWindowMs = Math.max(0L, windowMs);
        if (clock != null) this.clock = clock;
    }

    /** True when this click repeats the player's last one within the window. Records the click. */
    private boolean isDuplicateClick(Player player, String key, RvnkNpcInteractEvent.ClickType click) {
        long window = duplicateWindowMs;
        if (window <= 0L) return false;
        long now = clock.getAsLong();
        LastClick last = lastClicks.put(player.getUniqueId(), new LastClick(key, click, now));
        return last != null && last.key().equals(key) && last.click() == click
            && now - last.atMs() >= 0L && now - last.atMs() < window;
    }

    /** Wires the dialogue engine in (#2702). Null turns conversations off. */
    public void setDialogueOpener(DialogueOpener opener) {
        this.dialogueOpener = opener;
    }

    // ==================== Claims (called by components) ====================

    /**
     * Records that a component started an advance for this click. Call from the component's
     * event handler, on the main thread, right after {@code tryAdvanceStateForPlayer}.
     *
     * @param event     the click
     * @param component the component that fired
     * @param target    the state the component advanced to
     * @param advance   the future {@code tryAdvanceStateForPlayer} returned: true when it committed
     */
    public void recordAdvance(RvnkNpcInteractEvent event, NpcQuestComponent component,
                              QuestState target, CompletableFuture<Boolean> advance) {
        if (event == null || component == null || target == null) return;
        pending.computeIfAbsent(event, e -> new ArrayList<>(2))
            .add(new Claim(component, target, advance != null ? advance : CompletableFuture.completedFuture(false)));
    }

    /**
     * Records a DELIVER refusal line for this click: the player is at the beat but holds the wrong
     * item, or too few (#2390). Only the first line per click is kept. It is sent only when no
     * advance for the click committed, and then instead of the fallback and {@code locked}
     * lines, so the click still gives one line.
     *
     * @param event   the click
     * @param message the component's {@code wrong_item_message}; {@code &} colour codes allowed
     */
    public void recordWrongItem(RvnkNpcInteractEvent event, String message) {
        if (event == null || message == null || message.isBlank()) return;
        wrongItem.putIfAbsent(event, message);
    }

    /** Number of clicks with unresolved claims. Visible for tests: must be 0 after each click. */
    int pendingClicks() {
        return pending.size() + wrongItem.size();
    }

    // ==================== The click ====================

    /**
     * Runs after every component. Not {@code ignoreCancelled}: the claims for the click must be
     * cleared even when another plugin cancelled it. A cancelled click sends no line.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onNpcInteract(RvnkNpcInteractEvent event) {
        List<Claim> claims = pending.remove(event);
        String wrongItemLine = wrongItem.remove(event);
        if (event.isCancelled()) return;

        Player player = event.getPlayer();
        String key = NpcKeyRules.normalize(event.getNpcKey());
        if (player == null || key == null) return;

        RvnkNpcInteractEvent.ClickType click = event.getClickType();
        String npcName = event.getNpcName();
        org.bukkit.Location npcLocation = event.getLocation();

        if (isDuplicateClick(player, key, click)) {
            debug.accept("NPC click " + key + " by " + player.getName() + " repeats the last one within "
                + duplicateWindowMs + " ms - no line (#2696)");
            return;
        }

        if (claims == null || claims.isEmpty()) {
            // #2702: no advance, so the click may open a conversation. It replaces the fallback,
            // locked, idle and wrong-item lines: one click, one voice.
            if (openDialogue(player, key, npcName, click, npcLocation)) return;
            if (wrongItemLine != null) {
                sayWrongItem(player, key, npcName, wrongItemLine);
                return;
            }
            speakResolved(player, key, npcName, click, resolveFallback(player, key, click).orElse(null));
            return;
        }

        CompletableFuture<?>[] futures = claims.stream().map(Claim::advance).toArray(CompletableFuture[]::new);
        CompletableFuture.allOf(futures).handle((v, ex) -> null).thenRun(() -> mainThread.execute(() -> {
            DialogueContext context = contextFromClaims(player, claims);
            // A committed advance speaks its line and opens nothing; the player clicks again to talk.
            if (context == null && openDialogue(player, key, npcName, click, npcLocation)) return;
            if (context == null && wrongItemLine != null) {
                sayWrongItem(player, key, npcName, wrongItemLine);
                return;
            }
            if (context == null) {
                context = resolveFallback(player, key, click).orElse(null);
            }
            speakResolved(player, key, npcName, click, context);
        }));
    }

    /** Opens the matching conversation, if any. Main thread. */
    private boolean openDialogue(Player player, String key, String npcName, RvnkNpcInteractEvent.ClickType click,
                                 org.bukkit.Location npcLocation) {
        DialogueOpener opener = dialogueOpener;
        if (opener == null) return false;
        NpcDialogueComponent component = findDialogue(player, key, click);
        if (component == null) return false;
        try {
            return opener.open(player, component, npcName, npcLocation);
        } catch (RuntimeException e) {
            warn.accept("NPC dialogue on '" + key + "' failed to open for " + player.getName() + ": " + e);
            return false;
        }
    }

    /**
     * The {@code NPC_DIALOGUE} component this click opens (#2702), or null: one whose key and click
     * match, whose state is the player's current state of its quest, and whose {@code requires_path}
     * (if any) is the player's path. When two quests both qualify, the quest in the higher state wins,
     * then the lower quest id (decision 3: pick one; preflight warns about shared keys).
     */
    NpcDialogueComponent findDialogue(Player player, String key, RvnkNpcInteractEvent.ClickType click) {
        NpcDialogueComponent best = null;
        int bestRank = -1;
        String bestQuest = null;
        for (NpcQuestComponent component : safeComponents()) {
            if (!(component instanceof NpcDialogueComponent dialogue)) continue;
            if (!dialogue.hasValidKey() || !NpcKeyRules.matches(dialogue.getNpcKey(), key)) continue;
            if (!dialogue.acceptsClick(click)) continue;
            DataDrivenQuest quest = dialogue.getQuest();
            if (quest == null) continue;
            QuestState state = quest.getStateForPlayer(player);
            if (state == null || state != dialogue.getRequiredState()) continue;
            String path = dialogue.getRequiresPath();
            if (path != null && !path.equals(quest.getPathChoiceCached(player))) continue;
            int rank = progressRank(state);
            String questId = quest.getId() == null ? "" : quest.getId();
            if (best == null || rank > bestRank || (rank == bestRank && questId.compareTo(bestQuest) < 0)) {
                best = dialogue;
                bestRank = rank;
                bestQuest = questId;
            }
        }
        return best;
    }

    private static int progressRank(QuestState state) {
        return switch (state) {
            case NOT_STARTED -> 0;
            case TRIGGER_FOUND -> 1;
            case QUEST_ACTIVE -> 2;
            case OBJECTIVE_FOUND -> 3;
            case COMPLETED -> 4;
            case ABANDONED, PAUSED -> -1;
        };
    }

    /**
     * Speaks the resolved context, or, when there is none, the {@code locked} line if the
     * {@link #resolveLocked} rule holds, else the {@code idle} line on a right-click (#2417).
     * Call on the main thread: the locked rule reads the cached quest states.
     */
    private void speakResolved(Player player, String key, String npcName,
                               RvnkNpcInteractEvent.ClickType click, DialogueContext context) {
        if (context != null) {
            speak(player, key, npcName, context);
            return;
        }
        resolveLocked(player, key, click).whenComplete((locked, ex) -> {
            if (ex != null) return;
            if (Boolean.TRUE.equals(locked)) {
                mainThread.execute(() -> speak(player, key, npcName, DialogueContext.LOCKED));
            } else if (click == RvnkNpcInteractEvent.ClickType.RIGHT) {
                mainThread.execute(() -> speak(player, key, npcName, DialogueContext.IDLE));
            }
        });
    }

    /**
     * The context of the committed advances, or null when none committed. Commit is the advance's
     * own result, not the cached state (#2277): a refused advance whose target the state already
     * equals (required_state == advance_state, or a second same-click advance to the same state)
     * must not be announced.
     */
    DialogueContext contextFromClaims(Player player, List<Claim> claims) {
        DialogueContext best = null;
        for (Claim claim : claims) {
            if (!committed(claim.advance())) continue;
            DialogueContext context;
            if (claim.target() == QuestState.COMPLETED) {
                context = DialogueContext.DONE;
            } else {
                context = claim.component().isTrigger() ? DialogueContext.OFFER : DialogueContext.ACTIVE;
            }
            best = DialogueContext.max(best, context);
        }
        return best;
    }

    /** True when the advance completed normally with true. Call after the future is done. */
    private static boolean committed(CompletableFuture<Boolean> advance) {
        if (!advance.isDone() || advance.isCompletedExceptionally()) return false;
        return Boolean.TRUE.equals(advance.getNow(false));
    }

    /**
     * The context when no component advanced anything: {@code active} for a quest in progress,
     * else {@code done} for a completed one, else empty. {@code locked} is not decided here; it
     * needs an asynchronous prerequisite read, see {@link #resolveLocked}.
     */
    Optional<DialogueContext> resolveFallback(Player player, String key, RvnkNpcInteractEvent.ClickType click) {
        boolean active = false;
        boolean done = false;
        for (NpcQuestComponent component : safeComponents()) {
            if (!component.hasValidKey() || !NpcKeyRules.matches(component.getNpcKey(), key)) continue;
            if (!component.acceptsClick(click)) continue;
            DataDrivenQuest quest = component.getQuest();
            if (quest == null) continue;
            QuestState state = quest.getStateForPlayer(player);
            if (isInProgress(state)) {
                active = true;
            } else if (state == QuestState.COMPLETED) {
                done = true;
            }
        }
        if (active) return Optional.of(DialogueContext.ACTIVE);
        if (done) return Optional.of(DialogueContext.DONE);
        return Optional.empty();
    }

    /**
     * The {@code locked} rule (#2249): true when at least one quest with a component for this key
     * and click is NOT_STARTED for the player and has a prerequisite that is not COMPLETED.
     *
     * <h3>Any NPC component of the quest, not only the gated edge</h3>
     * <p>The prerequisite gate guards one edge, NOT_STARTED to TRIGGER_FOUND, and that edge is
     * often not the NPC's. A quest can open on a LOCATION_PROXIMITY trigger and use the NPC only
     * later, on TRIGGER_FOUND to QUEST_ACTIVE. While the quest is NOT_STARTED with an unmet
     * prerequisite, the player cannot reach any later edge either, so every NPC component of that
     * quest counts. The component's own {@code required_state} is deliberately not consulted.</p>
     *
     * <h3>Side-effect free</h3>
     * <p>Reads only: the cached quest state, and {@link org.fourz.RVNKQuests.quest.Quest#getUnmetPrerequisites}
     * for the prerequisites. That is the same evaluation the gate uses, since
     * {@code AbstractQuest.arePrerequisitesMet} is {@code getUnmetPrerequisites(...).isEmpty()}.
     * Nothing is advanced, written or journalled.</p>
     *
     * <h3>What it does not cover</h3>
     * <ul>
     *   <li>A quest with no prerequisites, NOT_STARTED: not locked. Silence, as before.</li>
     *   <li>A quest in any state other than NOT_STARTED (ABANDONED included): not locked.</li>
     *   <li>A prerequisite read that fails: not locked. Silence is the safe default.</li>
     * </ul>
     *
     * @return completes with true when the rule holds; never completes exceptionally
     */
    CompletableFuture<Boolean> resolveLocked(Player player, String key, RvnkNpcInteractEvent.ClickType click) {
        Set<DataDrivenQuest> candidates = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        for (NpcQuestComponent component : safeComponents()) {
            if (!component.hasValidKey() || !NpcKeyRules.matches(component.getNpcKey(), key)) continue;
            if (!component.acceptsClick(click)) continue;
            DataDrivenQuest quest = component.getQuest();
            if (quest == null) continue;
            if (quest.getStateForPlayer(player) != QuestState.NOT_STARTED) continue;
            candidates.add(quest);
        }
        if (candidates.isEmpty()) {
            return CompletableFuture.completedFuture(false);
        }

        java.util.UUID playerId = player.getUniqueId();
        List<CompletableFuture<Boolean>> checks = new ArrayList<>(candidates.size());
        for (DataDrivenQuest quest : candidates) {
            checks.add(unmetPrerequisites(quest, playerId).thenApply(unmet -> {
                if (unmet.isEmpty()) return false;
                debug.accept("NPC '" + key + "': quest '" + quest.getId() + "' is locked for "
                    + player.getName() + " - prerequisites not COMPLETED: " + String.join(", ", unmet));
                return true;
            }));
        }
        return CompletableFuture.allOf(checks.toArray(CompletableFuture[]::new))
            .handle((v, ex) -> checks.stream().anyMatch(f -> Boolean.TRUE.equals(f.getNow(false))));
    }

    /**
     * The quest's unmet prerequisites for the player; empty when none, or when the read fails or
     * returns nothing. Never completes exceptionally.
     */
    private static CompletableFuture<List<String>> unmetPrerequisites(DataDrivenQuest quest, java.util.UUID playerId) {
        CompletableFuture<List<String>> unmet;
        try {
            unmet = quest.getUnmetPrerequisites(playerId);
        } catch (RuntimeException e) {
            return CompletableFuture.completedFuture(List.of());
        }
        if (unmet == null) {
            return CompletableFuture.completedFuture(List.of());
        }
        return unmet.handle((list, ex) -> ex == null && list != null ? list : List.<String>of());
    }

    /** TRIGGER_FOUND, QUEST_ACTIVE or OBJECTIVE_FOUND. */
    public static boolean isInProgress(QuestState state) {
        return state == QuestState.TRIGGER_FOUND
            || state == QuestState.QUEST_ACTIVE
            || state == QuestState.OBJECTIVE_FOUND;
    }

    /** Looks up the line and sends it on the main thread. Silent on no entry or any failure. */
    private void speak(Player player, String key, String npcName, DialogueContext context) {
        CompletableFuture<Optional<String>> lookup;
        try {
            lookup = dialogue.lookup(key, context.loreSuffix());
        } catch (RuntimeException e) {
            debug.accept("NPC dialogue lookup failed for " + context.loreEntryName(key) + ": " + e.getMessage());
            return;
        }
        if (lookup == null) return;
        lookup.whenComplete((line, ex) -> {
            if (ex != null || line == null || line.isEmpty() || line.get().isBlank()) {
                debug.accept("No NPC dialogue for " + context.loreEntryName(key) + " - staying silent");
                return;
            }
            String message = formatLine(npcName, key, line.get());
            mainThread.execute(() -> {
                if (player.isOnline()) {
                    player.sendMessage(message);
                }
            });
        });
    }

    /** Sends a DELIVER {@code wrong_item_message} as the NPC's line (#2390). Main thread. */
    private void sayWrongItem(Player player, String key, String npcName, String line) {
        if (player.isOnline()) {
            player.sendMessage(formatLine(npcName, key, line));
        }
    }

    /** {@code <NPC name>: <line>}, with {@code &} colour codes in the lore text honoured. */
    public static String formatLine(String npcName, String key, String line) {
        String name = npcName == null || npcName.isBlank() ? key : ChatColor.stripColor(npcName);
        return ChatColor.YELLOW + name + ChatColor.GRAY + ": " + ChatColor.WHITE
            + ChatColor.translateAlternateColorCodes('&', line);
    }

    // ==================== Key validation ====================

    /**
     * Schedules one key check a few seconds from now; further calls before it runs are merged.
     * The delay lets the NPC plugin finish loading its NPCs after server start.
     */
    public void requestKeyValidation() {
        if (!validationScheduled.compareAndSet(false, true)) return;
        try {
            delayedTask.accept(() -> {
                validationScheduled.set(false);
                validateKeysNow();
            });
        } catch (RuntimeException e) {
            validationScheduled.set(false);
            debug.accept("Could not schedule NPC key validation: " + e.getMessage());
        }
    }

    /** Checks every NPC component key against the NPC service and logs the problems. */
    public void validateKeysNow() {
        Collection<? extends NpcQuestComponent> current = safeComponents();
        if (current.isEmpty()) return;

        INpcService service = safeService();
        if (service == null || !service.isAvailable()) {
            if (unavailableWarned.compareAndSet(false, true)) {
                warn.accept(unavailableWarning(current));
            }
            return;
        }
        for (String warning : unknownKeyWarnings(current, service)) {
            warn.accept(warning);
        }
    }

    /** One warning for all quests when there is no NPC provider. */
    static String unavailableWarning(Collection<? extends NpcQuestComponent> components) {
        Set<String> quests = new LinkedHashSet<>();
        for (NpcQuestComponent c : components) {
            if (c.getQuest() != null) quests.add(c.getQuest().getId());
        }
        return "NPC service unavailable (RVNKCore has no NPC provider - is Citizens installed?): "
            + components.size() + " NPC_INTERACT/TALK_TO/DELIVER/NPC_DIALOGUE component(s) in quest(s) "
            + String.join(", ", quests) + " cannot fire until it is";
    }

    /** One warning per quest and key that no NPC carries. */
    static List<String> unknownKeyWarnings(Collection<? extends NpcQuestComponent> components, INpcService service) {
        Map<String, String> warnings = new LinkedHashMap<>();
        for (NpcQuestComponent c : components) {
            if (!c.hasValidKey()) continue; // already warned at construction
            String questId = c.getQuest() != null ? c.getQuest().getId() : "?";
            String dedupe = questId + "|" + c.getNpcKey();
            if (warnings.containsKey(dedupe)) continue;
            boolean found;
            try {
                found = service.findByKey(c.getNpcKey()).isPresent();
            } catch (RuntimeException e) {
                found = false;
            }
            if (!found) {
                warnings.put(dedupe, "Quest '" + questId + "': " + c.getTypeName() + " npc_key '"
                    + c.getNpcKey() + "' is not on any NPC - tag one with /rvnk npc tag "
                    + c.getNpcKey() + " <npcId>");
            }
        }
        return new ArrayList<>(warnings.values());
    }

    /**
     * The NPC components of the given quests, each once. A component mapped under several states
     * is one cached instance, so identity de-duplicates it.
     */
    public static List<NpcQuestComponent> collect(Collection<? extends org.fourz.RVNKQuests.quest.Quest> quests) {
        List<NpcQuestComponent> out = new ArrayList<>();
        if (quests == null) return out;
        Set<NpcQuestComponent> seen = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        for (org.fourz.RVNKQuests.quest.Quest quest : quests) {
            if (!(quest instanceof DataDrivenQuest dq)) continue;
            for (QuestState state : QuestState.values()) {
                for (org.bukkit.event.Listener listener : dq.createListenersForState(state)) {
                    if (listener instanceof NpcQuestComponent c && seen.add(c)) {
                        out.add(c);
                    }
                }
            }
        }
        return out;
    }

    private Collection<? extends NpcQuestComponent> safeComponents() {
        try {
            Collection<? extends NpcQuestComponent> list = components.get();
            return list != null ? list : List.of();
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private INpcService safeService() {
        try {
            return npcService.get();
        } catch (RuntimeException | LinkageError e) {
            return null;
        }
    }
}
