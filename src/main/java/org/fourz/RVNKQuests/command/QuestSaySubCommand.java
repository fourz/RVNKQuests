package org.fourz.RVNKQuests.command;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.fourz.RVNKQuests.RVNKQuests;
import org.fourz.RVNKQuests.dialogue.DialogueService;
import org.fourz.RVNKQuests.util.QaFireGate;
import org.fourz.RVNKQuests.util.ServerTier;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * {@code /quest say} - choose a reply in an NPC conversation (#2702, NPC_DIALOGUE).
 *
 * <pre>
 * /quest say                        show the current node again (chat scrolled away)
 * /quest say &lt;id&gt; [step]            choose a reply; a number 1..6 picks the n-th numbered line
 * /quest say &lt;id&gt; &lt;step&gt; --as &lt;p&gt;   console and staff: choose for player &lt;p&gt; (QA)
 * </pre>
 *
 * <p>The clickable reply lines run {@code /quest say <id> <step>} as the player, so the permission
 * {@code rvnkquests.say} is default true. {@code --as} needs {@code rvnkquests.admin} and passes
 * {@link QaFireGate}, the rule of {@code /quest debug fire}: any target on Dev, only targets with
 * {@code rvnkcore.qa.subject} elsewhere. Every check and its refusal line are in {@link DialogueService}.</p>
 */
public class QuestSaySubCommand extends BaseSubCommand {

    public static final String PERMISSION = "rvnkquests.say";

    public QuestSaySubCommand(RVNKQuests plugin) {
        super(plugin, "say", "Choose a reply in an NPC conversation",
            "/quest say [<reply> [step]] [--as <player>]", PERMISSION, false);
    }

    /** The parsed arguments: reply id, step, and the --as target name (any may be null). */
    record Args(String id, String step, String as, String error) {
    }

    /** Splits {@code [id [step]] [--as <player>]}. */
    static Args parse(String[] args) {
        List<String> plain = new ArrayList<>();
        String as = null;
        for (int i = 0; i < args.length; i++) {
            if ("--as".equalsIgnoreCase(args[i])) {
                if (i + 1 >= args.length) return new Args(null, null, null, "--as needs a player name");
                as = args[++i];
            } else {
                plain.add(args[i]);
            }
        }
        if (plain.size() > 2) return new Args(null, null, null, "too many arguments");
        return new Args(plain.isEmpty() ? null : plain.get(0), plain.size() > 1 ? plain.get(1) : null, as, null);
    }

    @Override
    protected boolean executeSubCommand(CommandSender sender, String[] args) {
        Args parsed = parse(args);
        if (parsed.error() != null) {
            sendErrorMessage(sender, parsed.error() + ". Usage: " + getUsage());
            return true;
        }

        DialogueService service = plugin.getDialogueService();
        if (service == null) {
            sendErrorMessage(sender, "NPC conversations are not available on this server (no NPC bridge).");
            return true;
        }

        Player player;
        if (parsed.as() != null) {
            player = Bukkit.getPlayerExact(parsed.as());
            if (player == null) {
                sendErrorMessage(sender, "Player not online: " + parsed.as());
                return true;
            }
            boolean self = sender instanceof Player p && p.getUniqueId().equals(player.getUniqueId());
            if (!self) {
                String tier = ServerTier.resolve();
                QaFireGate.Decision gate = QaFireGate.evaluate(tier,
                    sender.hasPermission(QaFireGate.PERM_ADMIN) || sender.isOp(),
                    player.hasPermission(QaFireGate.PERM_QA_SUBJECT));
                if (!gate.allowed()) {
                    sendErrorMessage(sender, "Refused: " + gate.reason());
                    logger.info("QUEST SAY --as " + player.getName() + " by " + sender.getName() + " REFUSED: "
                        + gate.reason());
                    return true;
                }
                logger.info("QUEST SAY --as " + player.getName() + " by " + sender.getName() + " ("
                    + gate.reason() + "): " + (parsed.id() == null ? "(show)" : parsed.id())
                    + (parsed.step() == null ? "" : " " + parsed.step()));
            }
        } else if (sender instanceof Player p) {
            player = p;
        } else {
            sendErrorMessage(sender, "Console must name the player: /quest say <reply> <step> --as <player>");
            return true;
        }

        service.say(sender, player, parsed.id(), parsed.step());
        return true;
    }

    @Override
    protected List<String> getTabCompletionOptions(CommandSender sender, String[] args) {
        if (args.length == 1 && sender instanceof Player p && plugin.getDialogueService() != null) {
            var session = plugin.getDialogueService().sessions().get(p.getUniqueId());
            if (session != null) {
                String partial = args[0].toLowerCase(java.util.Locale.ROOT);
                return session.shown().stream().filter(id -> id.startsWith(partial)).toList();
            }
        }
        return Collections.emptyList();
    }
}
