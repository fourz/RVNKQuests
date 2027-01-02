package org.fourz.RVNKQuests.validate;

import com.google.gson.Gson;
import org.fourz.RVNKQuests.data.dto.QuestDTO;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** The three golden quests of the Quest Maker contract (#2887, comment 8301937290). */
public final class Fixtures {

    public static final String[] IDS = {"find_your_way", "piglin_far_from_home", "tfah_worldforge_ledger"};

    private Fixtures() {
    }

    /** The fixture as the JSON parser reads it: the body of {@code POST /quests/validate}'s quest. */
    public static Map<?, ?> raw(String id) {
        try (InputStream in = Fixtures.class.getResourceAsStream("/quest-maker-fixtures/" + id + ".json")) {
            if (in == null) throw new IllegalStateException("no fixture " + id);
            return new Gson().fromJson(new InputStreamReader(in, StandardCharsets.UTF_8), Map.class);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static QuestDTO quest(String id) {
        return QuestBodyParser.parse(raw(id));
    }
}
