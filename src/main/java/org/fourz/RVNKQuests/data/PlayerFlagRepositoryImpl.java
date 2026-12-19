package org.fourz.RVNKQuests.data;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;

/**
 * SQL store for per-player quest flags (#2702), table {@code quest_player_flags}.
 *
 * <p>Same shape as {@link OnceRewardRepositoryImpl}: a set is one {@code INSERT IGNORE} (MySQL) or
 * {@code INSERT OR IGNORE} (SQLite) against the primary key {@code (player_uuid, quest_id, flag)},
 * and a clear is one {@code DELETE}. No read-then-write.</p>
 */
public class PlayerFlagRepositoryImpl implements IPlayerFlagStore {

    private final OnceRewardRepositoryImpl.ConnectionSource connections;
    private final String table;
    private final boolean mysql;
    private final Executor executor;

    /**
     * @param connections the connection source
     * @param table       the table name, with any configured prefix applied
     * @param mysql       true for MySQL syntax, false for SQLite
     * @param executor    the database executor
     */
    public PlayerFlagRepositoryImpl(OnceRewardRepositoryImpl.ConnectionSource connections, String table,
                                    boolean mysql, Executor executor) {
        this.connections = connections;
        this.table = table;
        this.mysql = mysql;
        this.executor = executor;
    }

    @Override
    public CompletableFuture<Map<String, Set<String>>> loadPlayer(UUID playerId) {
        String sql = "SELECT quest_id, flag FROM " + table + " WHERE player_uuid = ?";
        return CompletableFuture.supplyAsync(() -> {
            Map<String, Set<String>> out = new LinkedHashMap<>();
            try (Connection conn = connections.get();
                 PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, playerId.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.computeIfAbsent(rs.getString("quest_id"), k -> new TreeSet<>()).add(rs.getString("flag"));
                    }
                }
                return out;
            } catch (SQLException e) {
                throw new CompletionException(e);
            }
        }, executor);
    }

    @Override
    public CompletableFuture<Boolean> set(UUID playerId, String questId, String flag) {
        String sql = (mysql ? "INSERT IGNORE INTO " : "INSERT OR IGNORE INTO ") + table
                + " (player_uuid, quest_id, flag, set_at) VALUES (?, ?, ?, ?)";
        return update(sql, playerId, questId, flag, true).thenApply(n -> n == 1);
    }

    @Override
    public CompletableFuture<Boolean> clear(UUID playerId, String questId, String flag) {
        String sql = "DELETE FROM " + table + " WHERE player_uuid = ? AND quest_id = ? AND flag = ?";
        return update(sql, playerId, questId, flag, false).thenApply(n -> n > 0);
    }

    @Override
    public CompletableFuture<Integer> clearQuest(UUID playerId, String questId) {
        String sql = "DELETE FROM " + table + " WHERE player_uuid = ? AND quest_id = ?";
        return update(sql, playerId, questId, null, false);
    }

    private CompletableFuture<Integer> update(String sql, UUID playerId, String questId, String flag,
                                              boolean withTime) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection conn = connections.get();
                 PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, playerId.toString());
                ps.setString(2, questId);
                if (flag != null) ps.setString(3, flag);
                if (withTime) ps.setLong(4, System.currentTimeMillis());
                return ps.executeUpdate();
            } catch (SQLException e) {
                throw new CompletionException(e);
            }
        }, executor);
    }
}
