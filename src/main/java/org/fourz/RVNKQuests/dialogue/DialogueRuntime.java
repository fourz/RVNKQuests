package org.fourz.RVNKQuests.dialogue;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.fourz.RVNKQuests.data.dto.RewardDTO;
import org.fourz.RVNKQuests.objective.generic.DeliverItemMatch;
import org.fourz.RVNKQuests.quest.DataDrivenQuest;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * What the dialogue engine needs from the server (#2702). {@link BukkitDialogueRuntime} is the
 * plugin's; tests pass their own, so the session rules and the effect order are tested without a
 * server.
 */
public interface DialogueRuntime {

    /** Wall-clock millis. */
    long now();

    /** Runs the task on the server thread (inline when already there is fine). */
    void runOnMain(Runnable task);

    /** The loaded data-driven quest with this id, or null. */
    DataDrivenQuest findQuest(String questId);

    /** How many matching items the player holds, any slot. Main thread. */
    int countItems(Player player, DeliverItemMatch match);

    /**
     * Takes up to {@code amount} matching items, main hand first. Main thread.
     *
     * @return how many were taken
     */
    int takeItems(Player player, DeliverItemMatch match, int amount);

    /** True when a Vault economy is registered. */
    boolean economyAvailable();

    /** True when the economy says the player has {@code amount}. False with no economy. */
    boolean canPay(Player player, int amount);

    /**
     * Withdraws {@code amount}.
     *
     * @return null when the money was taken, else the reason
     */
    String withdraw(Player player, int amount);

    /** True when the player discovered the lore entry; false without RVNKLore. */
    CompletableFuture<Boolean> hasDiscovery(UUID playerId, String loreId);

    /** True when the player has COMPLETED the quest. */
    CompletableFuture<Boolean> questDone(UUID playerId, String questId);

    /** Delivers a reply's {@code give} list ({@code once: server} honoured), as {@code on_advance} does. */
    void give(Player player, DataDrivenQuest quest, String componentId, String optionId, List<RewardDTO> rewards);

    /** Sends lines to a player or the console. */
    void send(CommandSender to, List<DialogueLine> lines);

    void debug(String message);

    void warn(String message);
}
