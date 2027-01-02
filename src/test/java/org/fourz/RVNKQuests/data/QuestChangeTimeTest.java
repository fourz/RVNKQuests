package org.fourz.RVNKQuests.data;

import org.junit.jupiter.api.Test;

import java.sql.Timestamp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** #2904: the stored time of a quest's last change, as the API gives it in lastModified. */
class QuestChangeTimeTest {

    @Test
    void aStoredDateTimeIsReadLikeCreatedAt() {
        assertEquals(Timestamp.valueOf("2026-12-30 18:04:11").toInstant(),
            QuestRepositoryImpl.parseTime("2026-12-30 18:04:11"));
        assertEquals(Timestamp.valueOf("2026-12-30 18:04:11.5").toInstant(),
            QuestRepositoryImpl.parseTime(" 2026-12-30 18:04:11.5 "));
    }

    @Test
    void noValueOrATextThatIsNoDateGivesNull() {
        assertNull(QuestRepositoryImpl.parseTime(null));
        assertNull(QuestRepositoryImpl.parseTime(""));
        assertNull(QuestRepositoryImpl.parseTime("yesterday"));
    }
}
