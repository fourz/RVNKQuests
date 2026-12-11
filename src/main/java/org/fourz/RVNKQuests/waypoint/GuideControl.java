package org.fourz.RVNKQuests.waypoint;

import org.bukkit.Server;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

/**
 * Applies a {@link GuideRequest} to its named players (#2591). One path for {@code /quest guide} and
 * {@code POST /api/quests/guide}. Main thread. Named players only, and they must be online.
 */
public final class GuideControl {

    private GuideControl() {
    }

    /** One line per player; {@code ok} false when any player was not found or had nothing to act on. */
    public record Outcome(boolean ok, List<String> lines) {
    }

    public static Outcome apply(GuideRequest req, WaypointService svc, Server server) {
        List<String> lines = new ArrayList<>();
        boolean ok = true;
        for (String name : req.players()) {
            Player p = server.getPlayerExact(name);
            if (p == null) {
                lines.add(name + ": not online");
                ok = false;
                continue;
            }
            switch (req.action()) {
                case SET -> {
                    boolean shown = svc.setGuide(p.getUniqueId(), req.guide());
                    lines.add(p.getName() + ": " + req.guide().mode().key() + " guide set"
                        + (shown ? "" : " (they turned " + req.guide().mode().key() + " guides off: nothing shown)"));
                }
                case PASS -> {
                    boolean had = svc.passGuide(p.getUniqueId());
                    lines.add(p.getName() + (had ? ": passed" : ": has no guide"));
                    ok &= had;
                }
                case CLEAR -> lines.add(p.getName() + (svc.clearGuide(p.getUniqueId()) ? ": guide cleared" : ": had no guide"));
                case SHOW -> {
                    Guide g = svc.getGuide(p.getUniqueId());
                    lines.add(p.getName() + ": " + (g == null ? "no guide" : g.mode().key() + " " + g.status()
                        + (g.step() > 0 ? " step " + g.step() + (g.steps() > 0 ? "/" + g.steps() : "") : "")
                        + " \"" + g.label() + "\"" + (svc.isGuideEnabled(p.getUniqueId(), g.mode()) ? "" : " (off for them)")));
                }
            }
        }
        return new Outcome(ok, lines);
    }
}
