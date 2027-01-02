package org.fourz.RVNKQuests.schema;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** One reward type as the schema endpoint publishes it (#2887, contract "RewardType"). */
public final class RewardSpec {

    private final String type;
    private final String label;
    private final boolean built;
    private final ComponentSpec.Requirement requirement;
    private final KeySpec value;
    private final boolean amountUsed;
    private final String amountHelp;
    private final List<KeySpec> metadataKeys;
    private final List<String> notes;

    private RewardSpec(String type, String label, boolean built, ComponentSpec.Requirement requirement, KeySpec value,
                       boolean amountUsed, String amountHelp, List<KeySpec> metadataKeys, List<String> notes) {
        this.type = type;
        this.label = label;
        this.built = built;
        this.requirement = requirement;
        this.value = value;
        this.amountUsed = amountUsed;
        this.amountHelp = amountHelp;
        this.metadataKeys = metadataKeys;
        this.notes = notes;
    }

    /**
     * @param value what the {@code value} column holds, or null when the type does not read it
     */
    public static RewardSpec of(String type, String label, KeySpec value) {
        return new RewardSpec(type, label, true, ComponentSpec.Requirement.NONE, value, false, null, List.of(),
            List.of());
    }

    public RewardSpec notBuilt() {
        return new RewardSpec(type, label, false, requirement, value, amountUsed, amountHelp, metadataKeys, notes);
    }

    public RewardSpec requires(ComponentSpec.Requirement r) {
        return new RewardSpec(type, label, built, r, value, amountUsed, amountHelp, metadataKeys, notes);
    }

    public RewardSpec amount(String help) {
        return new RewardSpec(type, label, built, requirement, value, true, help, metadataKeys, notes);
    }

    public RewardSpec metadata(KeySpec... keys) {
        return new RewardSpec(type, label, built, requirement, value, amountUsed, amountHelp, List.of(keys), notes);
    }

    public RewardSpec notes(String... lines) {
        return new RewardSpec(type, label, built, requirement, value, amountUsed, amountHelp, metadataKeys,
            List.of(lines));
    }

    public String type() {
        return type;
    }

    public boolean isBuilt() {
        return built;
    }

    public ComponentSpec.Requirement requirement() {
        return requirement;
    }

    /** The type's own metadata keys, without {@code once}. */
    public List<KeySpec> metadataKeys() {
        return metadataKeys;
    }

    public Map<String, Object> toMap(java.util.function.Predicate<ComponentSpec.Requirement> available,
                                     KeySpec onceKey) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("type", type);
        out.put("label", label);
        out.put("built", built);
        out.put("available", built && available.test(requirement));
        out.put("requires", requirement.toMap());
        if (value == null) {
            out.put("value", null);
        } else {
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("type", value.type());
            v.put("values", value.values());
            v.put("ref", value.ref());
            v.put("help", value.help());
            out.put("value", v);
        }
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("used", amountUsed);
        a.put("help", amountHelp);
        out.put("amount", a);
        List<Map<String, Object>> keys = new ArrayList<>();
        for (KeySpec k : metadataKeys) {
            keys.add(k.toMap());
        }
        keys.add(onceKey.toMap());
        out.put("metadataKeys", keys);
        out.put("notes", notes);
        return out;
    }
}
