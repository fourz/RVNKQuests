package org.fourz.RVNKQuests.service.reward;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;
import org.bukkit.ChatColor;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Text helpers for the ITEM reward {@code displayName} and {@code lore} metadata (#2671).
 *
 * <p>Reward metadata is a {@code Map<String, String>} (and JSON of that map in the database), so
 * a YAML list for {@code lore} is stored as a JSON array string, for example
 * {@code ["One harbour bell, bronze, with clapper.","&7Rings once."]}. {@link #parseLore} turns
 * that back into one line per entry. A plain string that is not a JSON array keeps the old
 * behaviour: one line per comma-separated part, for quests written before #2671.</p>
 */
public final class ItemRewardText {

    /** Reward metadata key for item lore. */
    public static final String LORE_KEY = "lore";

    private ItemRewardText() {
    }

    /**
     * Translate {@code &} colour codes.
     *
     * @param text Raw text, may be null
     * @return Text with section-sign colour codes, or null when the input is null
     */
    public static String colorize(String text) {
        return text == null ? null : ChatColor.translateAlternateColorCodes('&', text);
    }

    /**
     * Encode lore lines (a YAML list) as the JSON array string kept in reward metadata.
     *
     * @param lines Lore lines; each entry is converted with {@link String#valueOf}
     * @return JSON array string
     */
    public static String encodeLore(Collection<?> lines) {
        StringWriter out = new StringWriter();
        try (JsonWriter writer = new JsonWriter(out)) {
            writer.beginArray();
            for (Object line : lines) {
                writer.value(line == null ? "" : String.valueOf(line));
            }
            writer.endArray();
        } catch (IOException e) {
            throw new IllegalStateException("Cannot encode lore", e);
        }
        return out.toString();
    }

    /**
     * Decode a lore value as a strict JSON array of strings.
     *
     * @param raw The stored metadata value
     * @return The lines, or null when {@code raw} is not a JSON array of strings
     */
    public static List<String> decodeLoreList(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (!trimmed.startsWith("[") || !trimmed.endsWith("]")) {
            return null;
        }
        // A strict reader: unquoted text such as "[Ancient]" is not a JSON array, so it stays
        // a plain string.
        try (JsonReader reader = new JsonReader(new StringReader(trimmed))) {
            List<String> lines = new ArrayList<>();
            reader.beginArray();
            while (reader.hasNext()) {
                JsonToken token = reader.peek();
                if (token != JsonToken.STRING && token != JsonToken.NUMBER) {
                    return null;
                }
                lines.add(reader.nextString());
            }
            reader.endArray();
            if (reader.peek() != JsonToken.END_DOCUMENT) {
                return null;
            }
            return lines;
        } catch (IOException | IllegalStateException e) {
            return null;
        }
    }

    /**
     * Lore lines for an item, colour codes translated.
     *
     * <ul>
     *   <li>A JSON array string (from a YAML list): one line per entry.</li>
     *   <li>Any other string: one line per comma-separated part (old quests, before #2671).</li>
     *   <li>Null or blank: no lines.</li>
     * </ul>
     *
     * @param raw The stored {@code lore} metadata value
     * @return Lore lines, never null
     */
    public static List<String> parseLore(String raw) {
        List<String> lines = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return lines;
        }
        List<String> listLines = decodeLoreList(raw);
        if (listLines != null) {
            for (String line : listLines) {
                lines.add(colorize(line));
            }
            return lines;
        }
        for (String line : raw.split(",")) {
            lines.add(colorize(line.trim()));
        }
        return lines;
    }
}
