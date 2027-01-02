package org.fourz.RVNKQuests.validate;

import org.fourz.RVNKQuests.data.dto.QuestDTO;
import org.fourz.RVNKQuests.schema.ComponentSpec.Requirement;
import org.fourz.RVNKQuests.validate.QuestFinding.Code;
import org.fourz.RVNKQuests.validate.QuestFinding.Severity;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** #2887: the checks of a quest definition that need no server, on the three contract fixtures. */
class QuestStructureChecksTest {

    private static List<QuestFinding> check(QuestDTO quest) {
        return QuestStructureChecks.check(quest, QuestStructureChecks.NO_SERVER);
    }

    private static List<QuestFinding> withCode(List<QuestFinding> findings, String code) {
        List<QuestFinding> out = new ArrayList<>();
        for (QuestFinding f : findings) {
            if (f.code().equals(code)) out.add(f);
        }
        return out;
    }

    /** A deep copy of a fixture body, changed by the caller, then parsed. */
    @SuppressWarnings("unchecked")
    private static QuestDTO changed(String id, Consumer<Map<String, Object>> change) {
        Map<String, Object> body = (Map<String, Object>) copy(Fixtures.raw(id));
        change.accept(body);
        return QuestBodyParser.parse(body);
    }

    private static Object copy(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            map.forEach((k, v) -> out.put(String.valueOf(k), copy(v)));
            return out;
        }
        if (value instanceof List<?> list) {
            List<Object> out = new ArrayList<>();
            list.forEach(v -> out.add(copy(v)));
            return out;
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Map<String, Object> parent, String key) {
        return (Map<String, Object>) parent.get(key);
    }

    @Test
    void theThreeFixturesHaveNoBlockerAndNoUnknownKey() {
        for (String id : Fixtures.IDS) {
            List<QuestFinding> findings = check(Fixtures.quest(id));
            assertTrue(QuestStructureChecks.isValid(findings), id + ": " + findings);
            assertTrue(withCode(findings, Code.UNKNOWN_KEY).isEmpty(), id + ": " + findings);
        }
    }

    @Test
    void aLegacyExperienceRewardWithTheSameNumberTwiceWarnsOnly() {
        List<QuestFinding> bad = withCode(check(Fixtures.quest("piglin_far_from_home")), Code.REWARD_BAD);
        assertEquals(1, bad.size());
        assertEquals(Severity.WARNING, bad.get(0).severity());
        assertEquals("piglin_xp", bad.get(0).component());
    }

    @Test
    @SuppressWarnings("unchecked")
    void anExperienceRewardWithANumberInValueOnlyIsABlocker() {
        QuestDTO quest = changed("piglin_far_from_home", body -> {
            for (Map<String, Object> reward : (List<Map<String, Object>>) body.get("rewards")) {
                if ("EXPERIENCE".equals(reward.get("type"))) reward.put("amount", 1.0);
            }
        });
        List<QuestFinding> bad = withCode(check(quest), Code.REWARD_BAD);
        assertEquals(1, bad.size());
        assertEquals(Severity.BLOCKER, bad.get(0).severity());
    }

    @Test
    void aComponentInNoStateIsOneBlockerWithItsId() {
        QuestDTO quest = changed("find_your_way", body ->
            map(map(body, "metadata"), "components").put("orphan",
                new LinkedHashMap<>(Map.of("objective_type", "KILL", "target", "ZOMBIE"))));
        List<QuestFinding> found = withCode(check(quest), Code.COMPONENT_IN_NO_STATE);
        assertEquals(1, found.size());
        assertEquals("orphan", found.get(0).component());
        assertEquals(Severity.BLOCKER, found.get(0).severity());
    }

    @Test
    @SuppressWarnings("unchecked")
    void aMissingNpcKeyIsOneBlockerOnTheKey() {
        String[] componentId = new String[1];
        QuestDTO quest = changed("find_your_way", body -> {
            Map<String, Object> components = map(map(body, "metadata"), "components");
            for (Map.Entry<String, Object> e : components.entrySet()) {
                Map<String, Object> config = (Map<String, Object>) e.getValue();
                if (config.containsKey("npc_key")) {
                    config.remove("npc_key");
                    componentId[0] = e.getKey();
                    return;
                }
            }
        });
        List<QuestFinding> found = withCode(check(quest), Code.MISSING_KEY);
        assertEquals(1, found.size(), found.toString());
        assertEquals(componentId[0], found.get(0).component());
        assertEquals("npc_key", found.get(0).key());
        assertFalse(QuestStructureChecks.isValid(check(quest)));
    }

