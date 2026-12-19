package org.fourz.RVNKQuests.command;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.fourz.RVNKQuests.RVNKQuests;
import org.fourz.RVNKQuests.quest.Quest;
import org.fourz.RVNKQuests.quest.QuestManager;
import org.fourz.RVNKQuests.quest.QuestState;

import org.fourz.rvnkcore.util.log.LogManager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.logging.Level;

/**
 * Debug subcommand for RVNKQuests.
 * Provides diagnostic commands for troubleshooting quest system issues.
 *
 * Usage:
 *   /quest debug diagnostics - Show system health status
 *   /quest debug list - List all registered quests with status
 *   /quest debug player [name] - Show player quest progress
 *   /quest debug loglevel [level] - View or change log level
 */
public class QuestDebugSubCommand extends BaseSubCommand {

    private static final List<String> SUB_COMMANDS = Arrays.asList(
        "diagnostics", "list", "player", "loglevel", "seed", "setstate", "setup", "preflight", "party",
        // #2093 — the five tools #1867 specified but never shipped. Read-only first, then the
        // three that mutate: trace and session are Dev only (ServerTier); fire uses QaFireGate (#2265).
        "coords", "drift", "fire", "trace", "session",
        // #2264 objective waypoints, read-only
        "waypoint",
        // #2702 dialogue flags (read; set/clear write)
        "flags"
    );

    private SeedSubCommand seedSubCommand;
    private QuestSetStateSubCommand setStateSubCommand;
    private QuestPreflightSubCommand preflightSubCommand;

    // #2093
    private QuestCoordsSubCommand coordsSubCommand;
    private QuestDriftSubCommand driftSubCommand;
    private QuestFireSubCommand fireSubCommand;
    private QuestTraceSubCommand traceSubCommand;
    private QuestSessionSubCommand sessionSubCommand;
    private QuestFlagsSubCommand flagsSubCommand;   // #2702

    private static final List<String> LOG_LEVELS = Arrays.asList("DEBUG", "INFO", "WARN", "OFF");

    public QuestDebugSubCommand(RVNKQuests plugin) {
        super(plugin, "debug", "Debug and diagnostics commands",
              "/quest debug <subcommand>", "rvnkquests.admin", false);
        this.seedSubCommand = new SeedSubCommand(plugin);
        this.setStateSubCommand = new QuestSetStateSubCommand(plugin);
        this.preflightSubCommand = new QuestPreflightSubCommand(plugin);
        this.coordsSubCommand = new QuestCoordsSubCommand(plugin);
        this.driftSubCommand = new QuestDriftSubCommand(plugin);
        this.fireSubCommand = new QuestFireSubCommand(plugin);
        this.traceSubCommand = new QuestTraceSubCommand(plugin);
        this.sessionSubCommand = new QuestSessionSubCommand(plugin);
        this.flagsSubCommand = new QuestFlagsSubCommand(plugin);
    }

    /**
     * Ends any live QA session, restoring the log level (#2093), and drops every trace sink so it
     * cannot outlive its command sender.
     *
     * <p>Called from the plugin's shutdown path. A session raises the log level in memory only, so
     * this is belt-and-braces rather than the sole guard — but a trace sink holding a
     * {@code CommandSender} across a reload is a real leak.</p>
     */
    public void shutdown() {
        if (sessionSubCommand != null) {
            sessionSubCommand.shutdown();
        }
        org.fourz.RVNKQuests.util.QuestTrace.clear();
    }

