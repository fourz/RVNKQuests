package org.fourz.RVNKQuests.dialogue;

import java.util.List;
import java.util.UUID;

/**
 * One player's open conversation with one NPC (#2702). In memory only.
 *
 * <p>Holds ids, never definition objects, so a {@code /quest reload} cannot leave a session on an
 * old tree: every {@code /quest say} looks the quest and component up again. Mutable fields are
 * touched on the server thread only.</p>
 */
public final class DialogueSession {

    private final UUID playerId;
    private final String questId;
    private final String componentId;
    private final String npcKey;
    private final String npcName;
    private final String world;
    private final double x;
    private final double y;
    private final double z;
    private final long timeoutMillis;
    private final long openedAt;

    private String nodeId;
    private int step;
    private List<String> shown = List.of();
    private long lastActivity;
    private boolean inFlight;

    public DialogueSession(UUID playerId, String questId, String componentId, String npcKey, String npcName,
                           String world, double x, double y, double z, long timeoutMillis, String startNode,
                           long now) {
        this.playerId = playerId;
        this.questId = questId;
        this.componentId = componentId;
        this.npcKey = npcKey;
        this.npcName = npcName;
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
        this.timeoutMillis = timeoutMillis;
        this.openedAt = now;
        this.nodeId = startNode;
        this.step = 1;
        this.lastActivity = now;
    }

    public UUID playerId() { return playerId; }
    public String questId() { return questId; }
    public String componentId() { return componentId; }
    public String npcKey() { return npcKey; }
    public String npcName() { return npcName; }
    public String world() { return world; }
    public double x() { return x; }
    public double y() { return y; }
    public double z() { return z; }
    public long openedAt() { return openedAt; }
    public String nodeId() { return nodeId; }
    public int step() { return step; }
    public List<String> shown() { return shown; }
    public boolean inFlight() { return inFlight; }

    /** True when no say or show happened for longer than the component's timeout. */
    public boolean timedOut(long now) {
        return now - lastActivity > timeoutMillis;
    }

    void touch(long now) {
        this.lastActivity = now;
    }

    void setInFlight(boolean inFlight) {
        this.inFlight = inFlight;
    }

    /** The options shown at this step, in their numbered order. */
    void setShown(List<String> shown) {
        this.shown = List.copyOf(shown);
    }

    /** Moves to the next node: a new step, so lines from older steps no longer count. */
    void advanceTo(String nodeId) {
        this.nodeId = nodeId;
        this.step++;
        this.shown = List.of();
    }
}
