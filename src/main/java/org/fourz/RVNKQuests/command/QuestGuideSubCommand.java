package org.fourz.RVNKQuests.command;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.fourz.RVNKQuests.RVNKQuests;
import org.fourz.RVNKQuests.waypoint.GuideControl;
import org.fourz.RVNKQuests.waypoint.GuideMode;
import org.fourz.RVNKQuests.waypoint.GuideRequest;
import org.fourz.RVNKQuests.waypoint.WaypointService;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code /quest guide} (#2591): staff and the chatbot set, pass or clear the guide bar of named players.
 * Works from the console. The same control as {@code POST /api/quests/guide}.
 */
public class QuestGuideSubCommand extends BaseSubCommand {

    public QuestGuideSubCommand(RVNKQuests plugin) {
        super(plugin, "guide", "Set, pass or clear a player's guide bar (QA, event, tour)", GuideRequest.USAGE,
            "rvnkquests.admin", false);
    }

    @Override
    protected boolean executeSubCommand(CommandSender sender, String[] args) {
        WaypointService svc = plugin.getWaypointService();
        if (svc == null) {
            sendErrorMessage(sender, "Waypoints are not running on this server.");
            return true;
        }
        GuideRequest req = GuideRequest.parse(args);
        if (req.isError()) {
            sendErrorMessage(sender, req.error());
            sendMessage(sender, "&7Usage: " + GuideRequest.USAGE);
            return true;
        }
        GuideControl.Outcome out = GuideControl.apply(req, svc, plugin.getServer());
        for (String line : out.lines()) sendMessage(sender, (out.ok() ? "&a" : "&e") + line);
        return true;
    }

    @Override
    protected List<String> getTabCompletionOptions(CommandSender sender, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (Player p : plugin.getServer().getOnlinePlayers()) out.add(p.getName());
        } else if (args.length == 2) {
            out.addAll(List.of("set", "pass", "clear"));
        } else if (args.length == 3 && "set".equalsIgnoreCase(args[1])) {
            for (GuideMode m : GuideMode.values()) out.add(m.key());
        } else if (args.length == 4 && "set".equalsIgnoreCase(args[1]) && sender instanceof Player p) {
            out.add(p.getWorld().getName());
        }
        String last = args.length == 0 ? "" : args[args.length - 1].toLowerCase();
        out.removeIf(s -> !s.toLowerCase().startsWith(last));
        return out;
    }
}