    @Override
    protected boolean executeSubCommand(CommandSender sender, String[] args) {
        if (args.length == 0) {
            showUsage(sender);
            return true;
        }

        String subCommand = args[0].toLowerCase();
        String[] subArgs = args.length > 1 ? Arrays.copyOfRange(args, 1, args.length) : new String[0];

        switch (subCommand) {
            case "diagnostics":
            case "diag":
                return executeDiagnostics(sender);
            case "list":
            case "ls":
                return executeList(sender);
            case "player":
            case "p":
                return executePlayer(sender, subArgs);
            case "loglevel":
            case "level":
                return handleLogLevel(sender, subArgs);
            case "seed":
                return seedSubCommand.execute(sender, subArgs);
            case "setstate":
                return setStateSubCommand.execute(sender, subArgs);
            case "setup":
                return executeSetup(sender);
            case "preflight":
            case "pf":
                return preflightSubCommand.execute(sender, subArgs);
            case "party":
                return executeParty(sender, subArgs);
            // #2093
            case "coords":
                return coordsSubCommand.execute(sender, subArgs);
            case "drift":
                return driftSubCommand.execute(sender, subArgs);
            case "fire":
                return fireSubCommand.execute(sender, subArgs);
            case "trace":
                return traceSubCommand.execute(sender, subArgs);
            case "session":
                return sessionSubCommand.execute(sender, subArgs);
            case "waypoint":
            case "wp":
                return executeWaypoint(sender, subArgs);
            case "flags":
                return flagsSubCommand.execute(sender, subArgs);
            default:
                sendErrorMessage(sender, "Unknown debug command: " + subCommand);
                showUsage(sender);
                return true;
        }
    }

    private void showUsage(CommandSender sender) {
        sendMessage(sender, "&6=== RVNKQuests Debug Commands ===");
        sendMessage(sender, "&7/quest debug diagnostics &8- Show system health status");
        sendMessage(sender, "&7/quest debug list &8- List all registered quests");
        sendMessage(sender, "&7/quest debug player [name] &8- Show player quest progress");
        sendMessage(sender, "&7/quest debug loglevel [level] &8- View or change log level");
        sendMessage(sender, "&7/quest debug seed <action> &8- Seed/cleanup test data");
        sendMessage(sender, "&7/quest debug setstate <quest> <state> [player] &8- Set quest state (bypasses validation)");
        sendMessage(sender, "&7/quest debug setup &8- Bootstrap LuckPerms permission defaults");
        sendMessage(sender, "&7/quest debug preflight <quest> [--no-load] [--force] &8- Check worlds, blocks, states, rewards");
        sendMessage(sender, "&7/quest debug party [player] &8- Show live quest parties and member positions");
        sendMessage(sender, "&7/quest debug coords <quest> &8- Coordinates, distances, co-location");
        sendMessage(sender, "&7/quest debug drift <quest> &8- Diff on-disk YAML against the live definition");
        sendMessage(sender, "&8/quest debug fire <quest> <component> <player> &8- Exercise one advance (Dev, or a QA subject)");
        sendMessage(sender, "&8/quest debug trace <player|off|status> &8- Stream state decisions (Dev)");
        sendMessage(sender, "&8/quest debug session <start|end|status> [player] &8- Bracket a QA run (Dev)");
        sendMessage(sender, "&7/quest debug waypoint <player> &8- Tracked quest, resolved waypoint, distance, style");
        sendMessage(sender, "&7/quest debug flags <player> <quest> [set|clear <flag>] &8- Dialogue flags (#2702)");
        sendMessage(sender, "&8   coords/drift are read-only and run on any tier. trace/session are Dev only.");
        sendMessage(sender, "&8   fire runs on Dev, and elsewhere only on a target with rvnkcore.qa.subject.");
    }

