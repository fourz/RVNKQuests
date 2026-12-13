package org.fourz.RVNKQuests.command;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** #2591: which argument lists are the admin form {@code /quest prefs <player> guide ...}. */
class QuestPrefsAdminGuideFormTest {

    @Test
    void playerNameThenGuideIsTheAdminForm() {
        assertTrue(QuestPrefsSubCommand.isAdminGuideForm(new String[]{"Shad0melt", "guide", "qa", "off"}));
        assertTrue(QuestPrefsSubCommand.isAdminGuideForm(new String[]{"0f8c2c1e-1b2a-4c3d-8e9f-0a1b2c3d4e5f", "GUIDES"}));
    }

    @Test
    void ownActionsAreNotTheAdminForm() {
        assertFalse(QuestPrefsSubCommand.isAdminGuideForm(new String[]{"guide", "qa", "off"}));
        assertFalse(QuestPrefsSubCommand.isAdminGuideForm(new String[]{"guide", "guide"}));
        assertFalse(QuestPrefsSubCommand.isAdminGuideForm(new String[]{"waypoints", "off"}));
        assertFalse(QuestPrefsSubCommand.isAdminGuideForm(new String[]{"Disable", "guide"}));
    }

    @Test
    void tooShortOrOtherSecondWordIsNot() {
        assertFalse(QuestPrefsSubCommand.isAdminGuideForm(new String[]{}));
        assertFalse(QuestPrefsSubCommand.isAdminGuideForm(new String[]{"Shad0melt"}));
        assertFalse(QuestPrefsSubCommand.isAdminGuideForm(new String[]{"Shad0melt", "waypoints", "off"}));
    }
}
