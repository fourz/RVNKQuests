package org.fourz.RVNKQuests.service.reward;

import org.bukkit.Bukkit;

import java.util.UUID;

/**
 * Public door to {@link VaultPayments} for code outside this package (#2702: an NPC_DIALOGUE reply
 * that costs currency). Every call checks that Vault is enabled before {@code VaultPayments} loads,
 * so a server without Vault never touches a Vault class.
 */
public final class EconomyAccess {

    private EconomyAccess() {
    }

    /** True when Vault is enabled and an economy is registered with it. */
    public static boolean isAvailable() {
        try {
            return Bukkit.getPluginManager().isPluginEnabled("Vault") && VaultPayments.isAvailable();
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    /** True when the economy says the player has the amount. False with no economy. */
    public static boolean has(UUID playerId, int amount) {
        if (!isAvailable()) return false;
        try {
            return VaultPayments.has(playerId, amount);
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    /**
     * Withdraws the amount.
     *
     * @return null when the money was taken, otherwise the reason
     */
    public static String withdraw(UUID playerId, int amount) {
        if (!isAvailable()) return "No economy is registered with Vault";
        try {
            return VaultPayments.withdraw(playerId, amount);
        } catch (RuntimeException | LinkageError e) {
            return e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }
}
