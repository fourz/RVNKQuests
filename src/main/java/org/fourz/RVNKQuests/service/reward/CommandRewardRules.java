package org.fourz.RVNKQuests.service.reward;

import java.util.Locale;

/**
 * The refusal rule of COMMAND rewards, in one place (#2887): {@link CommandRewardProcessor} applies
 * it when a reward is validated for a player, and the quest check reports it as COMMAND_REFUSED before
 * a save. No Bukkit type is used.
 *
 * <p>The rule is a plain text match, so it also refuses a harmless command that only contains the
 * text (for example "shop " contains "op "). It is kept as it was; only its place changed.</p>
 */
public final class CommandRewardRules {

    private CommandRewardRules() {
    }

    /** True when the engine refuses to run this command as a reward. */
    public static boolean isRefused(String command) {
        if (command == null) return false;
        String cmd = command.toLowerCase(Locale.ROOT);
        return cmd.contains("op ") || cmd.startsWith("op")
            || cmd.contains("deop ") || cmd.startsWith("deop")
            || cmd.contains("stop") || cmd.contains("restart");
    }
}
