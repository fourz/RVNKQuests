package org.fourz.RVNKQuests.waypoint;

import org.bukkit.boss.BarColor;

/**
 * One player's guide bar (#2591): a target set by staff or the chatbot that overrides the quest bar
 * until it is cleared. Immutable and pure, so the titles are tested without a server.
 *
 * <p>The colour is the state (workshop 2026-12-11): blue, go there; yellow, arrived and waiting for
 * the verdict; green, passed. Arriving flips blue to yellow by itself; only a verdict makes it green.</p>
 *
 * @param issue the issue number without {@code #}, or null
 * @param step  the step number, or 0 for none
 * @param steps the number of steps, or 0 for none
 */
public record Guide(GuideMode mode, String label, String issue, String world, double x, double y, double z,
                    int step, int steps, Status status) {

    /** Within this many blocks of the target the bar turns yellow. */
    public static final double ARRIVE_RADIUS = 4.0;

    public enum Status {
        GO(BarColor.BLUE), WAITING(BarColor.YELLOW), PASSED(BarColor.GREEN);

        private final BarColor color;

        Status(BarColor color) {
            this.color = color;
        }

        public BarColor color() {
            return color;
        }
    }

    public Guide with(Status s) {
        return new Guide(mode, label, issue, world, x, y, z, step, steps, s);
    }

    /** True when the target's world is {@code worldName}, ignoring case. */
    public boolean isInWorld(String worldName) {
        return worldName != null && world.equalsIgnoreCase(worldName);
    }

    /** {@code "2/5 "}, {@code "2 "}, or empty. */
    String stepPrefix() {
        if (step <= 0) return "";
        return "§f" + step + (steps > 0 ? "/" + steps : "") + " ";
    }

    private String head() {
        return stepPrefix() + "§e" + label + (issue == null ? "" : " §8#" + issue)
            + (status == Status.PASSED ? " §a✔" : "");
    }

    /** {@code "2/5 <label> #2591 - 12m ↗ ▲6"}. */
    public String title(int meters, String arrow, String heightTag) {
        String s = head() + " §7- §f" + meters + "m §e" + arrow;
        return heightTag == null || heightTag.isEmpty() ? s : s + " §b" + heightTag;
    }

    /** {@code "2/5 <label> #2591 - in <world>"}. */
    public String crossWorldTitle(String worldDisplay) {
        return head() + " §7- in §f" + worldDisplay;
    }
}
