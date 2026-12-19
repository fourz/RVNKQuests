package org.fourz.RVNKQuests.data;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Per-player quest flags (#2702, NPC_DIALOGUE): one row per player + quest + flag name.
 *
 * <p>A flag is present or absent. There are no values: {@code path_choice} holds the one-of-many
 * answer. A set is one insert and a clear is one delete, so a flag written in the same moment as a
 * state advance cannot be lost to a read-copy-write of the progress row (design section 7).</p>
 *
 * <p>Flags of a quest are deleted when that quest's progress is reset, abandoned or repeated
 * (decision 1 of docs/design/npc-dialogue.md section 10).</p>
 */
public interface IPlayerFlagStore {

    /**
     * Every flag of one player, by quest id.
     *
     * @return quest id to flag names; never null. Completes exceptionally when the store cannot be read.
     */
    CompletableFuture<Map<String, Set<String>>> loadPlayer(UUID playerId);

    /**
     * Sets a flag.
     *
     * @return true when this call added it, false when it was already set
     */
    CompletableFuture<Boolean> set(UUID playerId, String questId, String flag);

    /**
     * Clears a flag.
     *
     * @return true when this call removed it, false when it was not set
     */
    CompletableFuture<Boolean> clear(UUID playerId, String questId, String flag);

    /**
     * Clears every flag the player has on one quest.
     *
     * @return how many flags were removed
     */
    CompletableFuture<Integer> clearQuest(UUID playerId, String questId);
}
