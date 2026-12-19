package org.fourz.RVNKQuests.dialogue;

import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.HoverEvent;
import net.md_5.bungee.api.chat.TextComponent;
import net.md_5.bungee.api.chat.hover.content.Text;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.fourz.RVNKQuests.RVNKQuests;
import org.fourz.RVNKQuests.data.dto.RewardDTO;
import org.fourz.RVNKQuests.integration.ILoreIntegration;
import org.fourz.RVNKQuests.objective.generic.DeliverItemMatch;
import org.fourz.RVNKQuests.quest.DataDrivenQuest;
import org.fourz.RVNKQuests.quest.QuestState;
import org.fourz.RVNKQuests.service.IJournalService;
import org.fourz.RVNKQuests.service.IQuestProgressService;
import org.fourz.RVNKQuests.service.IRewardService;
import org.fourz.RVNKQuests.service.OnceRewards;
import org.fourz.RVNKQuests.service.reward.EconomyAccess;
import org.fourz.rvnkcore.util.log.LogManager;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** The plugin's {@link DialogueRuntime} (#2702). */
public class BukkitDialogueRuntime implements DialogueRuntime {

    private final RVNKQuests plugin;
    private final LogManager logger;

    public BukkitDialogueRuntime(RVNKQuests plugin) {
        this.plugin = plugin;
        this.logger = LogManager.getInstance(plugin, "NpcDialogue");
    }

    @Override
    public long now() {
        return System.currentTimeMillis();
    }

    @Override
    public void runOnMain(Runnable task) {
        if (Bukkit.isPrimaryThread()) {
            task.run();
            return;
        }
        if (!plugin.isEnabled()) return;
        try {
            Bukkit.getScheduler().runTask(plugin, task);
        } catch (RuntimeException e) {
            logger.warning("Dialogue task not run - scheduler unavailable: " + e.getMessage());
        }
    }

    @Override
    public DataDrivenQuest findQuest(String questId) {
        if (plugin.getQuestManager() == null || questId == null) return null;
        return plugin.getQuestManager().getQuest(questId)
            .filter(q -> q instanceof DataDrivenQuest)
            .map(q -> (DataDrivenQuest) q)
            .orElse(null);
    }

    @Override
    public int countItems(Player player, DeliverItemMatch match) {
        PlayerInventory inv = player.getInventory();
        if (inv == null) return 0;
        int count = 0;
        ItemStack[] contents = inv.getContents();
        if (contents != null) {
            for (ItemStack stack : contents) {
                if (match.matches(stack)) count += stack.getAmount();
            }
        }
        return count;
    }

    @Override
    public int takeItems(Player player, DeliverItemMatch match, int amount) {
        PlayerInventory inv = player.getInventory();
        if (inv == null) return 0;
        int remaining = amount;
        ItemStack hand = inv.getItemInMainHand();
        if (match.matches(hand)) {
            int take = Math.min(hand.getAmount(), remaining);
            int left = hand.getAmount() - take;
            if (left <= 0) {
                inv.setItemInMainHand(null);
            } else {
                hand.setAmount(left);
                inv.setItemInMainHand(hand);
            }
            remaining -= take;
        }
        ItemStack[] contents = inv.getContents();
        for (int slot = 0; contents != null && slot < contents.length && remaining > 0; slot++) {
            ItemStack stack = contents[slot];
            if (!match.matches(stack)) continue;
            int take = Math.min(stack.getAmount(), remaining);
            int left = stack.getAmount() - take;
            if (left <= 0) {
                inv.setItem(slot, null);
            } else {
                stack.setAmount(left);
                inv.setItem(slot, stack);
            }
            remaining -= take;
        }
        return amount - remaining;
    }

    @Override
    public boolean economyAvailable() {
        return EconomyAccess.isAvailable();
    }

    @Override
    public boolean canPay(Player player, int amount) {
        return EconomyAccess.has(player.getUniqueId(), amount);
    }

    @Override
    public String withdraw(Player player, int amount) {
        return EconomyAccess.withdraw(player.getUniqueId(), amount);
    }

    @Override
    public CompletableFuture<Boolean> hasDiscovery(UUID playerId, String loreId) {
        ILoreIntegration lore = plugin.getLoreIntegration();
        if (lore == null || !lore.isLoreAvailable()) return CompletableFuture.completedFuture(false);
        return lore.hasDiscovered(playerId, loreId);
    }

    @Override
    public CompletableFuture<Boolean> questDone(UUID playerId, String questId) {
        IQuestProgressService progress = plugin.getQuestProgressService();
        if (progress == null) return CompletableFuture.completedFuture(false);
        return progress.getQuestState(playerId, questId).thenApply(state -> state == QuestState.COMPLETED);
    }

    @Override
    public void give(Player player, DataDrivenQuest quest, String componentId, String optionId,
                     List<RewardDTO> rewards) {
        IRewardService rewardService = plugin.getRewardService();
        if (rewardService == null) {
            logger.warning("Dialogue give for quest " + quest.getId() + " reply '" + optionId
                + "' skipped - reward service unavailable");
            return;
        }
        UUID playerId = player.getUniqueId();
        String key = componentId + "." + optionId;
        OnceRewards.claimAndFilter(plugin.getOnceRewardStore(), quest.getId(), key, playerId, rewards, logger::warning)
            .thenAccept(toDeliver -> {
                if (toDeliver.isEmpty()) return;
                runOnMain(() -> rewardService.deliverRewards(playerId, quest.getId(), toDeliver, true)
                    .thenAccept(result -> {
                        logger.debug("Dialogue give " + quest.getId() + "/" + key + " for " + player.getName()
                            + ": " + result.successCount() + " delivered, " + result.failureCount() + " failed");
                        if (result.successCount() > 0) {
                            IJournalService journal = plugin.getJournalService();
                            if (journal != null && journal.isAvailable()) {
                                journal.recordRewardClaimed(playerId, quest.getId(),
                                    "dialogue " + key + ": " + result.successCount() + " reward(s) delivered");
                            }
                        }
                    })
                    .exceptionally(ex -> {
                        logger.warning("Dialogue give failed for " + player.getName() + " on quest " + quest.getId()
                            + " reply '" + optionId + "': " + ex);
                        return null;
                    }));
            });
    }

    @Override
    public void send(CommandSender to, List<DialogueLine> lines) {
        if (to == null) return;
        for (DialogueLine line : lines) {
            if (line.clickable() && to instanceof Player player) {
                BaseComponent[] parts = TextComponent.fromLegacyText(line.text());
                ClickEvent click = new ClickEvent(ClickEvent.Action.RUN_COMMAND, line.command());
                HoverEvent hover = line.hover() == null ? null
                    : new HoverEvent(HoverEvent.Action.SHOW_TEXT, new Text(line.hover()));
                for (BaseComponent part : parts) {
                    part.setClickEvent(click);
                    if (hover != null) part.setHoverEvent(hover);
                }
                player.spigot().sendMessage(parts);
            } else {
                to.sendMessage(line.text());
            }
        }
    }

    @Override
    public void debug(String message) {
        logger.debug(message);
    }

    @Override
    public void warn(String message) {
        logger.warning(message);
    }
}
