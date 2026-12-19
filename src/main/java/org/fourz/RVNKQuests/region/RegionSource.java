package org.fourz.RVNKQuests.region;

/**
 * Where a region's box comes from (#2703). The live source is {@link RegionLookup}, over RVNKCore's
 * {@code IRegionService}; tests pass a lambda. Holds no RVNKCore type, so a component built on it
 * loads without one.
 */
@FunctionalInterface
public interface RegionSource {

    /**
     * The answer of one lookup: a box, or why there is none.
     *
     * @param box     the region's box, or null
     * @param problem a one-line reason when {@code box} is null, else null
     */
    record Found(RegionBox box, String problem) {
        public static Found of(RegionBox box) {
            return new Found(box, null);
        }

        public static Found missing(String problem) {
            return new Found(null, problem);
        }
    }

    /**
     * Looks a region up. Main thread only (WorldGuard).
     *
     * @param world world name
     * @param id    region id
     * @return the box, or the reason there is none; never null
     */
    Found find(String world, String id);
}
