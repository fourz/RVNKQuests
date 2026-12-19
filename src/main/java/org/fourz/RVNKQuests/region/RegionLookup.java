package org.fourz.RVNKQuests.region;

import org.bukkit.Bukkit;
import org.fourz.rvnkcore.RVNKCore;
import org.fourz.rvnkcore.service.region.Cuboid;
import org.fourz.rvnkcore.service.region.IRegionService;

import java.util.Locale;
import java.util.Optional;

/**
 * The one place that touches RVNKCore's {@code IRegionService} (#2703). Loaded only after
 * {@link RegionApi#isPresent()}. WorldGuard sits behind the service; RVNKQuests never names it.
 *
 * <p>Main thread only, like the service.</p>
 */
public final class RegionLookup implements RegionSource {

    /** The live source, shared: it holds no state. */
    public static final RegionLookup LIVE = new RegionLookup();

    private RegionLookup() { }

    private static IRegionService service() {
        return RVNKCore.getServiceSafe(IRegionService.class);
    }

    /** @return "" when regions can be read and written, else why not */
    public static String reason() {
        IRegionService svc = service();
        if (svc == null) return "no region service (RVNKCore 1.5.100-alpha+ not enabled)";
        return svc.isAvailable() ? "" : svc.unavailableReason();
    }

    @Override
    public Found find(String world, String id) {
        IRegionService svc = service();
        if (svc == null) return Found.missing("no region service (RVNKCore 1.5.100-alpha+ not enabled)");
        if (!svc.isAvailable()) return Found.missing(svc.unavailableReason());
        if (world == null || id == null) return Found.missing("needs both 'world' and 'region'");
        Optional<IRegionService.RegionInfo> info = svc.info(world, id);
        if (info.isEmpty()) {
            return Found.missing("region '" + id + "' is not defined in '" + world + "'"
                    + (Bukkit.getServer() != null && Bukkit.getWorld(world) == null ? " (world not loaded)" : ""));
        }
        IRegionService.RegionInfo i = info.get();
        String type = i.type() == null ? "" : i.type().toLowerCase(Locale.ROOT);
        if ("global".equals(type)) {
            return Found.missing("region '" + id + "' is the global region; it has no box to enter");
        }
        Cuboid b = i.bounds();
        if (b == null) return Found.missing("region '" + id + "' has no bounds");
        return Found.of(new RegionBox(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ(),
                !"cuboid".equals(type)));
    }

    /**
     * Sets or clears one flag through the service. Main thread only.
     *
     * @param value raw WorldGuard value, or null to clear
     * @return null on success, else the failure message
     */
    public static String setFlag(String world, String id, String flag, String value) {
        IRegionService svc = service();
        if (svc == null) return "no region service (RVNKCore 1.5.100-alpha+ not enabled)";
        if (!svc.isAvailable()) return svc.unavailableReason();
        IRegionService.RegionResult r = svc.setFlag(world, id, flag, value, Bukkit.getConsoleSender());
        return r.ok() ? null : r.message();
    }

    /**
     * Preflight text for one region reference: {@code "ok: ..."}, {@code "blocker: ..."}.
     *
     * @param flag when non-null, the flag must be a registered WorldGuard flag too
     */
    public static String describe(String world, String id, String flag) {
        IRegionService svc = service();
        if (svc == null) return "blocker: no region service (RVNKCore 1.5.100-alpha+ not enabled)";
        if (!svc.isAvailable()) return "blocker: " + svc.unavailableReason();
        Found f = LIVE.find(world, id);
        if (f.box() == null) {
            return "blocker: " + f.problem() + " - /rvnk region define " + id + " " + world + " <x1 y1 z1 x2 y2 z2>";
        }
        if (flag != null && !svc.isFlag(flag)) {
            return "blocker: '" + flag + "' is not a WorldGuard flag";
        }
        return "ok: region " + id + " in " + world + " " + f.box();
    }
}
