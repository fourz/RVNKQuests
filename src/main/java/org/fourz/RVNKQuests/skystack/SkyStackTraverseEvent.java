package org.fourz.RVNKQuests.skystack;

import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/**
 * RVNKQuests' own copy of an RVNKWorlds sky-stack traversal (#2704).
 *
 * <p>RVNKQuests does not compile against RVNKWorlds. {@link SkyStackBridge} listens to RVNKWorlds'
 * {@code PlayerSkyStackAscendEvent} / {@code PlayerSkyStackDescentEvent} by class name, reads them
 * by reflection, and fires this event, so quest components can use a plain {@code @EventHandler}
 * and register and unregister like every other component.</p>
 *
 * <p>Fired synchronously after RVNKWorlds' event passed its listeners uncancelled (MONITOR), just
 * before RVNKWorlds moves the player. The player is still in {@link #getFromWorld()}.</p>
 */
public class SkyStackTraverseEvent extends Event {

    public enum Direction { ASCEND, DESCEND }

    private static final HandlerList HANDLERS = new HandlerList();

    private final Player player;
    private final String stack;
    private final String fromWorld;
    private final String toWorld;
    private final Direction direction;

    public SkyStackTraverseEvent(Player player, String stack, String fromWorld, String toWorld, Direction direction) {
        this.player = player;
        this.stack = stack;
        this.fromWorld = fromWorld;
        this.toWorld = toWorld;
        this.direction = direction;
    }

    public Player getPlayer() { return player; }

    /** @return the sky-stack group name (RVNKWorlds world group) */
    public String getStack() { return stack; }

    public String getFromWorld() { return fromWorld; }

    /** @return the layer the player is moving to */
    public String getToWorld() { return toWorld; }

    public Direction getDirection() { return direction; }

    @Override
    public HandlerList getHandlers() { return HANDLERS; }

    public static HandlerList getHandlerList() { return HANDLERS; }

    @Override
    public String toString() {
        return "SkyStackTraverseEvent{" + direction + " " + stack + ": " + fromWorld + " -> " + toWorld + "}";
    }
}
