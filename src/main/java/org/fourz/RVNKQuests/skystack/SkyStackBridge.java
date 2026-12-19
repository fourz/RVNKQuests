package org.fourz.RVNKQuests.skystack;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.server.PluginEnableEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.fourz.rvnkcore.util.log.LogManager;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Locale;

/**
 * Soft bridge from RVNKWorlds' sky-stack events to {@link SkyStackTraverseEvent} (#2704).
 *
 * <p><b>Why reflection.</b> The events live in RVNKWorlds itself, not in RVNKCore, and RVNKQuests
 * does not compile against RVNKWorlds (a paper-api plugin with no published artifact). Adding it as
 * a provided dependency would tie every RVNKQuests build to a local RVNKWorlds install. Instead the
 * bridge loads the two event classes by name through RVNKWorlds' class loader, registers one
 * MONITOR executor for each with {@code PluginManager.registerEvent}, reads the getters by name, and
 * fires RVNKQuests' own event. If RVNKWorlds is absent, or renames a class or getter, the bridge
 * logs one warning and stays inactive; nothing throws.</p>
 *
 * <p>The getters read are {@code getPlayer()}, {@code getGroup().getName()}, {@code getFromWorld()}
 * and {@code getToWorld()}, present on both events since RVNKWorlds 1.6.227.</p>
 */
public final class SkyStackBridge {

    public static final String WORLDS_PLUGIN = "RVNKWorlds";
    static final String ASCEND_EVENT = "org.fourz.RVNKWorlds.event.skystack.PlayerSkyStackAscendEvent";
    static final String DESCENT_EVENT = "org.fourz.RVNKWorlds.event.skystack.PlayerSkyStackDescentEvent";

    /** The listener identity the two executors are registered under. */
    private static final Listener RELAY = new Listener() { };

    private static volatile boolean active;

    private SkyStackBridge() { }

    /** @return true when RVNKWorlds' sky-stack events are relayed */
    public static boolean isActive() {
        return active;
    }

    /**
     * Installs the relay when RVNKWorlds is enabled, and a watcher that re-installs it when RVNKWorlds
     * is enabled again (PlugMan). Never throws.
     */
    public static void install(Plugin quests, LogManager logger) {
        Bukkit.getPluginManager().registerEvents(new Watcher(quests, logger), quests);
        Plugin worlds = Bukkit.getPluginManager().getPlugin(WORLDS_PLUGIN);
        if (worlds == null || !worlds.isEnabled()) {
            active = false;
            logger.info("Sky-stack objectives inactive: RVNKWorlds is not enabled");
            return;
        }
        register(quests, worlds, logger);
    }

    private static void register(Plugin quests, Plugin worlds, LogManager logger) {
        HandlerList.unregisterAll(RELAY);
        try {
            ClassLoader loader = worlds.getClass().getClassLoader();
            Class<? extends Event> ascend = Class.forName(ASCEND_EVENT, true, loader).asSubclass(Event.class);
            Class<? extends Event> descent = Class.forName(DESCENT_EVENT, true, loader).asSubclass(Event.class);
            PluginManager pm = Bukkit.getPluginManager();
            pm.registerEvent(ascend, RELAY, EventPriority.MONITOR,
                    (l, e) -> relay(e, ascend, SkyStackTraverseEvent.Direction.ASCEND, logger), quests, true);
            pm.registerEvent(descent, RELAY, EventPriority.MONITOR,
                    (l, e) -> relay(e, descent, SkyStackTraverseEvent.Direction.DESCEND, logger), quests, true);
            active = true;
            logger.info("Sky-stack objectives active: relaying RVNKWorlds " + worlds.getDescription().getVersion()
                    + " ascend/descent events");
        } catch (ReflectiveOperationException | LinkageError | ClassCastException e) {
            active = false;
            logger.warning("Sky-stack objectives inactive: RVNKWorlds has no sky-stack events (" + e + ")");
        }
    }

