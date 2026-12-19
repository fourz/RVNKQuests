package org.fourz.RVNKQuests.command;

import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * {@code /quest start|abandon <quest> <player>} and {@code /quest chain start <chain> <player>}
 * need {@code rvnkquests.admin.other} when the target is another player (#2633).
 */
@DisplayName("Acting on another player's quests (#2633)")
class OtherPlayerPermissionTest {

    private static Player player(UUID id) {
        Player p = mock(Player.class);
        when(p.getUniqueId()).thenReturn(id);
        when(p.getName()).thenReturn("p-" + id);
        return p;
    }

    @Test
    @DisplayName("console may act on anyone")
    void consoleAllowed() {
        ConsoleCommandSender console = mock(ConsoleCommandSender.class);
        assertTrue(BaseSubCommand.canActOnOtherPlayer(console, player(UUID.randomUUID())));
    }

    @Test
    @DisplayName("a player may act on themselves without the node")
    void selfAllowed() {
        UUID id = UUID.randomUUID();
        Player sender = player(id);
        Player sameTarget = player(id);
        assertTrue(BaseSubCommand.canActOnOtherPlayer(sender, sameTarget));
        verify(sender, never()).hasPermission(anyString());
    }

    @Test
    @DisplayName("a player without the node may not act on another player")
    void otherDeniedWithoutNode() {
        Player sender = player(UUID.randomUUID());
        when(sender.hasPermission(anyString())).thenReturn(false);
        assertFalse(BaseSubCommand.canActOnOtherPlayer(sender, player(UUID.randomUUID())));
    }

    @Test
    @DisplayName("rvnkquests.admin.other or the rvnkquests.admin catch-all allows it")
    void otherAllowedWithNode() {
        Player withOther = player(UUID.randomUUID());
        when(withOther.hasPermission(BaseSubCommand.OTHER_PLAYER_PERMISSION)).thenReturn(true);
        assertTrue(BaseSubCommand.canActOnOtherPlayer(withOther, player(UUID.randomUUID())));

        Player withAdmin = player(UUID.randomUUID());
        when(withAdmin.hasPermission("rvnkquests.admin")).thenReturn(true);
        assertTrue(BaseSubCommand.canActOnOtherPlayer(withAdmin, player(UUID.randomUUID())));
    }
}
