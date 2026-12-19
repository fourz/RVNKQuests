package org.fourz.RVNKQuests.dialogue;

/**
 * One chat line of a conversation (#2702), before it becomes a Bungee component.
 *
 * @param text    the line, with section-sign colours already applied
 * @param command the command a click runs, or null for a plain line
 * @param hover   the hover text of a clickable line, or null
 */
public record DialogueLine(String text, String command, String hover) {

    /** A line that is not clickable. */
    public static DialogueLine plain(String text) {
        return new DialogueLine(text, null, null);
    }

    public boolean clickable() {
        return command != null;
    }
}
