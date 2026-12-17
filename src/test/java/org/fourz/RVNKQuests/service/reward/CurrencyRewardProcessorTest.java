package org.fourz.RVNKQuests.service.reward;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import net.milkbowl.vault.economy.EconomyResponse.ResponseType;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.ServicesManager;
import org.fourz.RVNKQuests.data.dto.RewardDTO;
import org.fourz.RVNKQuests.data.dto.RewardType;
import org.fourz.RVNKQuests.service.IRewardService.RewardDeliveryResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@DisplayName("CurrencyRewardProcessor: pays, and says so only when it did (#2672)")
class CurrencyRewardProcessorTest {

    private final UUID playerId = UUID.randomUUID();
    private final OfflinePlayer player = mock(OfflinePlayer.class);
    private final Server server = mock(Server.class);
    private final PluginManager plugins = mock(PluginManager.class);
    private final List<RegisteredServiceProvider<Economy>> registered = new ArrayList<>();
    private final CurrencyRewardProcessor processor = new CurrencyRewardProcessor();
    private Object serverBefore;

    @BeforeEach
    void setUp() throws Exception {
        Field field = serverField();
        serverBefore = field.get(null);
        field.set(null, server);
        ServicesManager services = mock(ServicesManager.class);
        when(server.getPluginManager()).thenReturn(plugins);
        when(server.getServicesManager()).thenReturn(services);
        when(server.getOfflinePlayer(playerId)).thenReturn(player);
        when(plugins.isPluginEnabled("Vault")).thenReturn(true);
        when(services.getRegistrations(Economy.class)).thenAnswer(i -> registered);
    }

    @AfterEach
    void tearDown() throws Exception {
        serverField().set(null, serverBefore);
    }

    private static Field serverField() throws Exception {
        Field field = Bukkit.class.getDeclaredField("server");
        field.setAccessible(true);
        return field;
    }

    private Economy economy(String name, ResponseType type, String error) {
        Economy economy = mock(Economy.class);
        when(economy.getName()).thenReturn(name);
        when(economy.isEnabled()).thenReturn(true);
        when(economy.depositPlayer(any(OfflinePlayer.class), anyDouble()))
            .thenReturn(new EconomyResponse(25, 174, type, error));
        registered.add(new RegisteredServiceProvider<>(
            Economy.class, economy, ServicePriority.Normal, mock(Plugin.class)));
        return economy;
    }

    private RewardDeliveryResult pay(int amount, Map<String, String> metadata) {
        return processor.deliver(playerId,
            new RewardDTO("r", RewardType.CURRENCY, "tokens", amount, "25 Wizbucks", metadata)).join();
    }

    @Test
    void paysWithoutTheEconomyKeyAndRunsNoCommand() {
        Economy tokens = economy("TokenEconomy", ResponseType.SUCCESS, null);
        assertTrue(pay(25, Map.of()).success());
        verify(tokens, times(1)).depositPlayer(player, 25.0);
        verify(server, never()).dispatchCommand(any(), anyString());
    }

    @Test
    void theOldEconomyKeyStillPaysOnce() {
        Economy tokens = economy("TokenEconomy", ResponseType.SUCCESS, null);
        assertTrue(pay(25, Map.of("economy", "Vault")).success());
        verify(tokens, times(1)).depositPlayer(player, 25.0);
    }

    @Test
    void aRefusedPaymentIsAFailureWithTheReason() {
        economy("TokenEconomy", ResponseType.FAILURE, "database is unreachable");
        RewardDeliveryResult result = pay(25, Map.of());
        assertFalse(result.success());
        assertEquals("PAYMENT_FAILED", result.errorCode());
        assertTrue(result.message().contains("database is unreachable"));
    }

    @Test
    void anExceptionIsAFailure() {
        Economy tokens = economy("TokenEconomy", ResponseType.SUCCESS, null);
        when(tokens.depositPlayer(any(OfflinePlayer.class), anyDouble())).thenThrow(new IllegalStateException("x"));
        assertEquals("DELIVERY_ERROR", pay(25, Map.of()).errorCode());
    }

    @Test
    void tokenEconomyIsPaidAlsoWhenAnotherEconomyComesFirst() {
        Economy other = economy("Other", ResponseType.SUCCESS, null);
        Economy tokens = economy("TokenEconomy", ResponseType.SUCCESS, null);
        assertTrue(pay(25, Map.of()).success());
        verify(tokens).depositPlayer(player, 25.0);
        verify(other, never()).depositPlayer(any(OfflinePlayer.class), anyDouble());
    }

    @Test
    void noEconomyOrNoVaultIsAFailure() {
        assertEquals("ECONOMY_UNAVAILABLE", pay(25, Map.of()).errorCode());
        economy("TokenEconomy", ResponseType.SUCCESS, null);
        assertTrue(processor.isAvailable(), "an economy that starts late is found");
        when(plugins.isPluginEnabled("Vault")).thenReturn(false);
        assertFalse(processor.isAvailable());
        assertEquals("ECONOMY_UNAVAILABLE", pay(25, Map.of()).errorCode());
    }
}
