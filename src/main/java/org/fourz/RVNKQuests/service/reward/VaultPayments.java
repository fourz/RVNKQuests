package org.fourz.RVNKQuests.service.reward;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.util.Collection;
import java.util.UUID;

/**
 * Pays players through the economy registered with Vault (#2672).
 *
 * <p>Every Vault reference lives here, so the class loads only after the caller has confirmed that
 * Vault is enabled.</p>
 */
final class VaultPayments {

    private static final String PREFERRED = "TokenEconomy";

    private VaultPayments() {}

    static boolean isAvailable() {
        return economy() != null;
    }

    /**
     * Deposits the amount. TokenEconomy does this in one database update, so it is safe, and
     * better, away from the main thread.
     *
     * @return null when the money arrived, otherwise the reason why it did not
     */
    static String deposit(UUID playerId, int amount) {
        Economy economy = economy();
        if (economy == null) return "No economy is registered with Vault";
        EconomyResponse response = economy.depositPlayer(Bukkit.getOfflinePlayer(playerId), amount);
        if (response == null) return economy.getName() + " gave no answer";
        if (response.transactionSuccess()) return null;
        return response.errorMessage != null ? response.errorMessage : economy.getName() + " refused the payment";
    }

    /** TokenEconomy, also when another economy registered with a higher priority; else Vault's first choice. */
    private static Economy economy() {
        Collection<RegisteredServiceProvider<Economy>> providers =
            Bukkit.getServicesManager().getRegistrations(Economy.class);
        Economy first = null;
        for (RegisteredServiceProvider<Economy> registration : providers) {
            Economy candidate = registration.getProvider();
            if (candidate == null || !candidate.isEnabled()) continue;
            if (PREFERRED.equalsIgnoreCase(candidate.getName())) return candidate;
            if (first == null) first = candidate;   // registrations come highest priority first
        }
        return first;
    }
}