    @Test
    void anUnknownKeyWarnsAndAnUnknownTypeBlocks() {
        QuestDTO quest = changed("find_your_way", body -> {
            Map<String, Object> components = map(map(body, "metadata"), "components");
            map(components, components.keySet().iterator().next()).put("radios", 5.0);
            components.put("ghost", new LinkedHashMap<>(Map.of("type", "NOT_A_TYPE")));
            ((List<Object>) map(map(body, "metadata"), "state_mapping").get("NOT_STARTED")).add("ghost");
        });
        List<QuestFinding> findings = check(quest);
        List<QuestFinding> unknownKey = withCode(findings, Code.UNKNOWN_KEY);
        assertEquals(1, unknownKey.size());
        assertEquals("radios", unknownKey.get(0).key());
        assertEquals(Severity.WARNING, unknownKey.get(0).severity());
        assertTrue(unknownKey.get(0).message().contains("ignores unknown config key 'radios'"));
        List<QuestFinding> unknownType = withCode(findings, Code.UNKNOWN_TYPE);
        assertEquals(1, unknownType.size());
        assertEquals("ghost", unknownType.get(0).component());
    }

    @Test
    void aTypeWhoseProviderIsAbsentIsNotAvailable() {
        List<QuestFinding> findings = QuestStructureChecks.check(Fixtures.quest("find_your_way"),
            new QuestStructureChecks.Lookups() {
                @Override
                public boolean questExists(String questId) {
                    return true;
                }

                @Override
                public boolean available(Requirement requirement) {
                    return requirement != Requirement.NPC;
                }
            });
        assertFalse(withCode(findings, Code.TYPE_NOT_AVAILABLE).isEmpty());
        assertFalse(QuestStructureChecks.isValid(findings));
    }

    @Test
    void aMissingStateListedComponentAndAnEndlessQuestAreReported() {
        QuestDTO quest = changed("find_your_way", body -> {
            Map<String, Object> metadata = map(body, "metadata");
            ((List<Object>) map(metadata, "state_mapping").get("NOT_STARTED")).add("nobody");
            for (Object config : map(metadata, "components").values()) {
                @SuppressWarnings("unchecked")
                Map<String, Object> c = (Map<String, Object>) config;
                if ("COMPLETED".equals(c.get("advance_state"))) c.put("advance_state", "QUEST_ACTIVE");
            }
        });
        List<QuestFinding> findings = check(quest);
        assertEquals(1, withCode(findings, Code.STATE_LISTS_UNKNOWN_COMPONENT).size());
        assertEquals(1, withCode(findings, Code.NO_PATH_TO_COMPLETED).size(), findings.toString());
    }

    @Test
    void anUnknownPrerequisiteBlocks() {
        List<QuestFinding> findings = QuestStructureChecks.check(Fixtures.quest("tfah_worldforge_ledger"),
            new QuestStructureChecks.Lookups() {
                @Override
                public boolean questExists(String questId) {
                    return false;
                }

                @Override
                public boolean available(Requirement requirement) {
                    return true;
                }
            });
        assertEquals(3, withCode(findings, Code.PREREQUISITE_UNKNOWN).size());
    }

    /**
     * #2904: on Event, zeal_lost_world needs zeal_whispers, which is stored and switched off in config.yml.
     * That is a state of the server, so it warns and does not make the quest not valid.
     */
    @Test
    void aStoredPrerequisiteThatIsNotLoadedWarnsAndDoesNotBlock() {
        List<QuestFinding> findings = QuestStructureChecks.check(Fixtures.quest("tfah_worldforge_ledger"),
            new QuestStructureChecks.Lookups() {
                @Override
                public boolean questExists(String questId) {
                    return false;
                }

                @Override
                public boolean questStored(String questId) {
                    return true;
                }

                @Override
                public boolean available(Requirement requirement) {
                    return true;
                }
            });
        assertEquals(0, withCode(findings, Code.PREREQUISITE_UNKNOWN).size());
        List<QuestFinding> notLoaded = withCode(findings, Code.PREREQUISITE_NOT_LOADED);
        assertEquals(3, notLoaded.size());
        assertEquals(QuestFinding.Severity.WARNING, notLoaded.get(0).severity());
        assertTrue(QuestStructureChecks.isValid(findings), findings.toString());
    }

