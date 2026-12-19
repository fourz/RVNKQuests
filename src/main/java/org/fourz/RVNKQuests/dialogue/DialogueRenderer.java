package org.fourz.RVNKQuests.dialogue;

import org.bukkit.ChatColor;
import org.fourz.RVNKQuests.dialogue.DialogueDefinition.Node;
import org.fourz.RVNKQuests.dialogue.DialogueDefinition.Option;
import org.fourz.RVNKQuests.npc.NpcInteractionCoordinator;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns a node into chat lines (#2702): the NPC's lines, then one clickable line per open reply.
 *
 * <pre>
 * Misprint: *squints at a page* I am... no. Wrong line. Again.
 * Misprint: You are here about the lamps?
 *   [1] Yes. Why are the lamps dark?
 *   [2] Never mind.
 *   (You need 4 glowstone dust.)          a locked reply: grey, not clickable, no number
 * </pre>
 *
 * <p>A reply line runs {@code /quest say <id> <step>} and shows {@value #HOVER} on hover. Numbers count
 * the open replies only, so {@code /quest say 2} picks the second line with a number.</p>
 */
public final class DialogueRenderer {

    public static final String HOVER = "Click to say this";

    private DialogueRenderer() {
    }

    /** A reply and whether it is open for the player now. */
    public record OptionState(Option option, boolean open) {
    }

    /**
     * @param npcName the NPC's display name (colours stripped)
     * @param npcKey  the NPC key, used when the name is blank
     * @param node    the node
     * @param states  the node's replies, in order, with their open flag
     * @param step    the session step the click lines carry
     */
    public static List<DialogueLine> render(String npcName, String npcKey, Node node, List<OptionState> states,
                                            int step) {
        List<DialogueLine> out = new ArrayList<>();
        for (String line : node.npcLines()) {
            out.add(DialogueLine.plain(NpcInteractionCoordinator.formatLine(npcName, npcKey, line)));
        }
        int number = 0;
        for (OptionState s : states) {
            Option o = s.option();
            if (s.open()) {
                number++;
                String text = "  " + ChatColor.GOLD + "[" + number + "] " + ChatColor.AQUA
                    + ChatColor.translateAlternateColorCodes('&', o.text());
                out.add(new DialogueLine(text, "/quest say " + o.id() + " " + step, HOVER));
            } else if (o.lockedText() != null) {
                out.add(DialogueLine.plain("  " + ChatColor.DARK_GRAY
                    + ChatColor.stripColor(ChatColor.translateAlternateColorCodes('&', o.lockedText()))));
            }
        }
        return out;
    }

    /** A one-line engine message (refusals), grey. */
    public static DialogueLine status(String message) {
        return DialogueLine.plain(ChatColor.GRAY + message);
    }
}
