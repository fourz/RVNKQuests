package org.fourz.RVNKQuests.dialogue;

import org.bukkit.entity.Player;
import org.fourz.RVNKQuests.dialogue.DialogueDefinition.Condition;
import org.fourz.RVNKQuests.dialogue.DialogueDefinition.Option;
import org.fourz.RVNKQuests.dialogue.DialogueDefinition.TakeItem;
import org.fourz.RVNKQuests.quest.DataDrivenQuest;
import org.fourz.RVNKQuests.service.PlayerFlagService;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Evaluates a reply's {@code if:} list and whether its {@code take} can be paid (#2702, design 5.1).
 *
 * <p>Call on the server thread: the item, flag and path tests read the inventory and caches at once.
 * {@code has_discovery} and {@code quest_done} are asynchronous; the result completes when they
 * resolve. A test that fails to resolve counts as false, so the reply hides. The returned future
 * never completes exceptionally.</p>
 */
public final class DialogueConditions {

    private DialogueConditions() {
    }

    /** True when every condition holds. */
    public static CompletableFuture<Boolean> holds(Player player, DataDrivenQuest quest, List<Condition> conditions,
                                                   DialogueRuntime runtime, PlayerFlagService flags) {
        if (conditions == null || conditions.isEmpty()) {
            return CompletableFuture.completedFuture(true);
        }
        UUID playerId = player.getUniqueId();
        List<CompletableFuture<Boolean>> pending = new ArrayList<>();
        for (Condition c : conditions) {
            switch (c.kind()) {
                case HAS_ITEM -> {
                    if (runtime.countItems(player, c.item()) < c.amount()) return done(false);
                }
                case LACKS_ITEM -> {
                    if (runtime.countItems(player, c.item()) >= c.amount()) return done(false);
                }
                case HAS_FLAG -> {
                    if (!flags.has(playerId, flagQuest(c, quest), c.value())) return done(false);
                }
                case LACKS_FLAG -> {
                    if (flags.has(playerId, flagQuest(c, quest), c.value())) return done(false);
                }
                case PATH -> {
                    String cached = quest.getPathChoiceCached(player);
                    if (cached != null) {
                        if (!cached.equals(c.value())) return done(false);
                    } else {
                        pending.add(safe(() -> quest.getPathChoice(playerId))
                            .thenApply(path -> c.value().equals(path)));
                    }
                }
                case HAS_DISCOVERY -> pending.add(safe(() -> runtime.hasDiscovery(playerId, c.value())));
                case QUEST_DONE -> pending.add(safe(() -> runtime.questDone(playerId, c.questId())));
            }
        }
        if (pending.isEmpty()) return done(true);
        List<CompletableFuture<Boolean>> guarded = pending.stream()
            .map(f -> f.handle((v, ex) -> ex == null && Boolean.TRUE.equals(v)))
            .toList();
        return CompletableFuture.allOf(guarded.toArray(CompletableFuture[]::new))
            .handle((v, ex) -> guarded.stream().allMatch(f -> Boolean.TRUE.equals(f.getNow(false))));
    }

    /**
     * True when the reply's {@code take} can be paid now: every item in hand or inventory, and the
     * currency through Vault. With no economy a currency cost is never payable. Server thread.
     */
    public static boolean payable(Player player, Option option, DialogueRuntime runtime) {
        for (TakeItem item : option.take().items()) {
            if (runtime.countItems(player, item.match()) < item.amount()) return false;
        }
        int currency = option.take().currency();
        if (currency > 0) {
            if (!runtime.economyAvailable()) return false;
            return runtime.canPay(player, currency);
        }
        return true;
    }

    private static String flagQuest(Condition c, DataDrivenQuest quest) {
        return c.questId() != null ? c.questId() : quest.getId();
    }

    private static CompletableFuture<Boolean> done(boolean value) {
        return CompletableFuture.completedFuture(value);
    }

    private static <T> CompletableFuture<T> safe(java.util.function.Supplier<CompletableFuture<T>> call) {
        try {
            CompletableFuture<T> f = call.get();
            return f != null ? f : CompletableFuture.failedFuture(new IllegalStateException("no result"));
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
    }
}
