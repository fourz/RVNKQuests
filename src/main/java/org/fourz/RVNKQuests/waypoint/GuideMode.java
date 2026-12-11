package org.fourz.RVNKQuests.waypoint;

import java.util.Locale;

/**
 * Who a guide bar is for (#2591). Each mode has its own per-player switch, default on:
 * {@code /quest prefs guide <mode> off} and the guide never shows that player a bar of that mode.
 */
public enum GuideMode {
    QA, EVENT, TOUR;

    /** The word in commands and REST: {@code qa}, {@code event}, {@code tour}. */
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** The preference key: {@code guide_qa_enabled}, ... ; absent = on. */
    public String prefKey() {
        return "guide_" + key() + "_enabled";
    }

    /** The mode for a word, ignoring case, or null. */
    public static GuideMode parse(String word) {
        if (word == null) return null;
        for (GuideMode m : values()) if (m.key().equalsIgnoreCase(word.trim())) return m;
        return null;
    }
}
