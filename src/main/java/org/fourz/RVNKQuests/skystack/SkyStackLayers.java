package org.fourz.RVNKQuests.skystack;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The {@code layer} option of a sky-stack objective (#2704), matched against the world a player
 * arrives in. RVNKWorlds orders a stack by world names (#1620): {@code <name>_sky_<n>} is sky layer
 * {@code n} (0 is just above the ground), the plain overworld is the ground, and
 * {@code <name>_deep_<n>} is deep layer {@code n} under it (#2246).
 *
 * <ul>
 *   <li>a number {@code n} — the arrival world ends in {@code _sky_<n>}</li>
 *   <li>{@code ground} — the arrival world has no {@code _sky_<n>} or {@code _deep_<n>} suffix</li>
 *   <li>{@code deep_<n>} — the arrival world ends in {@code _deep_<n>}</li>
 *   <li>anything else — the exact world name, any case</li>
 * </ul>
 */
public final class SkyStackLayers {

    private static final Pattern SKY = Pattern.compile("^.*_sky_(\\d{1,6})$");
    private static final Pattern DEEP = Pattern.compile("^.*_deep_(\\d{1,6})$");
    private static final Pattern NUMBER = Pattern.compile("^\\d{1,6}$");
    private static final Pattern DEEP_SPEC = Pattern.compile("^deep_?(\\d{1,6})$");

    private SkyStackLayers() { }

    /**
     * @param spec  the layer option, or null for any layer
     * @param world the arrival world
     * @return true when the arrival world is that layer
     */
    public static boolean matches(String spec, String world) {
        if (spec == null || spec.isBlank()) return true;
        if (world == null) return false;
        String s = spec.trim().toLowerCase(Locale.ROOT);
        String w = world.toLowerCase(Locale.ROOT);
        if (NUMBER.matcher(s).matches()) {
            Matcher m = SKY.matcher(w);
            return m.matches() && Integer.parseInt(m.group(1)) == Integer.parseInt(s);
        }
        if ("ground".equals(s)) {
            return !SKY.matcher(w).matches() && !DEEP.matcher(w).matches();
        }
        Matcher d = DEEP_SPEC.matcher(s);
        if (d.matches()) {
            Matcher m = DEEP.matcher(w);
            return m.matches() && Integer.parseInt(m.group(1)) == Integer.parseInt(d.group(1));
        }
        return w.equals(s);
    }

    /** @return a short label for logs and preflight: "any layer", "sky layer 2", "the ground", ... */
    public static String describe(String spec) {
        if (spec == null || spec.isBlank()) return "any layer";
        String s = spec.trim().toLowerCase(Locale.ROOT);
        if (NUMBER.matcher(s).matches()) return "sky layer " + Integer.parseInt(s);
        if ("ground".equals(s)) return "the ground";
        Matcher d = DEEP_SPEC.matcher(s);
        if (d.matches()) return "deep layer " + Integer.parseInt(d.group(1));
        return "world " + spec.trim();
    }
}
