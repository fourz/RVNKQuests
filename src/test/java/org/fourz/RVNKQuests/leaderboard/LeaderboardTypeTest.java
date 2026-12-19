package org.fourz.RVNKQuests.leaderboard;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@code /quest leaderboard <type>} accepts the short names printed in
 * {@code /quest help leaderboard} as well as the enum names (#2636).
 */
@DisplayName("LeaderboardType.fromString aliases (#2636)")
class LeaderboardTypeTest {

    @Test
    @DisplayName("help-text short names resolve")
    void shortNamesResolve() {
        assertEquals(LeaderboardType.MOST_COMPLETED, LeaderboardType.fromString("quests"));
        assertEquals(LeaderboardType.STREAK_MASTER, LeaderboardType.fromString("streak"));
        assertEquals(LeaderboardType.DAILY_CHAMPION, LeaderboardType.fromString("today"));
        assertEquals(LeaderboardType.WEEKLY_CHAMPION, LeaderboardType.fromString("week"));
        assertEquals(LeaderboardType.FASTEST_COMPLETION, LeaderboardType.fromString("fastest"));
        assertEquals(LeaderboardType.STREAK_MASTER, LeaderboardType.fromString("STREAK"));
    }

    @Test
    @DisplayName("enum names still resolve, unknown returns null")
    void longNamesStillWork() {
        for (LeaderboardType type : LeaderboardType.values()) {
            assertEquals(type, LeaderboardType.fromString(type.name().toLowerCase()));
        }
        assertNull(LeaderboardType.fromString("nope"));
        assertNull(LeaderboardType.fromString(null));
    }
}
