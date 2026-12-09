package org.fourz.RVNKQuests.quest;

import org.bukkit.entity.Player;
import org.fourz.RVNKQuests.data.dto.RewardDTO;
import org.fourz.RVNKQuests.data.dto.RewardType;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.LongSupplier;

/**
 * Actionbar feedback for a committed component advance (#2440).
 *
 * <ul>
 *   <li><b>Reach line:</b> {@code ✓ Reached: <label>} when a mid-quest beat commits
 *       ({@code metadata.notify.objective_reach}, default true).</li>
 *   <li><b>Reward line:</b> a short summary of the {@code on_advance} rewards that were delivered,
 *       for example {@code +10 XP, 1 hook} ({@code metadata.notify.advance_rewards}, default true).</li>
 * </ul>
 *
 * <h3>No overwrite</h3>
 * <p>Both lines can come from one advance. The reach line goes out at the commit; the reward line
 * comes a few ticks later, after delivery. A later actionbar replaces an earlier one, so a plain
 * second send would hide the first. Instead each player keeps the last line for one
 * quest/component key for {@link #COMBINE_WINDOW_MILLIS}. A second part for the same key inside
 * that window is sent as one combined line ({@code ✓ Reached: X · +10 XP}), so nothing is hidden
 * whichever part arrives first.</p>
 *
 * <p>Main thread only. The sender applies the player's notification preferences.</p>
 */
public final class AdvanceActionbar {

    /** How long a part waits to be combined with the other part of the same advance. */
    public static final long COMBINE_WINDOW_MILLIS = 3_000L;

    /** The summary used when no delivered reward can be described. */
    public static final String FALLBACK_REWARD = "Reward received";

    /** At most this many reward parts are listed; the rest are counted. */
    static final int MAX_PARTS = 3;

    private static final String REACH_PREFIX = "§a✓ Reached: §f";
    private static final String REWARD_COLOUR = "§6";
    private static final String JOIN = " §8· ";

    private final BiConsumer<Player, String> sender;
    private final LongSupplier clock;
    private final Map<UUID, Pending> recent = new ConcurrentHashMap<>();

    /**
     * @param sender sends one actionbar line to a player (applies the player's prefs)
     * @param clock  milliseconds; {@code System::currentTimeMillis} in production
     */
    public AdvanceActionbar(BiConsumer<Player, String> sender, LongSupplier clock) {
        this.sender = sender;
        this.clock = clock;
    }

    /** Sends (or combines) the reach line for one advance. */
    public void reached(Player player, String key, String label) {
        if (player == null || label == null || label.isBlank()) return;
        send(player, key, reachLine(label), true);
    }

    /** Sends (or combines) the reward summary for one advance. */
    public void rewarded(Player player, String key, String summary) {
        if (player == null || summary == null || summary.isBlank()) return;
        send(player, key, REWARD_COLOUR + summary, false);
    }

    private void send(Player player, String key, String text, boolean reach) {
        long now = clock.getAsLong();
        UUID id = player.getUniqueId();
        Pending p = id == null ? null : recent.get(id);
        if (p == null || !p.key.equals(key) || now - p.at > COMBINE_WINDOW_MILLIS) {
            p = new Pending(key);
        }
        if (reach) p.reach = text;
        else p.reward = text;
        p.at = now;
        if (id != null) {
            recent.put(id, p);
            prune(now);
        }
        sender.accept(player, compose(p.reach, p.reward));
    }

    private void prune(long now) {
        if (recent.size() < 64) return;
        for (Iterator<Pending> it = recent.values().iterator(); it.hasNext(); ) {
            if (now - it.next().at > COMBINE_WINDOW_MILLIS) it.remove();
        }
    }

    // ==================== Pure helpers ====================

    /** {@code §a✓ Reached: §f<label>}. */
    public static String reachLine(String label) {
        return REACH_PREFIX + label;
    }

    /** One line from the two parts; either may be null. */
    static String compose(String reach, String reward) {
        if (reach == null) return reward;
        if (reward == null) return reach;
        return reach + JOIN + reward;
    }

