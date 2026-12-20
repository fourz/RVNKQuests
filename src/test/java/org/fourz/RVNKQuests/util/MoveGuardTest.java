package org.fourz.RVNKQuests.util;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerMoveEvent;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** #1854: move filters for the per-move quest checks. */
class MoveGuardTest {

    private final World world = mock(World.class);
    private final World other = mock(World.class);
    private final Player player = mock(Player.class);

    private PlayerMoveEvent move(Location from, Location to) {
        return new PlayerMoveEvent(player, from, to);
    }

    @Test
    void headTurnAndSubBlockStepAreNotABlockChange() {
        Location from = new Location(world, 10.2, 64, 5.7, 0f, 0f);
        assertFalse(MoveGuard.changedBlock(move(from, new Location(world, 10.2, 64, 5.7, 90f, 10f))));
        assertFalse(MoveGuard.changedBlock(move(from, new Location(world, 10.9, 64.4, 5.1))));
    }

    @Test
    void crossingABlockOrWorldIsAChange() {
        Location from = new Location(world, 10.9, 64, 5.5);
        assertTrue(MoveGuard.changedBlock(move(from, new Location(world, 11.0, 64, 5.5))));
        assertTrue(MoveGuard.changedBlock(move(from, new Location(world, 10.9, 65, 5.5))));
        assertTrue(MoveGuard.changedBlock(move(from, new Location(other, 10.9, 64, 5.5))));
    }

    @Test
    void negativeCoordinatesUseBlockFloor() {
        // -0.5 and -0.1 are both block -1; 0.1 is block 0
        Location from = new Location(world, -0.5, 64, -0.5);
        assertFalse(MoveGuard.changedBlock(move(from, new Location(world, -0.1, 64, -0.9))));
        assertTrue(MoveGuard.changedBlock(move(from, new Location(world, 0.1, 64, -0.5))));
    }

    @Test
    void throttlePassesEveryBlockChangeAndLimitsStandingStill() {
        MoveGuard.Throttle t = new MoveGuard.Throttle(500);
        assertTrue(t.allow(player, false, 1_000), "first same-block move runs");
        assertFalse(t.allow(player, false, 1_100), "second within 500 ms is skipped");
        assertFalse(t.allow(player, false, 1_499));
        assertTrue(t.allow(player, false, 1_500), "runs again after the interval");
        assertTrue(t.allow(player, true, 1_510), "a block change always runs");
        assertFalse(t.allow(player, false, 1_600), "the block change restarts the interval");
    }

    @Test
    void throttleIsPerPlayer() {
        MoveGuard.Throttle t = new MoveGuard.Throttle(500);
        Player second = mock(Player.class);
        assertTrue(t.allow(player, false, 1_000));
        assertTrue(t.allow(second, false, 1_100), "another player's check is not delayed");
        assertFalse(t.allow(player, false, 1_200));
    }

    @Test
    void twentyHeadTurnsASecondRunTwice() {
        MoveGuard.Throttle t = new MoveGuard.Throttle(500);
        int runs = 0;
        for (int tick = 0; tick < 20; tick++) {
            if (t.allow(player, false, 10_000 + tick * 50L)) runs++;
        }
        assertEquals(2, runs);
    }
}
