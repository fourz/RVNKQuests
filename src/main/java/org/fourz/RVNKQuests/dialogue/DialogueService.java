package org.fourz.RVNKQuests.dialogue;

import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.fourz.RVNKQuests.dialogue.DialogueDefinition.Node;
import org.fourz.RVNKQuests.dialogue.DialogueDefinition.Option;
import org.fourz.RVNKQuests.dialogue.DialogueRenderer.OptionState;
import org.fourz.RVNKQuests.quest.ComponentAdvance;
import org.fourz.RVNKQuests.quest.DataDrivenQuest;
import org.fourz.RVNKQuests.quest.QuestState;
import org.fourz.RVNKQuests.service.PlayerFlagService;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Opens conversations and plays {@code /quest say} (#2702, design section 4).
 *
 * <h2>Order of checks for a choice</h2>
 * <p>The first check that fails sends its line and nothing changes:</p>
 * <ol>
 *   <li>a session exists and has not timed out - {@value #NOT_IN}</li>
 *   <li>the quest and component still exist, the quest state is still the component's, the path still
 *       matches - {@value #ENDED} (the session closes)</li>
 *   <li>the player is within {@code max_distance} of the NPC, same world - "You are too far from
 *       &lt;NPC&gt;." (the session stays open)</li>
 *   <li>no earlier choice is still being applied - {@value #ONE_MOMENT}</li>
 *   <li>the step matches, the id was shown at this step, its {@code if} holds now - {@value #NOT_OPEN}</li>
 *   <li>the {@code take} can be paid now - {@value #CANNOT_PAY}</li>
 * </ol>
 * <p>A forged id, an id from another node, an id hidden by a condition and an old click all get the
 * same line. The server never trusts the click: it checks the id against the replies it showed and
 * checks the conditions again. A choice faster than {@value #RATE_LIMIT_MS} ms after the player's
 * last one is ignored with no line.</p>
 *
 * <p>Server thread for every public method.</p>
 */
public class DialogueService {

    public static final String NOT_IN = "You are not in a conversation.";
    public static final String ENDED = "The conversation has ended.";
    public static final String ONE_MOMENT = "One moment...";
    public static final String NOT_OPEN = "That choice is no longer open.";
    public static final String CANNOT_PAY = "You do not have what that needs.";
    public static final String NOTHING = "Nothing happens.";
    public static final long RATE_LIMIT_MS = 500;

    private final DialogueRuntime runtime;
    private final DialogueSessionManager sessions;
    private final PlayerFlagService flags;
    private final Map<UUID, Long> lastChoice = new ConcurrentHashMap<>();

    public DialogueService(DialogueRuntime runtime, DialogueSessionManager sessions, PlayerFlagService flags) {
        this.runtime = runtime;
        this.sessions = sessions;
        this.flags = flags;
    }

    public DialogueSessionManager sessions() {
        return sessions;
    }

    public PlayerFlagService flags() {
        return flags;
    }

    static String tooFar(String npcName) {
        return "You are too far from " + npcName + ".";
    }

    // ==================== Open ====================

    /**
     * Opens a conversation and shows its start node. Replaces the player's open conversation, if any.
     *
     * @param npcName     the NPC's name from the click
     * @param npcLocation the NPC's location from the click; null falls back to the player's
     * @return false when the component cannot open (no component id)
     */
    public boolean open(Player player, GenericNpcDialogueObjective component, String npcName, Location npcLocation) {
        DataDrivenQuest quest = component.getQuest();
        String componentId = component.getComponentId();
        if (quest == null || componentId == null) {
            runtime.warn("NPC_DIALOGUE on '" + component.getNpcKey() + "' has no quest or component id - not opened");
            return false;
        }
        Location where = npcLocation != null ? npcLocation : player.getLocation();
        String world = where != null && where.getWorld() != null ? where.getWorld().getName()
            : player.getWorld() != null ? player.getWorld().getName() : null;
        String name = npcName == null || npcName.isBlank() ? component.getNpcKey() : ChatColor.stripColor(npcName);
        DialogueDefinition def = component.getDefinition();
        long now = runtime.now();
        DialogueSession session = new DialogueSession(player.getUniqueId(), quest.getId(), componentId,
            component.getNpcKey(), name, world,
            where != null ? where.getX() : 0, where != null ? where.getY() : 0, where != null ? where.getZ() : 0,
            def.timeoutSeconds() * 1000L, def.start(), now);
        sessions.open(session);
        runtime.debug("DIALOGUE " + player.getName() + " " + quest.getId() + "/" + componentId + " opened at node="
            + def.start());
        show(player, session, component, def.node(def.start()));
        return true;
    }

    // ==================== Say ====================

    /**
     * {@code /quest say [id] [step]}.
     *
     * @param sender  who typed it; refusal lines go here (the console for {@code --as})
     * @param player  the player who chooses
     * @param idArg   the option id or 1-based number; null re-shows the current node
     * @param stepArg the step from the click line; null means the current step
     */
    public void say(CommandSender sender, Player player, String idArg, String stepArg) {
        UUID playerId = player.getUniqueId();
        long now = runtime.now();

        if (idArg != null) {
            Long last = lastChoice.get(playerId);
            if (last != null && now - last < RATE_LIMIT_MS) {
                runtime.debug("DIALOGUE " + player.getName() + " say=" + idArg + " ignored (rate limit)");
                return;
            }
            lastChoice.put(playerId, now);
        }

        DialogueSession session = sessions.get(playerId);
        // A session mid-choice is never timed out: the choice touched it when it started.
        if (session == null || (!session.inFlight() && session.timedOut(now))) {
            if (session != null) sessions.close(playerId, session);
            status(sender, NOT_IN);
            return;
        }

        GenericNpcDialogueObjective component = resolve(player, session);
        Node node = component == null ? null : component.getDefinition().node(session.nodeId());
        if (component == null || node == null) {
            sessions.close(playerId, session);
            status(sender, ENDED);
            return;
        }
        // Any say on a live conversation counts as activity, refused or not: the timeout is for a
        // player who walked off, not for one who clicked an old line.
        session.touch(now);

        if (idArg == null) {
            if (session.inFlight()) {
                status(sender, ONE_MOMENT);
                return;
            }
            show(player, session, component, node);
            return;
        }

        if (!withinReach(player, session, component.getDefinition().maxDistance())) {
            status(sender, tooFar(session.npcName()));
            return;
        }
        if (session.inFlight()) {
            status(sender, ONE_MOMENT);
            return;
        }

        if (stepArg != null) {
            Integer step = parseInt(stepArg);
            if (step == null || step != session.step()) {
                refuse(sender, player, session, idArg, "old step " + stepArg + " (now " + session.step() + ")");
                return;
            }
        }
        String optionId = resolveOptionId(session, idArg);
        Option option = optionId == null ? null : findOption(node, optionId);
        if (option == null) {
            refuse(sender, player, session, idArg, "not shown at step " + session.step());
            return;
        }

        session.setInFlight(true);
        DataDrivenQuest quest = component.getQuest();
        CompletableFuture<Boolean> holds;
        try {
            holds = DialogueConditions.holds(player, quest, option.conditions(), runtime, flags);
        } catch (RuntimeException e) {
            holds = CompletableFuture.completedFuture(false);
        }
        holds.whenComplete((ok, ex) -> runtime.runOnMain(() -> {
            if (!sessions.isCurrent(session)) {
                session.setInFlight(false);
                status(sender, ENDED);
                return;
            }
            if (ex != null || !Boolean.TRUE.equals(ok)) {
                session.setInFlight(false);
                refuse(sender, player, session, option.id(), "condition failed");
                return;
            }
            if (!DialogueConditions.payable(player, option, runtime)) {
                session.setInFlight(false);
                runtime.debug("DIALOGUE " + player.getName() + " say=" + option.id() + " refused: cannot pay");
                status(sender, CANNOT_PAY);
                return;
            }
            apply(sender, player, session, component, node, option);
        }));
    }

    private void apply(CommandSender sender, Player player, DialogueSession session,
                       GenericNpcDialogueObjective component, Node node, Option option) {
        DataDrivenQuest quest = component.getQuest();
        String prefix = "DIALOGUE " + player.getName() + " " + quest.getId() + "/" + session.componentId()
            + " node=" + node.id() + " say=" + option.id() + " -> ";
        List<String> log = DialogueEffects.newLog();

        if (option.advanceState() == null) {
            String refusal;
            try {
                refusal = DialogueEffects.applyNow(player, quest, session.componentId(), option, runtime, flags, log);
            } catch (RuntimeException e) {
                session.setInFlight(false);
                runtime.warn(prefix + "failed: " + e);
                status(sender, NOTHING);
                return;
            }
            session.setInFlight(false);
            if (refusal != null) {
                runtime.debug(prefix + "refused: " + String.join(", ", log));
                status(sender, refusal);
                return;
            }
            next(player, session, component, option, prefix, log);
            return;
        }

        // Advancing reply: the path first, as TALK_TO does, so the next state's components see it.
        if (option.setsPath() != null) {
            quest.setPathChoice(player, option.setsPath());
            log.add("path " + option.setsPath());
        }
        QuestState target = option.advanceState();
        CompletableFuture<Boolean> advance;
        try {
            // Solo: a choice writes a path and flags that belong to one player (design 5.4).
            advance = ComponentAdvance.tryAdvance(quest, (Listener) component, player.getUniqueId(), target, null);
        } catch (RuntimeException e) {
            advance = CompletableFuture.failedFuture(e);
        }
        if (advance == null) advance = CompletableFuture.completedFuture(false);
        advance.whenComplete((committed, ex) -> runtime.runOnMain(() -> {
            session.setInFlight(false);
            if (ex != null || !Boolean.TRUE.equals(committed)) {
                sessions.close(player.getUniqueId(), session);
                runtime.debug(prefix + "advance to " + target + " refused"
                    + (ex != null ? " (" + ex.getMessage() + ")" : " (gate, or the state already moved)")
                    + " - nothing taken or given");
                status(sender, NOTHING);
                return;
            }
            log.add("advance " + target);
            try {
                DialogueEffects.applyAfterCommit(player, quest, session.componentId(), option, runtime, flags, log);
            } catch (RuntimeException e) {
                runtime.warn(prefix + "effects after the advance failed: " + e);
            }
            next(player, session, component, option, prefix, log);
        }));
    }

    /** Shows the goto node, or closes the conversation. */
    private void next(Player player, DialogueSession session, GenericNpcDialogueObjective component, Option option,
                      String prefix, List<String> log) {
        if (option.ends()) {
            log.add("end");
            sessions.close(player.getUniqueId(), session);
            runtime.debug(prefix + String.join(", ", log));
            return;
        }
        log.add("goto " + option.gotoNode());
        runtime.debug(prefix + String.join(", ", log));
        if (!sessions.isCurrent(session)) return;
        session.advanceTo(option.gotoNode());
        session.touch(runtime.now());
        show(player, session, component, component.getDefinition().node(option.gotoNode()));
    }

    // ==================== Show ====================

    /**
     * Evaluates the node's replies and renders it. Flags load first (the first open per player is
     * the one read). The session is marked in flight until the lines are out, so a say in between
     * gets "One moment...". An end node, or a node where no reply is open, closes the conversation
     * after its lines.
     */
    private void show(Player player, DialogueSession session, GenericNpcDialogueObjective component, Node node) {
        if (node == null) {
            sessions.close(player.getUniqueId(), session);
            return;
        }
        session.setInFlight(true);
        int step = session.step();
        CompletableFuture<Void> loaded;
        try {
            loaded = flags.ensureLoaded(player.getUniqueId());
        } catch (RuntimeException e) {
            loaded = CompletableFuture.completedFuture(null);
        }
        loaded.whenComplete((v, ex) -> runtime.runOnMain(() -> {
            if (!sessions.isCurrent(session) || session.step() != step) {
                session.setInFlight(false);
                return;
            }
            evaluate(player, component.getQuest(), node.options()).whenComplete((states, ex2) -> runtime.runOnMain(() -> {
                session.setInFlight(false);
                if (!sessions.isCurrent(session) || session.step() != step) return;
                List<OptionState> list = ex2 != null || states == null ? List.of() : states;
                List<String> open = new ArrayList<>();
                for (OptionState s : list) {
                    if (s.open()) open.add(s.option().id());
                }
                session.setShown(open);
                if (player.isOnline()) {
                    runtime.send(player, DialogueRenderer.render(session.npcName(), session.npcKey(), node, list, step));
                }
                if (open.isEmpty()) {
                    sessions.close(player.getUniqueId(), session);
                }
            }));
        }));
    }

    /** Each reply with its open flag: its {@code if} holds and its {@code take} can be paid. Server thread. */
    CompletableFuture<List<OptionState>> evaluate(Player player, DataDrivenQuest quest, List<Option> options) {
        List<CompletableFuture<OptionState>> parts = new ArrayList<>(options.size());
        for (Option option : options) {
            boolean payable;
            CompletableFuture<Boolean> holds;
            try {
                payable = DialogueConditions.payable(player, option, runtime);
                holds = DialogueConditions.holds(player, quest, option.conditions(), runtime, flags);
            } catch (RuntimeException e) {
                payable = false;
                holds = CompletableFuture.completedFuture(false);
            }
            boolean canPay = payable;
            parts.add(holds.handle((ok, ex) -> new OptionState(option, canPay && ex == null && Boolean.TRUE.equals(ok))));
        }
        return CompletableFuture.allOf(parts.toArray(CompletableFuture[]::new))
            .thenApply(v -> parts.stream().map(CompletableFuture::join).toList());
    }

    // ==================== Helpers ====================

    /** The live component for the session, or null when the quest moved on or the definition is gone. */
    private GenericNpcDialogueObjective resolve(Player player, DialogueSession session) {
        DataDrivenQuest quest = runtime.findQuest(session.questId());
        if (quest == null) return null;
        if (!(quest.getComponent(session.componentId()) instanceof GenericNpcDialogueObjective component)) return null;
        if (quest.getStateForPlayer(player) != component.getRequiredState()) return null;
        String path = component.getRequiresPath();
        if (path != null && !path.equals(quest.getPathChoiceCached(player))) return null;
        return component;
    }

    private static boolean withinReach(Player player, DialogueSession session, double maxDistance) {
        if (maxDistance <= 0) return true;
        Location at = player.getLocation();
        if (at == null || at.getWorld() == null || session.world() == null
            || !session.world().equals(at.getWorld().getName())) {
            return false;
        }
        double dx = at.getX() - session.x();
        double dy = at.getY() - session.y();
        double dz = at.getZ() - session.z();
        return dx * dx + dy * dy + dz * dz <= maxDistance * maxDistance;
    }

    /** The id as shown, or the n-th shown reply for a number 1..6. */
    private static String resolveOptionId(DialogueSession session, String arg) {
        String id = arg.trim().toLowerCase(java.util.Locale.ROOT);
        if (session.shown().contains(id)) return id;
        Integer n = parseInt(id);
        if (n != null && n >= 1 && n <= session.shown().size() && n <= DialogueParser.MAX_OPTIONS) {
            return session.shown().get(n - 1);
        }
        return null;
    }

    private static Option findOption(Node node, String id) {
        for (Option o : node.options()) {
            if (o.id().equals(id)) return o;
        }
        return null;
    }

    private void refuse(CommandSender sender, Player player, DialogueSession session, String id, String why) {
        runtime.debug("DIALOGUE " + player.getName() + " " + session.questId() + "/" + session.componentId()
            + " node=" + session.nodeId() + " say=" + id + " refused: " + why);
        status(sender, NOT_OPEN);
    }

    private void status(CommandSender to, String message) {
        runtime.send(to, List.of(DialogueRenderer.status(message)));
    }

    private static Integer parseInt(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException | NullPointerException e) {
            return null;
        }
    }

    /** Drops per-player state. Call on quit. */
    public void forget(UUID playerId) {
        sessions.close(playerId);
        lastChoice.remove(playerId);
        flags.evict(playerId);
    }
}
