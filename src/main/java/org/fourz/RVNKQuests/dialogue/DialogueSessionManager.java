package org.fourz.RVNKQuests.dialogue;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Open conversations, one per player at most (#2702).
 *
 * <p>Opening a conversation replaces the player's old one. Sessions end when an end node is shown,
 * an ending reply is chosen, the timeout passes (checked on the next say, and by a sweep every
 * 30 seconds to free memory), the player quits, dies or changes world, or the quest moved on.</p>
 */
public final class DialogueSessionManager {

    private final Map<UUID, DialogueSession> sessions = new ConcurrentHashMap<>();

    /** Opens (or replaces) the player's session. */
    public void open(DialogueSession session) {
        sessions.put(session.playerId(), session);
    }

    /** The player's session, or null. Timeout is not checked here. */
    public DialogueSession get(UUID playerId) {
        return playerId == null ? null : sessions.get(playerId);
    }

    /** Closes whatever session the player has. */
    public void close(UUID playerId) {
        if (playerId != null) sessions.remove(playerId);
    }

    /** Closes the session only if it is still this one (a newer conversation stays). */
    public void close(UUID playerId, DialogueSession session) {
        if (playerId != null && session != null) sessions.remove(playerId, session);
    }

    /** True when the session is still the player's current one. */
    public boolean isCurrent(DialogueSession session) {
        return session != null && sessions.get(session.playerId()) == session;
    }

    /**
     * Removes timed-out sessions that are not mid-choice.
     *
     * @return how many were removed
     */
    public int sweep(long now) {
        int before = sessions.size();
        sessions.entrySet().removeIf(e -> !e.getValue().inFlight() && e.getValue().timedOut(now));
        return before - sessions.size();
    }

    public int size() {
        return sessions.size();
    }
}