    /** #2903: Event quest twinkies_archea_mark has block_type "SIGN", which is no material, and never fired. */
    @Test
    @SuppressWarnings("unchecked")
    void aMaterialTheServerDoesNotKnowBlocksAndARealOnePasses() {
        for (String[] c : new String[][] {{"SIGN", "1"}, {"OAK_WALL_SIGN", "0"}, {"oak_sign", "0"}}) {
            QuestDTO quest = changed("find_your_way", body -> {
                Map<String, Object> metadata = map(body, "metadata");
                Map<String, Object> config = new LinkedHashMap<>();
                config.put("objective_type", "INTERACT");
                config.put("block_type", c[0]);
                config.put("x", 1503);
                config.put("y", 89);
                config.put("z", 2213);
                map(metadata, "components").put("zz_sign", config);
                Map<String, Object> states = map(metadata, "state_mapping");
                String first = states.keySet().iterator().next();
                ((List<Object>) states.get(first)).add("zz_sign");
            });
            List<QuestFinding> onSign = new ArrayList<>();
            for (QuestFinding f : check(quest)) {
                if ("zz_sign".equals(f.component()) && !"OK".equals(String.valueOf(f.severity()))) onSign.add(f);
            }
            assertEquals(Integer.parseInt(c[1]), onSign.size(), c[0] + ": " + onSign);
            if (!onSign.isEmpty()) {
                assertEquals(Code.BAD_VALUE, onSign.get(0).code());
                assertEquals("BLOCKER", String.valueOf(onSign.get(0).severity()));
                assertEquals("block_type", onSign.get(0).key());
            }
        }
    }

    /** Dev quest ashen_pilgrim: COLLECT items is a map of material to amount. The names are the keys. */
    @Test
    @SuppressWarnings("unchecked")
    void aMapOfMaterialsIsCheckedByItsKeys() {
        for (String[] c : new String[][] {{"GHAST_TEAR", "0"}, {"GHAST_TEARS", "1"}}) {
            QuestDTO quest = changed("find_your_way", body -> {
                Map<String, Object> metadata = map(body, "metadata");
                Map<String, Object> items = new LinkedHashMap<>();
                items.put("SOUL_TORCH", 4.0);
                items.put(c[0], 1.0);
                Map<String, Object> config = new LinkedHashMap<>();
                config.put("objective_type", "COLLECT");
                config.put("items", items);
                map(metadata, "components").put("zz_collect", config);
                Map<String, Object> states = map(metadata, "state_mapping");
                ((List<Object>) states.get(states.keySet().iterator().next())).add("zz_collect");
            });
            int bad = 0;
            for (QuestFinding f : withCode(check(quest), Code.BAD_VALUE)) {
                if ("zz_collect".equals(f.component())) bad++;
            }
            assertEquals(Integer.parseInt(c[1]), bad, c[0]);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void aRefusedCommandRewardBlocks() {
        QuestDTO quest = changed("tfah_worldforge_ledger", body -> {
            for (Map<String, Object> reward : (List<Map<String, Object>>) body.get("rewards")) {
                if ("COMMAND".equals(reward.get("type"))) reward.put("value", "op %player%");
            }
        });
        assertFalse(withCode(check(quest), Code.COMMAND_REFUSED).isEmpty());
    }

    @Test
    void aBodyThatIsNotAQuestIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> QuestBodyParser.parse(Map.of("name", "no id")));
        assertThrows(IllegalArgumentException.class, () -> QuestBodyParser.parse(
            Map.of("questId", "q", "rewards", List.of(Map.of("rewardId", "r", "type", "GOLD_STAR")))));
    }
}
