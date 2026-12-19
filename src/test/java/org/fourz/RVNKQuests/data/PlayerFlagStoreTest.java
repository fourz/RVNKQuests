package org.fourz.RVNKQuests.data;

import org.fourz.RVNKQuests.service.PlayerFlagService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Per-player quest flags (#2702): the SQL table, its YAML twin, and the cache in front of them. */
@DisplayName("player flag store (#2702)")
class PlayerFlagStoreTest {

    private static final String TABLE = "quest_player_flags";
    private final UUID player = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();
    private ExecutorService executor;
    private Connection keepAlive;

    @AfterEach
    void tearDown() throws Exception {
        if (executor != null) executor.shutdownNow();
        if (keepAlive != null) keepAlive.close();
    }

    private IPlayerFlagStore sql() throws Exception {
        String url = "jdbc:h2:mem:flags_" + UUID.randomUUID().toString().replace("-", "") + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
        keepAlive = DriverManager.getConnection(url);
        try (Statement st = keepAlive.createStatement()) {
            st.execute("CREATE TABLE " + TABLE + " (player_uuid VARCHAR(36) NOT NULL, quest_id VARCHAR(100) NOT NULL,"
                + " flag VARCHAR(64) NOT NULL, set_at BIGINT NOT NULL, PRIMARY KEY (player_uuid, quest_id, flag))");
        }
        executor = Executors.newFixedThreadPool(2);
        return new PlayerFlagRepositoryImpl(() -> DriverManager.getConnection(url), TABLE, true, executor);
    }

    private static <T> T get(CompletableFuture<T> f) throws Exception {
        return f.get(5, TimeUnit.SECONDS);
    }

    private void contract(IPlayerFlagStore store) throws Exception {
        assertTrue(get(store.set(player, "qa", "heard_name")), "first set adds");
        assertFalse(get(store.set(player, "qa", "heard_name")), "second set finds it");
        assertTrue(get(store.set(player, "qa", "~gave.talk.trade")));
        assertTrue(get(store.set(player, "prologue", "met")));
        assertTrue(get(store.set(other, "qa", "heard_name")));

        Map<String, Set<String>> all = get(store.loadPlayer(player));
        assertEquals(Set.of("heard_name", "~gave.talk.trade"), all.get("qa"));
        assertEquals(Set.of("met"), all.get("prologue"));

        assertTrue(get(store.clear(player, "qa", "heard_name")));
        assertFalse(get(store.clear(player, "qa", "heard_name")));
        assertEquals(1, get(store.clearQuest(player, "qa")));
        assertNull(get(store.loadPlayer(player)).get("qa"));
        assertEquals(Set.of("met"), get(store.loadPlayer(player)).get("prologue"), "other quests stay");
        assertEquals(Set.of("heard_name"), get(store.loadPlayer(other)).get("qa"), "other players stay");
    }

    @Test
    @DisplayName("SQL store (MySQL syntax): set is insert-ignore, clear and clearQuest delete")
    void sqlContract() throws Exception {
        contract(sql());
    }

    @Test
    @DisplayName("YAML store behaves the same and survives a new instance")
    void yamlContract(@TempDir Path dir) throws Exception {
        PlayerFlagYamlStore store = new PlayerFlagYamlStore(dir.resolve("player_flags.yml").toFile());
        contract(store);
        PlayerFlagYamlStore reread = new PlayerFlagYamlStore(dir.resolve("player_flags.yml").toFile());
        assertEquals(Set.of("met"), get(reread.loadPlayer(player)).get("prologue"));
    }

    @Test
    @DisplayName("cache: loads once, a write shows at once, clearQuest empties the quest, evict drops the player")
    void cache(@TempDir Path dir) throws Exception {
        PlayerFlagYamlStore store = new PlayerFlagYamlStore(dir.resolve("f.yml").toFile());
        get(store.set(player, "qa", "met"));
        List<String> warnings = new ArrayList<>();
        PlayerFlagService flags = new PlayerFlagService(store, warnings::add);

        assertFalse(flags.has(player, "qa", "met"), "not loaded yet");
        get(flags.ensureLoaded(player));
        assertTrue(flags.has(player, "qa", "met"));

        flags.set(player, "qa", "heard_name");
        assertTrue(flags.has(player, "qa", "heard_name"));
        assertEquals(Set.of("heard_name", "met"), get(flags.flags(player, "qa")));

        get(flags.clearQuest(player, "qa"));
        assertFalse(flags.has(player, "qa", "met"));
        assertEquals(Set.of(), get(store.loadPlayer(player)).getOrDefault("qa", Set.of()));

        flags.evict(player);
        assertFalse(flags.isLoaded(player));
        assertTrue(warnings.isEmpty());
    }

    @Test
    @DisplayName("a store that fails to load caches nothing harmful: flags read as absent, one warning")
    void failedLoad() throws Exception {
        IPlayerFlagStore broken = new IPlayerFlagStore() {
            public CompletableFuture<Map<String, Set<String>>> loadPlayer(UUID p) {
                return CompletableFuture.failedFuture(new IllegalStateException("db down"));
            }
            public CompletableFuture<Boolean> set(UUID p, String q, String f) { return CompletableFuture.completedFuture(true); }
            public CompletableFuture<Boolean> clear(UUID p, String q, String f) { return CompletableFuture.completedFuture(true); }
            public CompletableFuture<Integer> clearQuest(UUID p, String q) { return CompletableFuture.completedFuture(0); }
        };
        List<String> warnings = new ArrayList<>();
        PlayerFlagService flags = new PlayerFlagService(broken, warnings::add);
        get(flags.ensureLoaded(player));
        assertTrue(flags.isLoaded(player));
        assertFalse(flags.has(player, "qa", "met"));
        assertEquals(1, warnings.size());
    }

    @Test
    @DisplayName("visible() hides the engine's ~ flags")
    void visible() {
        assertEquals(Set.of("a", "b"), PlayerFlagService.visible(Set.of("b", "~gave.t.o", "a")));
    }
}