    /**
     * impl-15: Show diagnostic information about the quest system
     */
    private boolean executeDiagnostics(CommandSender sender) {
        sendMessage(sender, "&6=== RVNKQuests Diagnostics ===");

        // Plugin status
        sendMessage(sender, "&7Plugin Version: &f" + plugin.getDescription().getVersion());

        // Quest Manager status
        QuestManager qm = plugin.getQuestManager();
        if (qm != null) {
            List<Quest> quests = qm.getAllQuests();
            List<String> questIds = qm.getQuestIds();

            sendMessage(sender, "&7Quest System:");
            sendMessage(sender, "&7  Registered Quests: &f" + quests.size());
            sendMessage(sender, "&7  Quest IDs: &f" + String.join(", ", questIds));

            // Count quests by state — use per-player state when sender is a player
            int activeCount = 0;
            int notStartedCount = 0;
            int completedCount = 0;
            boolean hasPlayerContext = sender instanceof Player;
            Player playerSender = hasPlayerContext ? (Player) sender : null;
            for (Quest quest : quests) {
                QuestState state = hasPlayerContext
                    ? quest.getStateForPlayer(playerSender)
                    : quest.getCurrentState();
                if (state == QuestState.QUEST_ACTIVE || state == QuestState.OBJECTIVE_FOUND ||
                    state == QuestState.TRIGGER_FOUND) {
                    activeCount++;
                } else if (state == QuestState.COMPLETED) {
                    completedCount++;
                } else {
                    notStartedCount++;
                }
            }
            String contextLabel = hasPlayerContext ? " (for " + playerSender.getName() + ")" : " (global)";
            sendMessage(sender, "&7  Active: &a" + activeCount + "&7, Not Started: &e" + notStartedCount +
                       "&7, Completed: &b" + completedCount + "&7" + contextLabel);
        } else {
            sendMessage(sender, "&7Quest Manager: &cNOT INITIALIZED");
        }

        // Config Manager status
        if (plugin.getConfigManager() != null) {
            String logLevel = plugin.getConfig().getString("general.logLevel", "INFO");
            sendMessage(sender, "&7Config Status: &aLoaded");
            sendMessage(sender, "&7  Log Level: &f" + logLevel);
        } else {
            sendMessage(sender, "&7Config Manager: &cNOT INITIALIZED");
        }

        // Lore Database status
        if (plugin.hasLoreDatabase()) {
            sendMessage(sender, "&7Lore Database: &aENABLED");
        } else {
            sendMessage(sender, "&7Lore Database: &7disabled");
        }

        // Server info
        sendMessage(sender, "&7Online Players: &f" + Bukkit.getOnlinePlayers().size());

        // Memory usage
        Runtime runtime = Runtime.getRuntime();
        long usedMemory = (runtime.totalMemory() - runtime.freeMemory()) / 1024 / 1024;
        long maxMemory = runtime.maxMemory() / 1024 / 1024;
        sendMessage(sender, "&7Memory: &f" + usedMemory + "MB / " + maxMemory + "MB");

        // RVNKCore integration check
        boolean rvnkCorePresent = Bukkit.getPluginManager().getPlugin("RVNKCore") != null;
        sendMessage(sender, "&7RVNKCore: " + (rvnkCorePresent ? "&aConnected" : "&cNot Found"));

        reportWorldEvents(sender);

        return true;
    }

    /**
     * WORLD_EVENT scheduler state and the beats it would arbitrate (#1017).
     *
     * <p>Without this the feature is invisible until a beat fires. A WORLD_EVENT quest that never
     * triggers has several silent causes — the poll not running, the component in no
     * {@code state_mapping} bucket so it is never discovered, or a sibling quest outranking it on
     * priority — and none of them produce a log line. Listing the live beats in priority order
     * makes the third cause readable at a glance and the first two checkable.</p>
     */
    private void reportWorldEvents(CommandSender sender) {
        org.fourz.RVNKQuests.trigger.WorldEventScheduler scheduler = plugin.getWorldEventScheduler();
        if (scheduler == null) {
            sendMessage(sender, "&7WORLD_EVENT: &cscheduler not initialised");
            return;
        }

        sendMessage(sender, "&7WORLD_EVENT poll: "
                + (scheduler.isRunning() ? "&aRUNNING" : "&cSTOPPED"));

        java.util.Map<String, List<String>> registered = scheduler.describeRegistered();
        if (registered.isEmpty()) {
            sendMessage(sender, "&7  No WORLD_EVENT beats are discoverable.");
            sendMessage(sender, "&8  A declared component is only discoverable once it is in a"
                    + " state_mapping bucket - check /quest debug preflight <quest>.");
            return;
        }
        for (var entry : registered.entrySet()) {
            sendMessage(sender, "&7  " + entry.getKey() + " &8(priority order)");
            for (String line : entry.getValue()) {
                sendMessage(sender, "&8    " + line);
            }
        }
    }

