package org.fourz.RVNKQuests.waypoint;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A guide control request (#2591), from {@code /quest guide} or {@code POST /api/quests/guide}. Pure.
 *
 * <pre>
 * &lt;players&gt; set &lt;qa|event|tour&gt; &lt;world&gt; &lt;x&gt; &lt;y&gt; &lt;z&gt; [n/m] [#issue] &lt;label...&gt;
 * &lt;players&gt; pass
 * &lt;players&gt; clear
 * &lt;players&gt;                      (show)
 * </pre>
 * Players are names separated by commas.
 */
public record GuideRequest(List<String> players, Action action, Guide guide, String error) {

    public enum Action { SHOW, SET, PASS, CLEAR }

    public static final String USAGE = "/quest guide <player[,player]> [set <qa|event|tour> <world> <x> <y> <z>"
        + " [n/m] [#issue] <label> | pass | clear]";

    public boolean isError() {
        return error != null;
    }

    static GuideRequest fail(String why) {
        return new GuideRequest(List.of(), null, null, why);
    }

    /** From command arguments. */
    public static GuideRequest parse(String[] args) {
        if (args == null || args.length == 0) return fail("Name the player(s).");
        List<String> players = players(args[0]);
        if (players.isEmpty()) return fail("Name the player(s).");
        if (args.length == 1) return new GuideRequest(players, Action.SHOW, null, null);
        String verb = args[1].toLowerCase(Locale.ROOT);
        switch (verb) {
            case "pass":
                return args.length == 2 ? new GuideRequest(players, Action.PASS, null, null) : fail("pass takes nothing more.");
            case "clear":
            case "off":
                return args.length == 2 ? new GuideRequest(players, Action.CLEAR, null, null) : fail("clear takes nothing more.");
            case "set":
                break;
            default:
                return fail("Unknown action '" + args[1] + "' (set, pass, clear).");
        }
        if (args.length < 8) return fail("set needs <mode> <world> <x> <y> <z> and a label.");
        GuideMode mode = GuideMode.parse(args[2]);
        if (mode == null) return fail("Unknown mode '" + args[2] + "' (qa, event, tour).");
        Double x = num(args[4]), y = num(args[5]), z = num(args[6]);
        if (x == null || y == null || z == null) return fail("x y z must be numbers.");
        int i = 7, step = 0, steps = 0;
        String issue = null;
        if (i < args.length && args[i].matches("\\d+(/\\d+)?")) {
            String[] nm = args[i].split("/");
            step = Integer.parseInt(nm[0]);
            steps = nm.length > 1 ? Integer.parseInt(nm[1]) : 0;
            i++;
        }
        if (i < args.length && args[i].matches("#\\d+")) {
            issue = args[i].substring(1);
            i++;
        }
        String label = String.join(" ", Arrays.copyOfRange(args, i, args.length)).trim();
        return set(players, mode, args[3], x, y, z, step, steps, issue, label);
    }

    /** From the REST body (already parsed JSON). */
    public static GuideRequest fromMap(Map<String, Object> m) {
        if (m == null) return fail("Empty body.");
        List<String> players = new ArrayList<>();
        Object p = m.get("players");
        if (p instanceof List<?> l) {
            for (Object o : l) if (o != null && !o.toString().isBlank()) players.add(o.toString().trim());
        } else if (p != null) {
            players.addAll(players(p.toString()));
        }
        if (players.isEmpty()) return fail("players is required.");
        String action = m.get("action") == null ? "" : m.get("action").toString().toLowerCase(Locale.ROOT);
        switch (action) {
            case "pass":
                return new GuideRequest(players, Action.PASS, null, null);
            case "clear":
                return new GuideRequest(players, Action.CLEAR, null, null);
            case "show":
                return new GuideRequest(players, Action.SHOW, null, null);
            case "set":
                break;
            default:
                return fail("action must be set, pass, clear or show.");
        }
        GuideMode mode = GuideMode.parse(str(m.get("mode")));
        if (mode == null) return fail("mode must be qa, event or tour.");
        Double x = num(str(m.get("x"))), y = num(str(m.get("y"))), z = num(str(m.get("z")));
        if (x == null || y == null || z == null) return fail("x, y and z must be numbers.");
        Double step = m.get("step") == null ? Double.valueOf(0) : num(str(m.get("step")));
        Double steps = m.get("steps") == null ? Double.valueOf(0) : num(str(m.get("steps")));
        if (step == null || steps == null) return fail("step and steps must be numbers.");
        String issue = str(m.get("issue"));
        if (issue != null) issue = issue.replace("#", "").trim();
        if (issue != null && !issue.matches("\\d+")) return fail("issue must be a number.");
        return set(players, mode, str(m.get("world")), x, y, z, step.intValue(), steps.intValue(), issue,
            str(m.get("label")));
    }

    private static GuideRequest set(List<String> players, GuideMode mode, String world, double x, double y, double z,
                                    int step, int steps, String issue, String label) {
        if (world == null || world.isBlank()) return fail("world is required.");
        if (label == null || label.isBlank()) return fail("A label is required.");
        if (label.length() > 48) return fail("The label is " + label.length() + " characters; 48 at most.");
        if (step < 0 || steps < 0 || (steps > 0 && step > steps)) return fail("step n/m must have 0 < n <= m.");
        Guide g = new Guide(mode, label.replace('§', '&'), issue, world, x, y, z, step, steps, Guide.Status.GO);
        return new GuideRequest(players, Action.SET, g, null);
    }

    private static List<String> players(String csv) {
        List<String> out = new ArrayList<>();
        for (String s : csv.split(",")) if (!s.isBlank()) out.add(s.trim());
        return out;
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }

    private static Double num(String s) {
        if (s == null) return null;
        try {
            double d = Double.parseDouble(s.trim());
            return Double.isFinite(d) ? d : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
