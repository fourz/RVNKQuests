package org.fourz.RVNKQuests.command;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.fourz.RVNKQuests.RVNKQuests;
import org.fourz.RVNKQuests.data.IQuestRepository;
import org.fourz.RVNKQuests.data.dto.QuestDTO;
import org.fourz.RVNKQuests.quest.DataDrivenQuest;
import org.fourz.RVNKQuests.quest.Quest;
import org.fourz.RVNKQuests.validate.QuestFinding;
import org.fourz.RVNKQuests.validate.QuestFinding.Severity;
import org.fourz.RVNKQuests.validate.QuestValidationService;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * {@code /quest debug preflight <quest> [--no-load] [--force]} — checks every precondition a quest
 * needs before a player can complete it (#1867).
 *
 * <p>Replaces a manual console checklist. Preflighting one chain by hand took roughly a dozen
 * round-trips — world state, dimension key, chunk load, block identity, lore-item page count — and
 * still ended on an unanswered question. That is a checklist, so it belongs in code.</p>
 *
 * <h2>Three outcomes, deliberately</h2>
 *
 * <p>{@link Severity#UNVERIFIED} is not a failure. A component whose chunk cannot be read tells us
 * nothing about whether it is correct, and reporting "not readable" as "broken" condemns healthy
 * content — the same distinction {@code PortalService.verify()} draws (#1859). Only
 * {@link Severity#BLOCKER} means a player would actually be stopped.</p>
 *
 * <h2>What it will and will not load</h2>
 *
 * <p>Chunks are loaded on demand and released afterwards if this command loaded them: cheap,
 * local, and fully reversible.</p>
 *
 * <p>Worlds are <b>not</b> activated. A world's lifecycle (RAW -> IMPORTED -> ACTIVE) belongs to
 * RVNKWorlds and is backed by its own database state; forcing one up from here with
 * {@code Bukkit.createWorld} would load the level while leaving RVNKWorlds' record saying otherwise.
 * An inactive world is reported as a blocker with the exact remedy instead.</p>
 *
 * <p>Since #2887 the checks live in {@link QuestValidationService}, which
 * {@code POST /quests/validate} with {@code preflight: true} calls too. This command reads the flags,
 * asks the service and prints the report.</p>
 *
 * @since 1.1.15
 */
public class QuestPreflightSubCommand extends BaseSubCommand {

    public QuestPreflightSubCommand(RVNKQuests plugin) {
        super(plugin, "preflight", "Check a quest's world/block/reward preconditions",
                "/quest debug preflight <quest> [--no-load] [--force]", "rvnkquests.admin", false);
    }

    @Override
    protected boolean executeSubCommand(CommandSender sender, String[] args) {
        if (!validateArgs(sender, args, 1)) return true;

        String questId = args[0];

        // Loading a chunk is a mutation, however brief. On Dev that is free; on a tier with players
        // in it the operator decided it must be asked for explicitly (#1867).
        // Shared with fire/trace/session (#2093) so one rule governs every tier gate.
        String tier = org.fourz.RVNKQuests.util.ServerTier.resolve();
        boolean devTier = org.fourz.RVNKQuests.util.ServerTier.isDev(tier);
        boolean forced = false;
        boolean suppressed = false;
        for (String arg : args) {
            if (arg.equalsIgnoreCase("--no-load")) suppressed = true;
            if (arg.equalsIgnoreCase("--force")) forced = true;
        }
        boolean allowLoad = !suppressed && (devTier || forced);
        if (!devTier && !forced && !suppressed) {
            // Name the tier. "Not Dev" alone leaves an operator unable to tell a correctly-gated
            // production run from a Dev box whose identity failed to resolve.
            sendMessage(sender, "&7Tier is &e" + (tier == null ? "unknown" : tier)
                + "&7 (not Dev) - reporting readiness without loading chunks."
                + " Add &e--force&7 to load and release them.");
        }

        Optional<Quest> found = plugin.getQuestManager().getQuest(questId);
        if (found.isEmpty()) {
            sendErrorMessage(sender, "No quest registered with id '" + questId + "'.");
            return true;
        }
        if (!(found.get() instanceof DataDrivenQuest quest)) {
            sendErrorMessage(sender, "Quest '" + questId + "' is not data-driven; nothing to preflight.");
            return true;
        }

        // The loaded definition is what players run. Its rewards and journal rows come from the
        // repository; the whole report prints once they land, so it is not spread across ticks.
        QuestDTO definition = quest.getDefinition();
        IQuestRepository repo = plugin.getQuestRepository();
        List<QuestFinding> extra = new ArrayList<>();
        CompletableFuture<QuestDTO> full;
        if (repo == null) {
            extra.add(QuestFinding.warning(QuestFinding.SCOPE_REWARD, null, null, QuestFinding.Code.NOT_CHECKED,
                "repository unavailable - rewards not checked"));
            full = CompletableFuture.completedFuture(definition);
        } else {
            full = repo.findObjectives(questId).thenCombine(repo.findRewards(questId),
                    (objs, rews) -> definition.withObjectives(objs).withRewards(rews))
                .exceptionally(ex -> {
                    extra.add(QuestFinding.warning(QuestFinding.SCOPE_REWARD, null, null,
                        QuestFinding.Code.NOT_CHECKED, "reward lookup failed: " + ex));
                    return definition;
                });
        }
        QuestValidationService service = new QuestValidationService(plugin);
        full.thenCompose(dto -> service.validate(dto, true, allowLoad))
            .whenComplete((report, ex) -> Bukkit.getScheduler().runTask(plugin, () -> {
                if (ex != null) {
                    sendErrorMessage(sender, "Preflight of '" + questId + "' failed: " + ex);
                    return;
                }
                List<QuestFinding> findings = new ArrayList<>(report.findings());
                if (!extra.isEmpty()) {
                    // "no reward is configured" is not true when the rewards could not be read
                    findings.removeIf(f -> QuestFinding.Code.NO_REWARDS.equals(f.code()));
                    findings.addAll(extra);
                }
                report(sender, questId, findings);
            }));
        return true;
    }

    // ── Report ──────────────────────────────────────────────────────────────────

    /** Prints a list of findings in the preflight layout. {@code /quest validate} uses it too. */
    static void print(BaseSubCommand out, CommandSender sender, List<QuestFinding> findings) {
        for (QuestFinding f : findings) {
            out.sendMessage(sender, "  " + colour(f.severity()) + pad(label(f.severity())) + "&7"
                    + pad2(f.subject()) + "&f" + f.message());
        }
    }

    private void report(CommandSender sender, String questId, List<QuestFinding> findings) {
        sendMessage(sender, "&6=== preflight &f" + questId + " &6===");
        print(this, sender, findings);

        int blockers = 0;
        int warnings = 0;
        int unverified = 0;
        for (QuestFinding f : findings) {
            if (f.severity() == Severity.BLOCKER) blockers++;
            else if (f.severity() == Severity.WARNING) warnings++;
            else if (f.severity() == Severity.UNVERIFIED) unverified++;
        }
        String summary = blockers + " blocker" + (blockers == 1 ? "" : "s")
                + ", " + warnings + " warning" + (warnings == 1 ? "" : "s")
                + ", " + unverified + " unverified";
        sendMessage(sender, (blockers > 0 ? "&c" : warnings > 0 ? "&e" : "&a") + summary);

        if (unverified > 0) {
            sendMessage(sender, "&7  unverified = could not be read (chunk unloaded or ungenerated),"
                    + " not known to be broken");
        }
    }

    // ── Helpers ─────────────────────────────────────────────────────────────────

    private static String colour(Severity severity) {
        return switch (severity) {
            case BLOCKER -> "&c";
            case WARNING -> "&e";
            case UNVERIFIED -> "&6";
            case OK -> "&a";
        };
    }

    private static String label(Severity severity) {
        return severity == Severity.BLOCKER ? "BLOCKER" : severity.name().toLowerCase(Locale.ROOT);
    }

    private static String pad(String s) {
        return String.format("%-11s", s);
    }

    private static String pad2(String s) {
        return String.format("%-18s", s.length() > 17 ? s.substring(0, 17) : s);
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length <= 1) {
            String partial = args.length == 1 ? args[0].toLowerCase(Locale.ROOT) : "";
            for (Quest quest : plugin.getQuestManager().getAllQuests()) {
                if (quest.getId().toLowerCase(Locale.ROOT).startsWith(partial)) out.add(quest.getId());
            }
        } else if (args.length == 2) {
            String partial = args[1].toLowerCase(Locale.ROOT);
            if ("--no-load".startsWith(partial)) out.add("--no-load");
            if ("--force".startsWith(partial)) out.add("--force");
        }
        return out;
    }
}
