package org.fourz.RVNKQuests.region;

/**
 * Guard for RVNKCore's region tool (#2703), mirroring {@code DungeonApi} and {@code NpcApi}.
 *
 * <p>{@code IRegionService} arrived in RVNKCore 1.5.100-alpha. On an older core, loading a class
 * that names it throws {@link NoClassDefFoundError}. The factory, the reward processor and preflight
 * check this first and skip the region components with a warning instead.</p>
 *
 * <p>WorldGuard itself is never named by RVNKQuests: RVNKCore registers an unavailable service
 * without it, so a present API with no WorldGuard is a runtime state ({@link RegionLookup#reason()}),
 * not a classloading one.</p>
 */
public final class RegionApi {

    private static final String[] CLASSES = {
        "org.fourz.rvnkcore.service.region.IRegionService",
        "org.fourz.rvnkcore.service.region.Cuboid",
    };

    private static volatile Boolean present;

    private RegionApi() { }

    /** True when RVNKCore's region tool can be loaded. Cached after the first call. */
    public static boolean isPresent() {
        Boolean cached = present;
        if (cached != null) return cached;
        boolean found = true;
        ClassLoader loader = RegionApi.class.getClassLoader();
        for (String c : CLASSES) {
            try {
                Class.forName(c, false, loader);
            } catch (Throwable t) {
                found = false;
                break;
            }
        }
        present = found;
        return found;
    }
}