    /**
     * The text after {@code Reached:}: the component's waypoint label, else its description, else a
     * readable form of its id.
     */
    public static String reachLabel(String waypointLabel, String description, String componentId) {
        if (waypointLabel != null && !waypointLabel.isBlank()) return waypointLabel.trim();
        if (description != null && !description.isBlank()) return description.trim();
        return readableId(componentId);
    }

    /** {@code obj_well_head} -> {@code Well head}. Strips a leading {@code obj_}/{@code trig_}/{@code trigger_}. */
    static String readableId(String componentId) {
        if (componentId == null || componentId.isBlank()) return "Objective";
        String s = componentId.trim();
        String lower = s.toLowerCase(Locale.ROOT);
        for (String prefix : new String[]{"objective_", "trigger_", "obj_", "trig_"}) {
            if (lower.startsWith(prefix) && s.length() > prefix.length()) {
                s = s.substring(prefix.length());
                break;
            }
        }
        s = s.replace('_', ' ').replace('-', ' ').trim();
        if (s.isEmpty()) return "Objective";
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /**
     * A short summary of delivered rewards, for example {@code +10 XP, 1 hook}.
     *
     * <ul>
     *   <li>EXPERIENCE: {@code +N XP}. CURRENCY: {@code +N coins}.</li>
     *   <li>Any other type with a description: {@code N <description>}.</li>
     *   <li>ITEM or LORE_ITEM without a description: {@code N <item>}.</li>
     *   <li>Anything else is counted: {@code +N reward(s)}. At most {@value #MAX_PARTS} parts are
     *       named; the rest are counted too.</li>
     *   <li>When no reward can be described: {@value #FALLBACK_REWARD}.</li>
     * </ul>
     *
     * @param delivered the rewards that were delivered; null or empty yields null (send nothing)
     */
    public static String rewardSummary(List<RewardDTO> delivered) {
        if (delivered == null || delivered.isEmpty()) return null;
        List<String> parts = new ArrayList<>();
        int unnamed = 0;
        for (RewardDTO r : delivered) {
            if (r == null) continue;
            String part = describe(r);
            if (part == null) unnamed++;
            else parts.add(part);
        }
        if (parts.isEmpty()) return FALLBACK_REWARD;
        List<String> shown = parts.size() > MAX_PARTS ? new ArrayList<>(parts.subList(0, MAX_PARTS)) : parts;
        int more = parts.size() - shown.size() + unnamed;
        StringBuilder sb = new StringBuilder(String.join(", ", shown));
        if (more > 0) sb.append(", +").append(more).append(more == 1 ? " reward" : " rewards");
        return sb.toString();
    }

    /** One reward's part, or null when it cannot be described. */
    static String describe(RewardDTO r) {
        RewardType type = r.type();
        int amount = Math.max(1, r.amount());
        if (type == RewardType.EXPERIENCE) return "+" + amount + " XP";
        if (type == RewardType.CURRENCY) return "+" + amount + " coins";
        String desc = clean(r.description());
        if (desc != null) return amount + " " + desc;
        String item = clean(r.value());
        if (item != null && type == RewardType.ITEM) {
            return amount + " " + item.toLowerCase(Locale.ROOT).replace('_', ' '); // DIAMOND -> diamond
        }
        if (item != null && type == RewardType.LORE_ITEM) return amount + " " + item; // a lore name as written
        return null;
    }

    /** Colour codes stripped, trimmed, at most 24 characters; null when blank. */
    private static String clean(String text) {
        if (text == null) return null;
        String t = text.replaceAll("(?i)[§&][0-9a-fk-or]", "").trim();
        if (t.isEmpty()) return null;
        int colon = t.indexOf(':');
        if (colon > 0 && t.indexOf(' ') < 0) t = t.substring(colon + 1); // minecraft:diamond -> diamond
        return t.length() > 24 ? t.substring(0, 23).trim() + "…" : t;
    }

    /** The last line sent to one player. */
    private static final class Pending {
        final String key;
        String reach;
        String reward;
        long at;

        Pending(String key) {
            this.key = key;
        }
    }
}
