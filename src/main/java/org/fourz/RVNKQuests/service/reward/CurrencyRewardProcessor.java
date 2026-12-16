package org.fourz.RVNKQuests.service.reward;

import org.bukkit.Bukkit;
import org.fourz.RVNKQuests.data.dto.RewardDTO;
import org.fourz.RVNKQuests.data.dto.RewardType;
import org.fourz.RVNKQuests.service.IRewardService.RewardDeliveryResult;
import org.fourz.RVNKQuests.service.IRewardService.RewardValidationResult;
import org.fourz.RVNKQuests.service.RewardProcessor;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Processor for currency rewards. Pays through Vault, normally into TokenEconomy.
 *
 * <h2>Reward Configuration</h2>
 * <ul>
 *   <li>value: currency name, used in messages only (default: "tokens")</li>
 *   <li>amount: amount to pay. RewardDTO raises anything below 1 to 1</li>
 *   <li>metadata.economy: no longer needed. Accepted and ignored, so older quests keep working</li>
 * </ul>
 *
 * <p>The result is the economy's own answer. Until 1.1.89 this ran {@code /tokens add}, which is an
 * alias of {@code /balance}: nothing was paid and the reward was reported as delivered (#2672).</p>
 *
 * @since 1.0
 */
public class CurrencyRewardProcessor implements RewardProcessor {

    private static final String DEFAULT_CURRENCY = "tokens";

    @Override
    public RewardType getType() {
        return RewardType.CURRENCY;
    }

    @Override
    public CompletableFuture<RewardDeliveryResult> deliver(UUID playerId, RewardDTO reward) {
        int amount = reward.amount();
        return CompletableFuture.supplyAsync(() -> {
            if (!isAvailable()) {
                return RewardDeliveryResult.failure(
                    reward, "No economy is registered with Vault", "ECONOMY_UNAVAILABLE");
            }
            String problem;
            try {
                problem = VaultPayments.deposit(playerId, amount);
            } catch (RuntimeException | LinkageError e) {
                return RewardDeliveryResult.failure(
                    reward,
                    "Failed to pay " + amount + " " + currency(reward) + ": " + e.getMessage(),
                    "DELIVERY_ERROR",
                    Map.of("exception", e.getClass().getSimpleName())
                );
            }
            if (problem != null) {
                return RewardDeliveryResult.failure(
                    reward,
                    "Could not pay " + amount + " " + currency(reward) + " to " + playerId + ": " + problem,
                    "PAYMENT_FAILED"
                );
            }
            return RewardDeliveryResult.success(
                reward,
                "Paid " + amount + " " + currency(reward) + " to " + playerId,
                Map.of("amount", amount, "currency", currency(reward))
            );
        });
    }

    @Override
    public CompletableFuture<RewardValidationResult> validate(UUID playerId, RewardDTO reward) {
        return CompletableFuture.supplyAsync(() -> {
            if (reward.type() != RewardType.CURRENCY) {
                return RewardValidationResult.invalid(reward, "Wrong reward type", "Expected CURRENCY");
            }
            if (!isAvailable()) {
                return RewardValidationResult.invalid(
                    reward, "No economy is registered with Vault", "Vault and TokenEconomy required");
            }
            return RewardValidationResult.valid(reward);
        });
    }

    @Override
    public boolean requiresOnlinePlayer() {
        return false; // Currency can be added to offline players
    }

    @Override
    public boolean supportsOfflineQueue() {
        return true;
    }

    @Override
    public int getPriority() {
        return 40; // Medium priority
    }

    /** Asked fresh each time, so an economy that is reloaded or starts late is found. */
    @Override
    public boolean isAvailable() {
        return Bukkit.getPluginManager().isPluginEnabled("Vault") && VaultPayments.isAvailable();
    }

    @Override
    public String getDisplayName() {
        return "Currency";
    }

    @Override
    public String formatReward(RewardDTO reward) {
        String currency = currency(reward);
        return reward.amount() + " " + Character.toUpperCase(currency.charAt(0)) + currency.substring(1);
    }

    private static String currency(RewardDTO reward) {
        String value = reward.value();
        return value == null || value.isBlank() ? DEFAULT_CURRENCY : value;
    }
}