    /**
     * impl-16: List all registered quests with their status
     */
    private boolean executeList(CommandSender sender) {
        QuestManager qm = plugin.getQuestManager();
        if (qm == null) {
            sendErrorMessage(sender, "Quest Manager not initialized");
            return true;
        }

        List<Quest> quests = qm.getAllQuests();

        sendMessage(sender, "&6=== Registered Quests (" + quests.size() + ") ===");

        if (quests.isEmpty()) {
            sendMessage(sender, "&7No quests registered.");
            return true;
        }

        boolean hasPlayerContext = sender instanceof Player;
        Player listPlayer = hasPlayerContext ? (Player) sender : null;
        if (hasPlayerContext) {
            sendMessage(sender, "&7(Showing state for: &f" + listPlayer.getName() + "&7)");
        }

        for (Quest quest : quests) {
            String id = quest.getId();
            String name = quest.getName();
            QuestState state = hasPlayerContext
                ? quest.getStateForPlayer(listPlayer)
                : quest.getCurrentState();
            String trigger = quest.getStartTrigger();

            // Color-code based on state
            String stateColor;
            switch (state) {
                case QUEST_ACTIVE:
                case OBJECTIVE_FOUND:
                    stateColor = "&a";
                    break;
                case COMPLETED:
                    stateColor = "&b";
                    break;
                case NOT_STARTED:
                    stateColor = "&7";
                    break;
                case TRIGGER_FOUND:
                default:
                    stateColor = "&e";
            }

            sendMessage(sender, stateColor + "● &f" + id + " &7- &f" + name);
            sendMessage(sender, "  &7State: " + stateColor + state.name() +
                       " &7| Trigger: &f" + (trigger != null ? trigger : "N/A"));
        }

        return true;
    }

    /**
     * impl-17: Show player quest progress
     */
    private boolean executePlayer(CommandSender sender, String[] args) {
        Player target;

        if (args.length > 0) {
            target = Bukkit.getPlayer(args[0]);
            if (target == null) {
                sendErrorMessage(sender, "Player not found: " + args[0]);
                return true;
            }
        } else if (sender instanceof Player) {
            target = (Player) sender;
        } else {
            sendErrorMessage(sender, "Usage: /quest debug player <name>");
            return true;
        }

        QuestManager qm = plugin.getQuestManager();
        if (qm == null) {
            sendErrorMessage(sender, "Quest Manager not initialized");
            return true;
        }

        List<Quest> quests = qm.getAllQuests();

        sendMessage(sender, "&6=== Quest Progress: " + target.getName() + " ===");
        sendMessage(sender, "&7UUID: &f" + target.getUniqueId());
        sendMessage(sender, "&7World: &f" + target.getWorld().getName());

        if (quests.isEmpty()) {
            sendMessage(sender, "&7No quests registered.");
            return true;
        }

        int completedCount = 0;
        int inProgressCount = 0;

        sendMessage(sender, "&7");
        sendMessage(sender, "&7Quest Status:");

        for (Quest quest : quests) {
            boolean completed = quest.isCompleted(target);
            QuestState state = quest.getStateForPlayer(target);

            if (completed) {
                completedCount++;
                sendMessage(sender, "&a✓ &f" + quest.getName() + " &7- &aCompleted");
            } else if (state == QuestState.QUEST_ACTIVE || state == QuestState.OBJECTIVE_FOUND ||
                       state == QuestState.TRIGGER_FOUND) {
                inProgressCount++;
                sendMessage(sender, "&e◐ &f" + quest.getName() + " &7- &eIn Progress (" + state + ")");
            } else {
                sendMessage(sender, "&7○ &f" + quest.getName() + " &7- &7Not Started");
            }
        }

        sendMessage(sender, "&7");
        sendMessage(sender, "&7Summary: &a" + completedCount + " completed&7, &e" +
                   inProgressCount + " in progress&7, &f" +
                   (quests.size() - completedCount - inProgressCount) + " available");

        return true;
    }

