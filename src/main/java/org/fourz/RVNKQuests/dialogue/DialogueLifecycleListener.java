package org.fourz.RVNKQuests.dialogue;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Ends a player's conversation when they quit, die or change world (#2702, design 4.2). Quit also
 * drops the player's cached flags. No movement listener: distance is checked only at
 * {@code /quest say} (decision 4).
 */
public class DialogueLifecycleListener implements Listener {

    private final DialogueService service;

    public DialogueLifecycleListener(DialogueService service) {
        this.service = service;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        service.forget(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent event) {
        service.sessions().close(event.getEntity().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        service.sessions().close(event.getPlayer().getUniqueId());
    }
}
