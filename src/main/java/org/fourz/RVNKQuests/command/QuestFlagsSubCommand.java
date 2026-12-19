package org.fourz.RVNKQuests.command;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.fourz.RVNKQuests.RVNKQuests;
import org.fourz.RVNKQuests.dialogue.DialogueParser;
import org.fourz.RVNKQuests.quest.Quest;
import org.fourz.RVNKQuests.service.PlayerFlagService;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * {@code /quest debug flags <player> <quest> [set|clear <flag>]} - read or change a player's dialogue
 * flags on one quest (#2702). Admin only. The list shows the engine's hidden {@code ~} flags too,
 * marked, so an admin can see why a "give once" reply did not give.
 */
public class QuestFlagsSubCommand extends BaseSubCommand {

    public QuestFlagsSubCommand(RVNKQuests plugin) {
        super(plugin, "flags", "Read or change a player's quest flags",
            "/quest debug flags <player> <quest> [set|clear <flag>]", "rvnkquests.admin", false);
    }

    @Override
    protected boolean executeSubCommand(CommandSender sender, String[] args) {
        if (!validateArgs(sender, args, 2)) return true;
        PlayerFlagService flags = plugin.getPlayerFlags();
        if (flags == null) {
            sendErrorMessage(sender, "Quest flags are not available.");
            return true;
        }
        Player target = Bukkit.getPlayerExact(args[0]);
        if (target == null) {
            sendErrorMessage(sender, "Player not online: " + args[0]);
            return true;
        }
        Optional<Quest> quest = plugin.getQuestManager().getQuest(args[1]);
        if (quest.isEmpty()) {
            sendErrorMessage(sender, "No quest registered with id '" + args[1] + "'.");
            return true;
        }
        String questId = quest.get().getId();

        if (args.length >= 3) {
            String op = args[2].toLowerCase(Locale.ROOT);
            if (args.length < 4 || !(op.equals("set") || op.equals("clear"))) {
                sendErrorMessage(sender, "Usage: " + getUsage());
                return true;
            }
            String flag = args[3].toLowerCase(Locale.ROOT);
            if (!DialogueParser.FLAG_NAME.matcher(flag).matches()) {
                sendErrorMessage(sender, "Flag names match " + DialogueParser.FLAG_NAME.pattern());
                return true;
            }
            var write = op.equals("set") ? flags.set(target.getUniqueId(), questId, flag)
                : flags.clear(target.getUniqueId(), questId, flag);
            write.whenComplete((changed, ex) -> Bukkit.getScheduler().runTask(plugin, () -> {
                if (ex != null) {
                    sendErrorMessage(sender, "Flag " + op + " failed: " + ex.getMessage());
                } else {
                    sendSuccessMessage(sender, "Flag " + flag + " " + (op.equals("set") ? "set" : "cleared")
                        + " for " + target.getName() + " on " + questId
                        + (Boolean.TRUE.equals(changed) ? "" : " (no change)"));
                }
            }));
            logger.info("QUEST FLAGS " + op + " " + questId + ":" + flag + " for " + target.getName()
                + " by " + sender.getName());
            return true;
        }

        flags.flags(target.getUniqueId(), questId).whenComplete((set, ex) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (ex != null) {
                sendErrorMessage(sender, "Flag read failed: " + ex.getMessage());
                return;
            }
            Set<String> visible = PlayerFlagService.visible(set);
            int hidden = set.size() - visible.size();
            sendMessage(sender, "&6Flags of &f" + target.getName() + " &6on &f" + questId + "&6: &f"
                + (visible.isEmpty() ? "-" : String.join(", ", visible))
                + (hidden > 0 ? " &8(+" + hidden + " engine: " + String.join(", ",
                    set.stream().filter(f -> f.startsWith(PlayerFlagService.HIDDEN_PREFIX)).toList()) + ")" : ""));
        }));
        return true;
    }
}
