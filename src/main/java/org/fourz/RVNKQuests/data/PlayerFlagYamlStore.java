package org.fourz.RVNKQuests.data;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Per-player quest flags for the YAML storage mode (#2702): {@code player_flags.yml} in the plugin
 * folder, the twin of {@link PlayerFlagRepositoryImpl}.
 *
 * <p>Layout: {@code flags.<uuid>.<quest id>} is a list of flag names. Quest ids may carry a dot, so
 * the quest id is a list-entry key read back with {@code getKeys(false)} on the player section, and
 * a dot in it is escaped to {@code _} (as {@link OnceRewardYamlStore} does).</p>
 *
 * <p>Every operation holds this object's lock across read, decide and write. A failed save
 * completes exceptionally and leaves the file as it was.</p>
 */
public class PlayerFlagYamlStore implements IPlayerFlagStore {

    private final File file;

    /** @param file the YAML file; created on the first write */
    public PlayerFlagYamlStore(File file) {
        this.file = file;
    }

    private static String playerPath(UUID playerId) {
        return "flags." + playerId;
    }

    private static String questPath(UUID playerId, String questId) {
        return playerPath(playerId) + "." + questId.replace('.', '_');
    }

    @Override
    public synchronized CompletableFuture<Map<String, Set<String>>> loadPlayer(UUID playerId) {
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        Map<String, Set<String>> out = new LinkedHashMap<>();
        ConfigurationSection section = yaml.getConfigurationSection(playerPath(playerId));
        if (section != null) {
            for (String quest : section.getKeys(false)) {
                List<String> flags = section.getStringList(quest);
                if (!flags.isEmpty()) out.put(quest, new TreeSet<>(flags));
            }
        }
        return CompletableFuture.completedFuture(out);
    }

    @Override
    public synchronized CompletableFuture<Boolean> set(UUID playerId, String questId, String flag) {
        return write(playerId, questId, flags -> flags.add(flag));
    }

    @Override
    public synchronized CompletableFuture<Boolean> clear(UUID playerId, String questId, String flag) {
        return write(playerId, questId, flags -> flags.remove(flag));
    }

    @Override
    public synchronized CompletableFuture<Integer> clearQuest(UUID playerId, String questId) {
        try {
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
            String p = questPath(playerId, questId);
            int removed = yaml.getStringList(p).size();
            if (yaml.contains(p)) {
                yaml.set(p, null);
                yaml.save(file);
            }
            return CompletableFuture.completedFuture(removed);
        } catch (IOException e) {
            return CompletableFuture.failedFuture(new UncheckedIOException(e));
        }
    }

    private CompletableFuture<Boolean> write(UUID playerId, String questId,
                                             java.util.function.Predicate<Set<String>> change) {
        try {
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
            String p = questPath(playerId, questId);
            Set<String> flags = new TreeSet<>(yaml.getStringList(p));
            boolean changed = change.test(flags);
            if (changed) {
                yaml.set(p, flags.isEmpty() ? null : new ArrayList<>(flags));
                yaml.save(file);
            }
            return CompletableFuture.completedFuture(changed);
        } catch (IOException e) {
            return CompletableFuture.failedFuture(new UncheckedIOException(e));
        }
    }
}
