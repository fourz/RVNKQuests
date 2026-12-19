package org.fourz.RVNKQuests.dialogue;

import org.bukkit.entity.Player;
import org.fourz.RVNKQuests.dialogue.DialogueDefinition.Option;
import org.fourz.RVNKQuests.dialogue.DialogueDefinition.TakeItem;
import org.fourz.RVNKQuests.quest.DataDrivenQuest;
import org.fourz.RVNKQuests.service.PlayerFlagService;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The effects of a chosen reply, in the design's commit order (#2702, design 5.2). Server thread.
 *
 * <ul>
 *   <li><b>No {@code advance_state}:</b> {@link #applyNow}: take, {@code sets_path}, flags, give.</li>
 *   <li><b>With {@code advance_state}:</b> the caller writes {@code sets_path} and runs the advance;
 *       only when it commits does it call {@link #applyAfterCommit}: take, flags, give. A refused
 *       advance takes, sets and gives nothing (the DELIVER rule: check before, take after).</li>
 * </ul>
 *
 * <p><b>No farming.</b> A reply with {@code give} and no {@code advance_state} gives once per player per
 * quest run: the engine marks it with the hidden flag {@link #gaveFlag}, which a quest reset clears.</p>
 */
public final class DialogueEffects {

    /** Flag column width ({@code quest_player_flags.flag VARCHAR(64)}). */
    static final int FLAG_MAX = 64;

    private DialogueEffects() {
    }

    /** The hidden "already given" flag of a reply: {@code ~gave.<component>.<option>}, at most 64 chars. */
    public static String gaveFlag(String componentId, String optionId) {
        String name = PlayerFlagService.HIDDEN_PREFIX + "gave." + componentId + "." + optionId;
        if (name.length() <= FLAG_MAX) return name;
        return PlayerFlagService.HIDDEN_PREFIX + "gave." + Integer.toHexString(componentId.hashCode()) + "." + optionId;
    }

    /**
     * Applies a reply that does not advance the quest.
     *
     * @return null when applied; else the refusal line (currency could not be taken; nothing changed)
     */
    public static String applyNow(Player player, DataDrivenQuest quest, String componentId, Option option,
                                  DialogueRuntime runtime, PlayerFlagService flags, List<String> log) {
        // Currency first: it is the only cost that can still fail here, and nothing has changed yet.
        int currency = option.take().currency();
        if (currency > 0) {
            String problem = runtime.withdraw(player, currency);
            if (problem != null) {
                log.add("currency refused: " + problem);
                return DialogueService.CANNOT_PAY;
            }
            log.add("take " + currency + " currency");
        }
        takeItems(player, quest, option, runtime, log);
        if (option.setsPath() != null) {
            quest.setPathChoice(player, option.setsPath());
            log.add("path " + option.setsPath());
        }
        writeFlags(player.getUniqueId(), quest, option, flags, log);
        if (!option.give().isEmpty()) {
            String mark = gaveFlag(componentId, option.id());
            if (flags.has(player.getUniqueId(), quest.getId(), mark)) {
                log.add("give skipped (already given this run)");
            } else {
                flags.set(player.getUniqueId(), quest.getId(), mark);
                runtime.give(player, quest, componentId, option.id(), option.give());
                log.add("give " + option.give().size());
            }
        }
        return null;
    }

    /** Applies the rest of an advancing reply once its advance committed. */
    public static void applyAfterCommit(Player player, DataDrivenQuest quest, String componentId, Option option,
                                        DialogueRuntime runtime, PlayerFlagService flags, List<String> log) {
        int currency = option.take().currency();
        if (currency > 0) {
            String problem = runtime.withdraw(player, currency);
            if (problem != null) {
                runtime.warn("NPC_DIALOGUE: " + player.getName() + " advanced quest " + quest.getId() + " with reply '"
                    + option.id() + "' but " + currency + " currency could not be taken: " + problem);
                log.add("currency NOT taken: " + problem);
            } else {
                log.add("take " + currency + " currency");
            }
        }
        takeItems(player, quest, option, runtime, log);
        writeFlags(player.getUniqueId(), quest, option, flags, log);
        if (!option.give().isEmpty()) {
            runtime.give(player, quest, componentId, option.id(), option.give());
            log.add("give " + option.give().size());
        }
    }

    private static void takeItems(Player player, DataDrivenQuest quest, Option option, DialogueRuntime runtime,
                                  List<String> log) {
        for (TakeItem item : option.take().items()) {
            int taken = runtime.takeItems(player, item.match(), item.amount());
            if (taken < item.amount()) {
                runtime.warn("NPC_DIALOGUE: " + player.getName() + " chose '" + option.id() + "' in quest "
                    + quest.getId() + " but only " + taken + " of " + item.amount() + " "
                    + item.match().describe() + " were left to take");
            }
            log.add("take " + taken + "x " + item.match().describe());
        }
    }

    private static void writeFlags(UUID playerId, DataDrivenQuest quest, Option option, PlayerFlagService flags,
                                   List<String> log) {
        for (String flag : option.setFlags()) {
            flags.set(playerId, quest.getId(), flag);
            log.add("+flag " + flag);
        }
        for (String flag : option.clearFlags()) {
            flags.clear(playerId, quest.getId(), flag);
            log.add("-flag " + flag);
        }
    }

    /** A new effect log. */
    static List<String> newLog() {
        return new ArrayList<>();
    }
}
