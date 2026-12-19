package org.fourz.RVNKQuests.service;

import org.fourz.RVNKQuests.data.IPlayerFlagStore;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Per-player quest flags with a small cache in front of the {@link IPlayerFlagStore} (#2702).
 *
 * <p><b>Cache.</b> A player's flags (every quest) load once, on the first dialogue open, and stay
 * until the player quits ({@link #evict}). A write changes the cache at once and the store after,
 * so a node shown right after a choice already sees the new flag. Flags are a handful of short
 * strings per player, so the whole set is held.</p>
 *
 * <p><b>Hidden flags.</b> Names that start with {@value #HIDDEN_PREFIX} are engine records (the
 * "give once" mark of a dialogue option). They are stored and cleared like any flag but
 * {@link #visible} leaves them out.</p>
 */
public class PlayerFlagService {

    /** Engine-owned flags start with this; authors cannot name one (flag names are {@code [a-z0-9_]}). */
    public static final String HIDDEN_PREFIX = "~";

    private final IPlayerFlagStore store;
    private final Consumer<String> warn;

    /** Loaded players: quest id to flags. Only players present here count as loaded. */
    private final Map<UUID, Map<String, Set<String>>> cache = new ConcurrentHashMap<>();
    private final Map<UUID, CompletableFuture<Void>> loading = new ConcurrentHashMap<>();

    public PlayerFlagService(IPlayerFlagStore store, Consumer<String> warn) {
        this.store = store;
        this.warn = warn != null ? warn : msg -> { };
    }

    /**
     * Loads the player's flags if they are not cached yet. Never completes exceptionally: a failed
     * read caches an empty set, so a broken store hides flag-gated replies instead of breaking the
     * conversation. The failure is logged.
     */
    public CompletableFuture<Void> ensureLoaded(UUID playerId) {
        if (playerId == null || cache.containsKey(playerId)) {
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<Void> mine = new CompletableFuture<>();
        CompletableFuture<Void> existing = loading.putIfAbsent(playerId, mine);
        if (existing != null) return existing;

        CompletableFuture<Map<String, Set<String>>> read;
        try {
            read = store.loadPlayer(playerId);
        } catch (RuntimeException e) {
            read = CompletableFuture.failedFuture(e);
        }
        read.whenComplete((flags, ex) -> {
            if (ex != null) {
                warn.accept("Could not load quest flags for " + playerId + ": " + ex.getMessage());
            }
            Map<String, Set<String>> map = new ConcurrentHashMap<>();
            if (flags != null) {
                flags.forEach((q, f) -> map.put(q, concurrentSet(f)));
            }
            cache.putIfAbsent(playerId, map);
            loading.remove(playerId, mine);
            mine.complete(null);
        });
        return mine;
    }

    /** True when the player's flags are in the cache. */
    public boolean isLoaded(UUID playerId) {
        return playerId != null && cache.containsKey(playerId);
    }

    /** True when the flag is set. Reads the cache only; false for a player not loaded. */
    public boolean has(UUID playerId, String questId, String flag) {
        Map<String, Set<String>> quests = playerId == null ? null : cache.get(playerId);
        if (quests == null || questId == null || flag == null) return false;
        Set<String> flags = quests.get(questId);
        return flags != null && flags.contains(flag);
    }

    /** Sets a flag in the cache at once and in the store after. */
    public CompletableFuture<Boolean> set(UUID playerId, String questId, String flag) {
        Map<String, Set<String>> quests = cache.get(playerId);
        if (quests != null) {
            quests.computeIfAbsent(questId, q -> concurrentSet(Set.of())).add(flag);
        }
        return logged(store.set(playerId, questId, flag), "set", playerId, questId, flag);
    }

    /** Clears a flag in the cache at once and in the store after. */
    public CompletableFuture<Boolean> clear(UUID playerId, String questId, String flag) {
        Map<String, Set<String>> quests = cache.get(playerId);
        if (quests != null) {
            Set<String> flags = quests.get(questId);
            if (flags != null) flags.remove(flag);
        }
        return logged(store.clear(playerId, questId, flag), "clear", playerId, questId, flag);
    }

    /** Clears every flag of one quest for the player: reset, abandon and repeat call this. */
    public CompletableFuture<Integer> clearQuest(UUID playerId, String questId) {
        Map<String, Set<String>> quests = cache.get(playerId);
        if (quests != null) quests.remove(questId);
        CompletableFuture<Void> pending = loading.get(playerId);
        if (pending != null) {
            // A load in flight may bring the old flags back; drop them once it lands.
            pending.thenRun(() -> {
                Map<String, Set<String>> loaded = cache.get(playerId);
                if (loaded != null) loaded.remove(questId);
            });
        }
        return store.clearQuest(playerId, questId);
    }

    /**
     * The player's flags on a quest, hidden ones included, from the cache when loaded and from the
     * store otherwise (an offline player, an admin read). Sorted.
     */
    public CompletableFuture<Set<String>> flags(UUID playerId, String questId) {
        Map<String, Set<String>> quests = cache.get(playerId);
        if (quests != null) {
            Set<String> flags = quests.get(questId);
            return CompletableFuture.completedFuture(flags == null ? Set.of() : new TreeSet<>(flags));
        }
        return store.loadPlayer(playerId).thenApply(all -> {
            Set<String> flags = all.get(questId);
            return flags == null ? Set.<String>of() : new TreeSet<>(flags);
        });
    }

    /** Drops the player's cache entry. Call on quit. */
    public void evict(UUID playerId) {
        if (playerId == null) return;
        cache.remove(playerId);
    }

    /** The flags without the hidden engine records, sorted. */
    public static Set<String> visible(Set<String> flags) {
        Set<String> out = new TreeSet<>();
        if (flags == null) return out;
        for (String f : flags) {
            if (f != null && !f.startsWith(HIDDEN_PREFIX)) out.add(f);
        }
        return out;
    }

    private CompletableFuture<Boolean> logged(CompletableFuture<Boolean> write, String op, UUID playerId,
                                              String questId, String flag) {
        return write.whenComplete((ok, ex) -> {
            if (ex != null) {
                warn.accept("Quest flag " + op + " failed for " + playerId + " " + questId + ":" + flag
                    + " - " + ex.getMessage());
            }
        });
    }

    private static Set<String> concurrentSet(Set<String> initial) {
        Set<String> set = Collections.newSetFromMap(new ConcurrentHashMap<>());
        if (initial != null) set.addAll(initial);
        return set;
    }
}