    /**
     * View or change the log level at runtime.
     * Usage: /quest debug loglevel [DEBUG|INFO|WARN|OFF]
     */
    private boolean handleLogLevel(CommandSender sender, String[] args) {
        if (args.length == 0) {
            String currentLevel = plugin.getConfig().getString("general.logLevel", "INFO");
            sendInfoMessage(sender, "Current log level: " + currentLevel);
            sendInfoMessage(sender, "Usage: /quest debug loglevel <DEBUG|INFO|WARN|OFF>");
            return true;
        }

        String levelStr = args[0].toUpperCase();
        Level level = LogManager.parseLevel(levelStr);

        LogManager.setPluginLogLevel(plugin, level);

        plugin.getConfig().set("general.logLevel", levelStr);
        plugin.saveConfig();

        sendSuccessMessage(sender, "Log level set to: " + levelStr);
        sendInfoMessage(sender, "(Saved to config.yml)");

        return true;
    }

    @Override
    protected List<String> getTabCompletionOptions(CommandSender sender, String[] args) {
        List<String> completions = new ArrayList<>();

        if (args.length == 1) {
            String partial = args[0].toLowerCase();
            for (String cmd : SUB_COMMANDS) {
                if (cmd.startsWith(partial)) {
                    completions.add(cmd);
                }
            }
        } else if (args.length == 2) {
            String subCmd = args[0].toLowerCase();
            String partial = args[1].toLowerCase();

            if (subCmd.equals("player") || subCmd.equals("p") || subCmd.equals("waypoint") || subCmd.equals("wp")) {
                // Complete with online player names
                for (Player player : Bukkit.getOnlinePlayers()) {
                    if (player.getName().toLowerCase().startsWith(partial)) {
                        completions.add(player.getName());
                    }
                }
            } else if (subCmd.equals("loglevel") || subCmd.equals("level")) {
                // Complete with log levels
                String upperPartial = args[1].toUpperCase();
                for (String level : LOG_LEVELS) {
                    if (level.startsWith(upperPartial)) {
                        completions.add(level);
                    }
                }
            } else if (subCmd.equals("seed")) {
                // Delegate to seed subcommand
                return seedSubCommand.getTabCompletions(sender,
                    Arrays.copyOfRange(args, 1, args.length));
            } else if (subCmd.equals("setstate")) {
                // Delegate to setstate subcommand
                return setStateSubCommand.getTabCompletions(sender,
                    Arrays.copyOfRange(args, 1, args.length));
            }
        }

        return completions;
    }

