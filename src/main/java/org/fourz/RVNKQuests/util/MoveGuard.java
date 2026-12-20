package org.fourz.RVNKQuests.util;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerMoveEvent;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * Cheap filters for {@link PlayerMoveEvent} handlers (#1854).
 *
 * <p>Paper fires a move event for every head turn and every sub-block step, about 20 per second
 * for a player who stands and looks around. A component that re-runs its whole check on each one
 * spends main-thread time on answers that cannot have changed.</p>
 *
 * <ul>
 *   <li>{@link #changedBlock}: for checks that depend only on the player's position (reach,
 *       discover, encounter). Inside one block the answer is the same, so skip.</li>
 *   <li>{@link Throttle}: for checks that also read something that changes while the player stands
 *       still (inventory for collect, a moving NPC for escort and entity proximity). Every block
 *       change runs; within one block at most one run per interval, so a completion still lands
 *       without a step.</li>
 * </ul>
 *
 * <p>Teleports never reach these handlers ({@code PlayerTeleportEvent} has its own handler list),
 * so arrival by portal is unaffected.</p>
 */
public final class MoveGuard {

    /** Default interval for {@link Throttle}: two checks a second while standing still. */
    public static final long DEFAULT_INTERVAL_MS = 500;

    private MoveGuard() {
    }

    /** True when the move crossed into another block (or the destination is unknown). */
    public static boolean changedBlock(PlayerMoveEvent event) {
        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null) return false;
        return from.getBlockX() != to.getBlockX()
            || from.getBlockY() != to.getBlockY()
            || from.getBlockZ() != to.getBlockZ()
            || from.getWorld() != to.getWorld();
    }

    /**
     * Per-component throttle: every block change passes; same-block moves pass at most once per
     * interval per player. Main thread only (move events). Keyed weakly by {@link Player}, so an
     * entry goes away with the player object after logout.
     */
    public static final class Throttle {
        private final long intervalMs;
        private final Map<Player, Long> lastRun = new WeakHashMap<>();

        public Throttle() {
            this(DEFAULT_INTERVAL_MS);
        }

        public Throttle(long intervalMs) {
            this.intervalMs = intervalMs;
        }

        /** True when the handler should run its check for this move. */
        public boolean allow(PlayerMoveEvent event) {
            return allow(event.getPlayer(), changedBlock(event), System.currentTimeMillis());
        }

        /** Testable core of {@link #allow(PlayerMoveEvent)}. */
        boolean allow(Player player, boolean changedBlock, long nowMs) {
            if (changedBlock) {
                lastRun.put(player, nowMs);
                return true;
            }
            Long last = lastRun.get(player);
            if (last != null && nowMs - last < intervalMs) {
                return false;
            }
            lastRun.put(player, nowMs);
            return true;
        }
    }
}
