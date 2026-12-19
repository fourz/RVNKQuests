package org.fourz.RVNKQuests.command;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** {@code /quest say} argument forms (#2702) and the progress Path/Flags lines. */
@DisplayName("/quest say arguments (#2702)")
class QuestSayArgsTest {

    @Test
    void forms() {
        var bare = QuestSaySubCommand.parse(new String[0]);
        assertNull(bare.id());
        assertNull(bare.error());

        var typed = QuestSaySubCommand.parse(new String[]{"lamps"});
        assertEquals("lamps", typed.id());
        assertNull(typed.step());

        var clicked = QuestSaySubCommand.parse(new String[]{"lamps", "3"});
        assertEquals("3", clicked.step());

        var as = QuestSaySubCommand.parse(new String[]{"relight", "2", "--as", "wizardofire"});
        assertEquals("relight", as.id());
        assertEquals("2", as.step());
        assertEquals("wizardofire", as.as());

        assertNotNull(QuestSaySubCommand.parse(new String[]{"a", "--as"}).error());
        assertNotNull(QuestSaySubCommand.parse(new String[]{"a", "1", "x"}).error());
    }

    @Test
    void progressLines() {
        assertEquals("&7Path: &f-", ProgressSubCommand.pathLine(null));
        assertEquals("&7Path: &fKEEPER", ProgressSubCommand.pathLine("KEEPER"));
        assertEquals("&7Flags: &f-", ProgressSubCommand.flagsLine(Set.of("~gave.talk.x")));
        assertEquals("&7Flags: &fa, heard_name", ProgressSubCommand.flagsLine(Set.of("heard_name", "a")));
    }
}
