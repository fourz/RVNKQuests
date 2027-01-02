package org.fourz.RVNKQuests.data;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * #2904: the time of a quest's last change, as the API gives it in lastModified. The database gives
 * seconds since 1970 UTC, so the JVM time zone has no effect.
 */
class QuestChangeTimeTest {

    @Test
    void epochSecondsAreReadAsUtc() {
        assertEquals(Instant.parse("2027-01-02T09:43:12Z"), QuestRepositoryImpl.parseEpoch("1798882992"));
        assertEquals(Instant.parse("2027-01-02T09:43:12Z"), QuestRepositoryImpl.parseEpoch(" 1798882992.000000 "));
    }

    @Test
    void noValueZeroOrATextThatIsNoNumberGivesNull() {
        assertNull(QuestRepositoryImpl.parseEpoch(null));
        assertNull(QuestRepositoryImpl.parseEpoch(""));
        assertNull(QuestRepositoryImpl.parseEpoch("0"));
        assertNull(QuestRepositoryImpl.parseEpoch("yesterday"));
    }
}
