package org.fourz.RVNKQuests.service.reward;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.fourz.RVNKQuests.data.dto.RewardDTO;
import org.fourz.RVNKQuests.data.dto.RewardType;
import org.fourz.RVNKQuests.region.RegionApi;
import org.fourz.RVNKQuests.service.IRewardService.RewardDeliveryResult;
import org.fourz.RVNKQuests.service.RewardProcessor;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * REGION_FLAG reward (#2703): sets or clears one WorldGuard flag on a region, through RVNKCore's
 * {@code IRegionService}. A world change, so it pairs well with {@code once: server}.
 *
 * <pre>
 * rewards:
 *   open_gate:
 *     type: REGION_FLAG
 *     value: lanternfall_gate        # region id
 *     metadata:
 *       world: world
 *       flag: entry
 *       flag_value: allow            # "clear" removes the flag
 * </pre>
 *
 * <p>The RVNKCore types are touched only inside {@code RegionLookup}, after
 * {@link RegionApi#isPresent()}, so this processor loads on an older RVNKCore. The write runs on the
 * main thread, as WorldGuard requires.</p>
 */
public class RegionFlagRewardProcessor implements RewardProcessor {

    /** Metadata keys. */
    public static final String WORLD = "world";
    public static final String FLAG = "flag";
    public static final String FLAG_VALUE = "flag_value";

    /** The flag_value that clears the flag. */
    public static final String CLEAR = "clear";

    @Override
    public RewardType getType() {
        return RewardType.REGION_FLAG;
    }

    @Override
    public boolean requiresOnlinePlayer() {
        return false;
    }

    @Override
    public boolean isAvailable() {
        return RegionApi.isPresent();
    }

    /** The parsed reward, or why it cannot run. Package-private for tests. */
    record Spec(String region, String world, String flag, String value, String error, String code) {
        boolean ok() {
            return error == null;
        }

        /** The value to write: null clears. */
        String writeValue() {
            return CLEAR.equalsIgnoreCase(value) ? null : value;
        }
    }

    static Spec parse(RewardDTO reward) {
        String region = trim(reward.value());
        Map<String, String> meta = reward.metadata();
        String world = trim(meta.get(WORLD));
        String flag = trim(meta.get(FLAG));
        String value = trim(meta.get(FLAG_VALUE));
        if (region == null) return new Spec(null, world, flag, value, "No region id in the reward value", "EMPTY_REGION");
        if (world == null) return new Spec(region, null, flag, value, "No metadata.world", "NO_WORLD");
        if (flag == null) return new Spec(region, world, null, value, "No metadata.flag", "NO_FLAG");
        if (value == null) {
            return new Spec(region, world, flag, null, "No metadata.flag_value (use 'clear' to remove the flag)",
                    "NO_FLAG_VALUE");
        }
        return new Spec(region.toLowerCase(Locale.ROOT), world, flag, value, null, null);
    }

    @Override
    public CompletableFuture<RewardDeliveryResult> deliver(UUID playerId, RewardDTO reward) {
        Spec spec = parse(reward);
        if (!spec.ok()) {
            return CompletableFuture.completedFuture(RewardDeliveryResult.failure(reward, spec.error(), spec.code()));
        }
        if (!RegionApi.isPresent()) {
            return CompletableFuture.completedFuture(RewardDeliveryResult.failure(reward,
                    "RVNKCore has no region tool (needs 1.5.100-alpha+)", "REGION_API_MISSING"));
        }
        String reason = org.fourz.RVNKQuests.region.RegionLookup.reason();
        if (!reason.isEmpty()) {
            return CompletableFuture.completedFuture(RewardDeliveryResult.failure(reward, reason, "REGION_UNAVAILABLE"));
        }
        CompletableFuture<RewardDeliveryResult> out = new CompletableFuture<>();
        Runnable write = () -> {
            try {
                String err = org.fourz.RVNKQuests.region.RegionLookup.setFlag(
                        spec.world(), spec.region(), spec.flag(), spec.writeValue());
                String what = spec.flag() + (spec.writeValue() == null ? " cleared" : "=" + spec.value());
                out.complete(err == null
                        ? RewardDeliveryResult.success(reward, "Region " + spec.region() + ": " + what,
                                Map.<String, Object>of("region", spec.region(), "world", spec.world(), "flag", spec.flag()))
                        : RewardDeliveryResult.failure(reward, "Region " + spec.region() + ": " + err, "REGION_FLAG_FAILED"));
            } catch (RuntimeException e) {
                out.complete(RewardDeliveryResult.failure(reward, "Region " + spec.region() + ": " + e, "REGION_FLAG_FAILED"));
            }
        };
        if (Bukkit.isPrimaryThread()) {
            write.run();
        } else {
            Plugin plugin = Bukkit.getPluginManager().getPlugin("RVNKQuests");
            if (plugin == null || !plugin.isEnabled()) {
                return CompletableFuture.completedFuture(RewardDeliveryResult.failure(reward,
                        "RVNKQuests is not enabled; cannot schedule the flag write", "REGION_FLAG_FAILED"));
            }
            Bukkit.getScheduler().runTask(plugin, write);
        }
        return out;
    }

    private static String trim(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }
}
