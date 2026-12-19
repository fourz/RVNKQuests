package org.fourz.RVNKQuests.region;

import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * One region's box, read from a {@link RegionSource} and kept for {@link #TTL_MS} (#2703).
 *
 * <p>A move handler asks for the box on every block step; asking WorldGuard each time would be
 * wasteful, and caching it forever would miss a {@code /rvnk region define} that moves the region
 * while the quest is loaded. A missing region is cached the same way, so a quest that names a region
 * nobody defined costs one lookup per interval, not one per step.</p>
 *
 * <p>Not thread-safe; used from the main thread only, as the source is.</p>
 */
public final class RegionBoundsCache {

    /** How long one lookup is trusted. */
    public static final long TTL_MS = 30_000L;

    private final RegionSource source;
    private final LongSupplier clock;
    private final String world;
    private final String regionId;

    private RegionSource.Found last;
    private long readAt;
    private boolean read;

    public RegionBoundsCache(RegionSource source, LongSupplier clock, String world, String regionId) {
        this.source = Objects.requireNonNull(source, "source");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.world = world;
        this.regionId = regionId;
    }

    /**
     * @return the current lookup; re-read when older than {@link #TTL_MS}
     */
    public RegionSource.Found get() {
        long now = clock.getAsLong();
        if (!read || now - readAt >= TTL_MS) {
            RegionSource.Found found;
            try {
                found = source.find(world, regionId);
            } catch (RuntimeException e) {
                found = RegionSource.Found.missing("region lookup failed: " + e.getClass().getSimpleName());
            }
            last = found == null ? RegionSource.Found.missing("region lookup returned nothing") : found;
            readAt = now;
            read = true;
        }
        return last;
    }

    /** @return the box, or null when the region is missing */
    public RegionBox box() {
        return get().box();
    }

    /** Forgets the last lookup, so the next {@link #get()} reads again. */
    public void invalidate() {
        read = false;
    }
}
