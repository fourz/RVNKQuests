package org.fourz.RVNKQuests.leaderboard;

/**
 * Types of leaderboards available for quest tracking.
 * Each leaderboard type tracks different player achievements and has its own update schedule.
 */
public enum LeaderboardType {
    MOST_COMPLETED(
        "quests",
        "Most Quests Completed",
        "Players ranked by total number of completed quests",
        300 // 5 minutes
    ),
    FASTEST_COMPLETION(
        "fastest",
        "Fastest Completion",
        "Players ranked by average quest completion time",
        300
    ),
    DAILY_CHAMPION(
        "today",
        "Daily Champion",
        "Players ranked by quests completed today",
        60 // 1 minute for active daily tracking
    ),
    WEEKLY_CHAMPION(
        "week",
        "Weekly Champion",
        "Players ranked by quests completed this week",
        300
    ),
    STREAK_MASTER(
        "streak",
        "Streak Master",
        "Players ranked by current consecutive completion streak",
        300
    );

    private final String alias;
    private final String displayName;
    private final String description;
    private final int updateIntervalSeconds;

    LeaderboardType(String alias, String displayName, String description, int updateIntervalSeconds) {
        this.alias = alias;
        this.displayName = displayName;
        this.description = description;
        this.updateIntervalSeconds = updateIntervalSeconds;
    }

    /**
     * Get the short name accepted by {@code /quest leaderboard <type>} as well as the enum name
     * (#2636). For example {@code streak} for {@link #STREAK_MASTER}.
     *
     * @return Short alias, lower case
     */
    public String getAlias() {
        return alias;
    }

    /**
     * Get the human-readable display name for this leaderboard type.
     *
     * @return Display name
     */
    public String getDisplayName() {
        return displayName;
    }

    /**
     * Get the description of what this leaderboard tracks.
     *
     * @return Description
     */
    public String getDescription() {
        return description;
    }

    /**
     * Get the update interval in seconds for this leaderboard type.
     * Daily leaderboards update more frequently (1 minute) while others update every 5 minutes.
     *
     * @return Update interval in seconds
     */
    public int getUpdateIntervalSeconds() {
        return updateIntervalSeconds;
    }

    /**
     * Parse leaderboard type from string, case-insensitive. Accepts the enum name
     * ({@code most_completed}) or the short alias ({@code quests}) (#2636).
     *
     * @param name String name to parse
     * @return LeaderboardType or null if not found
     */
    public static LeaderboardType fromString(String name) {
        if (name == null) {
            return null;
        }
        String trimmed = name.trim();
        for (LeaderboardType type : values()) {
            if (type.name().equalsIgnoreCase(trimmed) || type.alias.equalsIgnoreCase(trimmed)) {
                return type;
            }
        }
        return null;
    }
}
