package org.fourz.RVNKQuests.schema;

import org.fourz.RVNKQuests.data.dto.ObjectiveType;
import org.fourz.RVNKQuests.data.dto.RewardType;
import org.fourz.RVNKQuests.data.dto.TriggerType;
import org.fourz.RVNKQuests.quest.QuestState;
import org.fourz.RVNKQuests.validate.Fixtures;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #2887: the schema is the one list of what the engine reads. A type that is in an enum but not in the
 * schema would be invisible to the Quest Maker, so this test fails for it.
 */
class QuestSchemaRegistryTest {

    @Test
    void everyTriggerTypeHasASchemaEntry() {
        for (TriggerType type : TriggerType.values()) {
            ComponentSpec spec = QuestSchemaRegistry.trigger(type);
            assertNotNull(spec, "TriggerType." + type + " has no entry in QuestSchemaRegistry");
            assertEquals(type.name(), spec.type());
            assertEquals(ComponentSpec.Kind.TRIGGER, spec.kind());
        }
    }

    @Test
    void everyObjectiveTypeHasASchemaEntry() {
        for (ObjectiveType type : ObjectiveType.values()) {
            ComponentSpec spec = QuestSchemaRegistry.objective(type);
            assertNotNull(spec, "ObjectiveType." + type + " has no entry in QuestSchemaRegistry");
            assertEquals(type.name(), spec.type());
            assertEquals(ComponentSpec.Kind.OBJECTIVE, spec.kind());
        }
    }

    @Test
    void everyRewardTypeHasASchemaEntry() {
        for (RewardType type : RewardType.values()) {
            assertNotNull(QuestSchemaRegistry.reward(type), "RewardType." + type + " has no schema entry");
        }
    }

    @Test
    void customComponentsAreNotBuilt() {
        assertFalse(QuestSchemaRegistry.trigger(TriggerType.CUSTOM).isBuilt());
        assertFalse(QuestSchemaRegistry.objective(ObjectiveType.CUSTOM).isBuilt());
    }

    @Test
    void everyDefaultAdvanceStateIsAQuestState() {
        for (TriggerType type : TriggerType.values()) {
            String state = QuestSchemaRegistry.trigger(type).defaultAdvanceState();
            if (state != null) QuestState.valueOf(state);
        }
        for (ObjectiveType type : ObjectiveType.values()) {
            String state = QuestSchemaRegistry.objective(type).defaultAdvanceState();
            if (state != null) QuestState.valueOf(state);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void theSchemaDocumentHasTheContractShape() {
        Map<String, Object> schema = QuestSchemaRegistry.toSchema("9.9.9", r -> true);
        assertEquals(QuestSchemaRegistry.SCHEMA_VERSION, schema.get("schemaVersion"));
        assertEquals("9.9.9", ((Map<String, Object>) schema.get("plugin")).get("version"));
        assertEquals(QuestState.values().length, ((List<?>) schema.get("states")).size());

        List<Map<String, Object>> components = (List<Map<String, Object>>) schema.get("components");
        assertEquals(TriggerType.values().length + ObjectiveType.values().length, components.size());
        for (Map<String, Object> c : components) {
            for (String field : List.of("type", "kind", "idKey", "label", "built", "available", "supports", "keys",
                    "constraints")) {
                assertTrue(c.containsKey(field), c.get("type") + " has no '" + field + "'");
            }
        }
        assertEquals(RewardType.values().length, ((List<?>) schema.get("rewards")).size());
    }

    @Test
    @SuppressWarnings("unchecked")
    void aMissingRequirementMakesATypeUnavailableNotUnbuilt() {
        Map<String, Object> schema = QuestSchemaRegistry.toSchema("9.9.9",
            r -> r != ComponentSpec.Requirement.NPC);
        for (Map<String, Object> c : (List<Map<String, Object>>) schema.get("components")) {
            if ("NPC_INTERACT".equals(c.get("type"))) {
                assertEquals(true, c.get("built"));
                assertEquals(false, c.get("available"));
                assertNotNull(c.get("requires"));
                return;
            }
        }
        throw new AssertionError("NPC_INTERACT is not in the schema");
    }

    /** Contract section 5: every key the three Event fixtures use is a key of the schema for its type. */
    @Test
    void everyKeyOfTheFixturesIsInTheSchema() {
        Set<String> questKeys = new HashSet<>();
        for (KeySpec k : QuestSchemaRegistry.questKeys()) {
            questKeys.add(k.name());
        }
        for (String id : Fixtures.IDS) {
            Map<?, ?> metadata = (Map<?, ?>) Fixtures.raw(id).get("metadata");
            for (Object key : metadata.keySet()) {
                assertTrue(questKeys.contains(String.valueOf(key)), id + ": quest key '" + key + "' not in schema");
            }
            Map<?, ?> components = (Map<?, ?>) metadata.get("components");
            for (Map.Entry<?, ?> e : components.entrySet()) {
                Map<?, ?> config = (Map<?, ?>) e.getValue();
                ComponentSpec spec = config.get("type") != null
                    ? QuestSchemaRegistry.triggerByName(String.valueOf(config.get("type")))
                    : QuestSchemaRegistry.objectiveByName(String.valueOf(config.get("objective_type")));
                assertNotNull(spec, id + "/" + e.getKey() + ": unknown type");
                Set<String> allowed = QuestSchemaRegistry.allowedKeys(spec);
                for (Object key : config.keySet()) {
                    assertTrue(allowed.contains(String.valueOf(key)),
                        id + "/" + e.getKey() + " (" + spec.type() + "): key '" + key + "' not in schema");
                }
            }
        }
    }
}
