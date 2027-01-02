package org.fourz.RVNKQuests.schema;

import org.fourz.RVNKQuests.data.dto.ObjectiveType;
import org.fourz.RVNKQuests.data.dto.TriggerType;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A key the engine reads cannot be missing from the schema (#2887 follow-up, #2903).
 *
 * <p>The schema is written by hand beside the component classes, so a key can be read by a class and
 * be absent from its schema entry: {@code death_drop_recovery_message} on PROXIMITY_MOB_SPAWN was.
 * The validate route then calls a working key "unknown". This test reads the source of every
 * component class the registry builds, collects each config key the class (and its superclasses)
 * reads by a string literal, and fails when one is not an allowed key of that type.</p>
 *
 * <p>It reads source text, so it sees a key only when the read uses a literal:
 * {@code get*Config(config, "key"...)}, {@code config.get("key")}, {@code config.containsKey("key")}
 * or {@code config.getOrDefault("key"...)}. A class that reads keys another way needs its own test.</p>
 */
class SchemaEngineKeysTest {

    private static final Path MAIN = Path.of("src/main/java");
    private static final Path REGISTRY = MAIN.resolve("org/fourz/RVNKQuests/schema/QuestSchemaRegistry.java");

    /** One registration: trigger(...) or objective(...), up to the next one. */
    private static final Pattern ENTRY = Pattern.compile(
        "^\\s{8}(trigger|objective)\\((?:ComponentSpec\\.built|actionSpec|skyStackSpec)\\(\"([A-Z_]+)\"",
        Pattern.MULTILINE);
    private static final Pattern NEW = Pattern.compile("->\\s*new\\s+([A-Za-z0-9_.]+)\\(");
    private static final Pattern READ = Pattern.compile(
        "(?:get(?:String|Int|Double|Bool|Boolean|Long|Float)Config\\(\\s*config\\s*,"
            + "|\\bconfig\\.(?:get|containsKey|getOrDefault)\\()\\s*\"([A-Za-z0-9_]+)\"");
    private static final Pattern EXTENDS = Pattern.compile("class\\s+\\w+(?:<[^>]*>)?\\s+extends\\s+(\\w+)");

    /**
     * Reads that are not a key of the type. GenericActionObjective is one class for four types and reads
     * "use" in all of them, but only USE_ITEM acts on it; the class itself warns on "use" for the others.
     */
    private static final Set<String> NOT_A_KEY = Set.of(
        "objective:CRAFT reads 'use'", "objective:MINE reads 'use'", "objective:PLACE reads 'use'");

    @Test
    void everyKeyAComponentClassReadsIsInItsSchemaEntry() throws IOException {
        Map<String, Path> sources = sourceFiles();
        String registry = Files.readString(REGISTRY);
        Map<String, String> classOfEntry = classOfEachEntry(registry);

        List<String> missing = new ArrayList<>();
        int checked = 0;
        for (Map.Entry<String, String> e : classOfEntry.entrySet()) {
            String[] kindAndType = e.getKey().split(":");
            ComponentSpec spec = "trigger".equals(kindAndType[0])
                ? QuestSchemaRegistry.trigger(TriggerType.valueOf(kindAndType[1]))
                : QuestSchemaRegistry.objective(ObjectiveType.valueOf(kindAndType[1]));
            Set<String> allowed = QuestSchemaRegistry.allowedKeys(spec);
            Set<String> read = keysRead(e.getValue(), sources);
            assertTrue(!read.isEmpty(), e.getKey() + ": no config read found in " + e.getValue()
                + " - the scan pattern does not fit this class");
            checked++;
            for (String key : read) {
                if (!allowed.contains(key) && !NOT_A_KEY.contains(e.getKey() + " reads '" + key + "'")) {
                    missing.add(e.getKey() + " reads '" + key + "' (" + e.getValue() + ")");
                }
            }
        }
        assertTrue(checked >= 30, "only " + checked + " built components were found in the registry source");
        assertEquals(List.of(), missing, "keys the engine reads that the schema does not list");
    }

    /** "trigger:TYPE" or "objective:TYPE" to the simple name of the class its builder makes. */
    private static Map<String, String> classOfEachEntry(String registry) {
        Map<String, String> out = new LinkedHashMap<>();
        Matcher m = ENTRY.matcher(registry);
        List<int[]> starts = new ArrayList<>();
        List<String> names = new ArrayList<>();
        List<String> helpers = new ArrayList<>();
        while (m.find()) {
            starts.add(new int[] {m.start(), m.end()});
            names.add(m.group(1) + ":" + m.group(2));
            helpers.add(registry.substring(m.start(), m.end()));
        }
        for (int i = 0; i < starts.size(); i++) {
            String helper = helpers.get(i);
            if (helper.contains("actionSpec")) {
                out.put(names.get(i), "GenericActionObjective");
                continue;
            }
            if (helper.contains("skyStackSpec")) {
                out.put(names.get(i), "GenericSkyStackObjective");
                continue;
            }
            int end = i + 1 < starts.size() ? starts.get(i + 1)[0] : registry.length();
            Matcher n = NEW.matcher(registry.substring(starts.get(i)[1], end));
            assertTrue(n.find(), names.get(i) + ": no 'new <Class>(' in its registration");
            String cls = n.group(1);
            out.put(names.get(i), cls.substring(cls.lastIndexOf('.') + 1));
        }
        return out;
    }

    private static Set<String> keysRead(String className, Map<String, Path> sources) throws IOException {
        Set<String> out = new TreeSet<>();
        String current = className;
        while (current != null) {
            Path file = sources.get(current);
            if (file == null) {
                break;
            }
            String text = Files.readString(file);
            Matcher m = READ.matcher(text);
            while (m.find()) {
                out.add(m.group(1));
            }
            Matcher sup = EXTENDS.matcher(text);
            current = sup.find() ? sup.group(1) : null;
        }
        return out;
    }

    private static Map<String, Path> sourceFiles() throws IOException {
        Map<String, Path> out = new LinkedHashMap<>();
        try (Stream<Path> walk = Files.walk(MAIN.resolve("org/fourz/RVNKQuests"))) {
            walk.filter(p -> p.toString().endsWith(".java"))
                .forEach(p -> out.put(p.getFileName().toString().replace(".java", ""), p));
        }
        return out;
    }
}
