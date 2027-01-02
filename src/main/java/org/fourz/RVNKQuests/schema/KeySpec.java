package org.fourz.RVNKQuests.schema;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One config key of a component, a reward or the quest metadata, as the schema endpoint publishes it
 * (#2887, contract section 1 "KeySpec").
 *
 * <p>Immutable. Build one with {@link #of(String, String)} and the {@code with...} methods; each
 * returns a new instance. No Bukkit type is used, so the registry loads in a plain unit test.</p>
 */
public final class KeySpec {

    /** Value types of the contract. */
    public static final String STRING = "string";
    public static final String TEXT = "text";
    public static final String INT = "int";
    public static final String DOUBLE = "double";
    public static final String BOOL = "bool";
    public static final String ENUM = "enum";
    public static final String LIST = "list";
    public static final String OBJECT = "object";
    public static final String REWARDS = "rewards";

    private final String name;
    private final String type;
    private final boolean required;
    private final Object defaultValue;
    private final Number min;
    private final List<String> values;
    private final String ref;
    private final String group;
    private final boolean ignored;
    private final String help;
    private final String itemType;
    private final List<KeySpec> keys;

    private KeySpec(String name, String type, boolean required, Object defaultValue, Number min,
                    List<String> values, String ref, String group, boolean ignored, String help,
                    String itemType, List<KeySpec> keys) {
        this.name = name;
        this.type = type;
        this.required = required;
        this.defaultValue = defaultValue;
        this.min = min;
        this.values = values;
        this.ref = ref;
        this.group = group;
        this.ignored = ignored;
        this.help = help;
        this.itemType = itemType;
        this.keys = keys;
    }

    public static KeySpec of(String name, String type) {
        return new KeySpec(name, type, false, null, null, null, null, null, false, null, null, null);
    }

    public static KeySpec string(String name) {
        return of(name, STRING);
    }

    public static KeySpec text(String name) {
        return of(name, TEXT);
    }

    public static KeySpec integer(String name) {
        return of(name, INT);
    }

    public static KeySpec number(String name) {
        return of(name, DOUBLE);
    }

    public static KeySpec bool(String name) {
        return of(name, BOOL);
    }

    public static KeySpec enumOf(String name, String... values) {
        return of(name, ENUM).withValues(List.of(values));
    }

    public static KeySpec list(String name, String itemType) {
        return new KeySpec(name, LIST, false, null, null, null, null, null, false, null, itemType, null);
    }

    public static KeySpec object(String name, KeySpec... keys) {
        return new KeySpec(name, OBJECT, false, null, null, null, null, null, false, null, null, List.of(keys));
    }

    public KeySpec required() {
        return new KeySpec(name, type, true, defaultValue, min, values, ref, group, ignored, help, itemType, keys);
    }

    public KeySpec def(Object value) {
        return new KeySpec(name, type, required, value, min, values, ref, group, ignored, help, itemType, keys);
    }

    public KeySpec min(Number value) {
        return new KeySpec(name, type, required, defaultValue, value, values, ref, group, ignored, help, itemType, keys);
    }

    public KeySpec withValues(List<String> list) {
        return new KeySpec(name, type, required, defaultValue, min, List.copyOf(list), ref, group, ignored, help,
            itemType, keys);
    }

    public KeySpec ref(String what) {
        return new KeySpec(name, type, required, defaultValue, min, values, what, group, ignored, help, itemType, keys);
    }

    public KeySpec group(String name2) {
        return new KeySpec(name, type, required, defaultValue, min, values, ref, name2, ignored, help, itemType, keys);
    }

    public KeySpec ignored() {
        return new KeySpec(name, type, required, defaultValue, min, values, ref, group, true, help, itemType, keys);
    }

    public KeySpec help(String text) {
        return new KeySpec(name, type, required, defaultValue, min, values, ref, group, ignored, text, itemType, keys);
    }

    public String name() {
        return name;
    }

    public String type() {
        return type;
    }

    public boolean isRequired() {
        return required;
    }

    public Object defaultValue() {
        return defaultValue;
    }

    public Number min() {
        return min;
    }

    /** Allowed values of an enum key, else null. */
    public List<String> values() {
        return values;
    }

    public String ref() {
        return ref;
    }

    public boolean isIgnored() {
        return ignored;
    }

    public String help() {
        return help;
    }

    /** Nested keys of an object key, else null. */
    public List<KeySpec> keys() {
        return keys;
    }

    /** The JSON shape of the contract. Absent optional fields are null. */
    public Map<String, Object> toMap() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", name);
        out.put("type", type);
        out.put("required", required);
        out.put("default", defaultValue);
        out.put("min", min);
        out.put("values", values);
        out.put("ref", ref);
        out.put("group", group);
        out.put("ignored", ignored);
        out.put("help", help);
        if (itemType != null) {
            out.put("itemType", itemType);
        }
        if (keys != null) {
            List<Map<String, Object>> nested = new ArrayList<>();
            for (KeySpec k : keys) {
                nested.add(k.toMap());
            }
            out.put("keys", nested);
        }
        return out;
    }
}