    private boolean executeSetup(CommandSender sender) {
        if (Bukkit.getPluginManager().getPlugin("LuckPerms") == null) {
            sendErrorMessage(sender, "LuckPerms is not installed - cannot apply permission defaults.");
            sendMessage(sender, "&7Install LuckPerms and run this command again.");
            return true;
        }

        sendMessage(sender, "&6=== RVNKQuests Permission Setup ===");
        sendMessage(sender, "&7Applying LuckPerms defaults...");

        String[][] assignments = {
            {"admin",     "rvnkquests.admin",            "true"},
            {"moderator", "rvnkquests.admin.reset",      "true"},
            {"moderator", "rvnkquests.admin.complete",   "true"},
            {"default",   "rvnkquests.list",             "true"},
            {"default",   "rvnkquests.start",            "true"},
            {"default",   "rvnkquests.abandon",          "true"},
            {"default",   "rvnkquests.progress",         "true"},
            {"default",   "rvnkquests.journal",          "true"},
            {"default",   "rvnkquests.leaderboard",      "true"},
            {"default",   "rvnkquests.chain",            "true"},
        };

        org.bukkit.command.ConsoleCommandSender console = Bukkit.getConsoleSender();
        int ok = 0;
        int fail = 0;

        for (String[] row : assignments) {
            String cmd = "lp group " + row[0] + " permission set " + row[1] + " " + row[2];
            try {
                Bukkit.dispatchCommand(console, cmd);
                sendMessage(sender, "&a✓ &7" + row[0] + " &8← &f" + row[1]);
                ok++;
            } catch (Exception e) {
                sendErrorMessage(sender, "Failed: " + cmd + " (" + e.getMessage() + ")");
                fail++;
            }
        }

        sendMessage(sender, "&7Done. &f" + ok + " applied" + (fail > 0 ? "&c, " + fail + " failed" : "") + ".");
        sendMessage(sender, "&8Run &7lp editor&8 to review or adjust group assignments.");
        return true;
    }

    @Override
    public boolean hasPermission(CommandSender sender) {
        return sender.hasPermission("rvnkquests.admin") || sender.isOp();
    }


    /**
     * Worked examples for {@code /quest help debug} (#1981).
     */
    @Override
    public java.util.List<String> getExamples() {
        return java.util.List.of(
                "/quest debug diagnostics",
                "/quest debug list",
                "/quest debug player Shad0melt",
                "/quest debug loglevel DEBUG",
                "  persists to config.yml - set it back to WARNING when you are done",
                "/quest debug preflight tfah_ch1_journey",
                "  reports blockers before anyone plays it; 0 blockers means startable",
                "  off Dev it reports WITHOUT loading chunks and says so - add --force to",
                "  load and release them, which is what verifies a block actually exists",
                "/quest debug preflight tfah_ch1_journey --no-load --force",
                "/quest debug setstate tfah_ch1_journey QUEST_ACTIVE Shad0melt",
                "/quest debug seed minimal",
                "  minimal 10 / standard 100 / stress 1000 / cleanup / status",
                "DEBUG logging plus load is an availability risk - it once queued ~150k lines",
                "and blocked shutdown for 11 minutes.");
    }