    private static void relay(Event e, Class<? extends Event> type, SkyStackTraverseEvent.Direction d, LogManager logger) {
        if (!type.isInstance(e)) return;   // registerEvent also hands us subclasses' events
        try {
            SkyStackTraverseEvent out = translate(e, d);
            if (out != null) Bukkit.getPluginManager().callEvent(out);
        } catch (RuntimeException | ReflectiveOperationException ex) {
            logger.warning("Sky-stack relay failed for " + e.getEventName() + ": " + ex);
        }
    }

    /**
     * Reads one RVNKWorlds sky-stack event by its getters. Package-private for tests.
     *
     * @return the translated event, or null when the player is missing
     */
    static SkyStackTraverseEvent translate(Object event, SkyStackTraverseEvent.Direction d)
            throws ReflectiveOperationException {
        Object player = call(event, "getPlayer");
        if (!(player instanceof Player p)) return null;
        Object group = call(event, "getGroup");
        Object name = group == null ? null : call(group, "getName");
        return new SkyStackTraverseEvent(p, name == null ? null : name.toString(),
                str(call(event, "getFromWorld")), str(call(event, "getToWorld")), d);
    }

    private static Object call(Object target, String getter) throws ReflectiveOperationException {
        Method m = target.getClass().getMethod(getter);
        return m.invoke(target);
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }

    /**
     * Preflight text for a stack reference: {@code "ok: ..."}, {@code "blocker: ..."} or
     * {@code "unverified: ..."} (RVNKWorlds could not be read).
     */
    public static String describe(String stack, String layer) {
        if (stack == null || stack.isBlank()) return "blocker: no 'stack'";
        Plugin worlds = Bukkit.getPluginManager().getPlugin(WORLDS_PLUGIN);
        if (worlds == null || !worlds.isEnabled()) return "blocker: RVNKWorlds is not enabled";
        if (!active) return "blocker: the sky-stack relay is inactive (see the RVNKQuests startup log)";
        try {
            Object wm = call(worlds, "getWorldManager");
            Method getGroup = wm.getClass().getMethod("getGroup", String.class);
            Object group = getGroup.invoke(wm, stack.trim());
            if (group == null) group = getGroup.invoke(wm, stack.trim().toLowerCase(Locale.ROOT));
            if (group == null) return "blocker: '" + stack + "' is not a world group (/world group list)";
            if (!Boolean.TRUE.equals(call(group, "hasSkyStack"))) {
                return "blocker: group '" + stack + "' has no enabled sky stack";
            }
            Object layers = call(group, "getLayers");
            List<?> names = layers instanceof List<?> l ? l : List.of();
            if (layer != null && !layer.isBlank()
                    && names.stream().noneMatch(n -> SkyStackLayers.matches(layer, String.valueOf(n)))) {
                return "blocker: stack '" + stack + "' has no " + SkyStackLayers.describe(layer) + " " + names;
            }
            return "ok: stack " + stack + " " + names + ", " + SkyStackLayers.describe(layer);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return "unverified: could not read RVNKWorlds groups (" + e.getClass().getSimpleName() + ")";
        }
    }

    /** Re-installs the relay when RVNKWorlds is enabled again; drops it when RVNKWorlds goes. */
    static final class Watcher implements Listener {
        private final Plugin quests;
        private final LogManager logger;

        Watcher(Plugin quests, LogManager logger) {
            this.quests = quests;
            this.logger = logger;
        }

        @EventHandler
        public void onEnable(PluginEnableEvent e) {
            if (WORLDS_PLUGIN.equals(e.getPlugin().getName())) register(quests, e.getPlugin(), logger);
        }

        @EventHandler
        public void onDisable(PluginDisableEvent e) {
            if (WORLDS_PLUGIN.equals(e.getPlugin().getName())) {
                HandlerList.unregisterAll(RELAY);
                active = false;
            }
        }
    }
}