    /**
     * Show live party state (#2091).
     *
     * <p>{@code /quest party} is player-only by design, which left staff with no way to inspect a
     * report of "our party is not sharing". This answers the first questions without needing two
     * accounts and a repro: does a party exist, who is in it, are they in the same world, and how
     * far apart are they.</p>
     *
     * <p>Distance is reported from the leader rather than from a checkpoint, because a checkpoint
     * only exists at fire time. It is a proxy: a member 300 blocks from the leader is not
     * necessarily out of range of the next beat, but is very likely to be.</p>
     */
    private boolean executeParty(CommandSender sender, String[] args) {
        org.fourz.RVNKQuests.party.QuestPartyService svc = plugin.getQuestPartyService();
        if (svc == null) {
            sendErrorMessage(sender, "Party service is not initialised.");
            return true;
        }

        sendMessage(sender, "&6=== RVNKQuests Parties ===");
        if (!svc.isEnabled()) {
            sendMessage(sender, "&cParty feature is DISABLED in config - no parties can form.");
            return true;
        }

        // Show the real share range, not just the knobs. Reading the multiplier and forgetting the
        // floor is how a radius-12 trigger gets mis-computed as 60 when it is actually 100.
        sendMessage(sender, "&7Share radius: &fmax(triggerRadius, " + fmt(svc.getMinShareRadius())
                + ") x " + fmt(svc.getShareRadiusMultiplier()));
        sendMessage(sender, "&7  A radius-3 trigger shares at &f" + fmt(svc.effectiveShareRadius(3))
                + "&7; a radius-30 trigger at &f" + fmt(svc.effectiveShareRadius(30)));
        sendMessage(sender, "&7Max size: &f" + svc.getMaxSize()
                + " &7| Invite timeout: &f" + (svc.getInviteTimeoutMillis() / 1000) + "s");

        java.util.Collection<org.fourz.RVNKQuests.party.QuestParty> parties;
        if (args.length > 0) {
            Player target = Bukkit.getPlayerExact(args[0]);
            if (target == null) {
                sendErrorMessage(sender, "Player not online: " + args[0]);
                return true;
            }
            org.fourz.RVNKQuests.party.QuestParty one = svc.getParty(target.getUniqueId());
            if (one == null) {
                sendMessage(sender, "&e" + target.getName() + " is not in a party.");
                return true;
            }
            parties = java.util.List.of(one);
        } else {
            parties = svc.getAllParties();
        }

        if (parties.isEmpty()) {
            sendMessage(sender, "&7No active parties.");
            return true;
        }

        sendMessage(sender, "&7Parties: &f" + parties.size());
        for (org.fourz.RVNKQuests.party.QuestParty party : parties) {
            Player leader = Bukkit.getPlayer(party.getLeader());
            String leaderName = leader != null ? leader.getName() : party.getLeader().toString();
            sendMessage(sender, "&6  " + party.getPartyId().toString().substring(0, 8)
                    + " &7leader &f" + leaderName + " &7(" + party.size() + " members)");

            for (java.util.UUID id : party.getMembers()) {
                Player p = Bukkit.getPlayer(id);
                if (p == null) {
                    // Offline members matter: a party that looks intact may be half-absent, and
                    // an offline member never qualifies regardless of where they logged out.
                    sendMessage(sender, "&8    - " + id + " &8(OFFLINE)");
                    continue;
                }
                StringBuilder line = new StringBuilder("&7    ");
                line.append(party.isLeader(id) ? "&e* " : "&7  ");
                line.append("&f").append(p.getName())
                    .append(" &7").append(p.getWorld().getName())
                    .append(" &8").append((int) p.getLocation().getX()).append(",")
                    .append((int) p.getLocation().getY()).append(",")
                    .append((int) p.getLocation().getZ());

                if (leader != null && !party.isLeader(id)) {
                    if (!p.getWorld().getName().equalsIgnoreCase(leader.getWorld().getName())) {
                        line.append(" &c(different world to leader)");
                    } else {
                        line.append(" &7").append((int) p.getLocation().distance(leader.getLocation()))
                            .append("&8 blocks from leader");
                    }
                }
                sendMessage(sender, line.toString());
            }
        }
        return true;
    }

    /**
     * {@code /quest debug waypoint <player>} (#2264): the tracked quest, the resolved waypoint, its
     * world, distance and style. Read-only, memory only, console-safe.
     */
    private boolean executeWaypoint(CommandSender sender, String[] args) {
        org.fourz.RVNKQuests.waypoint.WaypointService svc = plugin.getWaypointService();
        if (svc == null) {
            sendErrorMessage(sender, "Waypoint service is not running.");
            return true;
        }
        Player target;
        if (args.length > 0) {
            target = Bukkit.getPlayerExact(args[0]);
            if (target == null) {
                sendErrorMessage(sender, "Player not online: " + args[0]);
                return true;
            }
        } else if (sender instanceof Player self) {
            target = self;
        } else {
            sendErrorMessage(sender, "Usage: /quest debug waypoint <player>");
            return true;
        }
        for (String line : svc.describe(target)) {
            sendMessage(sender, line);
        }
        return true;
    }

    /** Trim a trailing .0 so 100.0 reads as 100. */
    private String fmt(double d) {
        return d == Math.floor(d) ? String.valueOf((long) d) : String.valueOf(d);
    }
}
