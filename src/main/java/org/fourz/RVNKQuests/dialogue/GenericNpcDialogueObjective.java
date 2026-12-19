package org.fourz.RVNKQuests.dialogue;

import org.bukkit.event.Listener;
import org.fourz.RVNKQuests.RVNKQuests;
import org.fourz.RVNKQuests.factory.QuestComponentFactory;
import org.fourz.RVNKQuests.npc.NpcClickFilter;
import org.fourz.RVNKQuests.npc.NpcDialogueComponent;
import org.fourz.RVNKQuests.npc.NpcKeyRules;
import org.fourz.RVNKQuests.quest.DataDrivenQuest;
import org.fourz.RVNKQuests.quest.QuestState;
import org.fourz.rvnkcore.api.event.RvnkNpcInteractEvent;
import org.fourz.rvnkcore.util.log.LogManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * NPC_DIALOGUE objective (#2702): a conversation with the RVNK-keyed NPC. Design:
 * docs/design/npc-dialogue.md.
 *
 * <p>A Listener with no {@code @EventHandler}, the COMMAND / WORLD_EVENT pattern. The
 * {@code NpcInteractionCoordinator} opens it when a click on its NPC committed no advance, and
 * {@code /quest say} plays it. It implements {@link org.fourz.RVNKQuests.npc.NpcQuestComponent} so key
 * validation, preflight and the {@code locked} / {@code active} fallback all see it.</p>
 *
 * <h3>Config keys</h3>
 * <ul>
 *   <li>{@code npc_key} (required), {@code click} ({@code right} default), {@code requires_path},
 *       {@code description} - as on TALK_TO</li>
 *   <li>{@code start} - the first node id (required)</li>
 *   <li>{@code timeout_seconds} - idle seconds before the conversation closes (default 120, 10..600)</li>
 *   <li>{@code max_distance} - blocks from the NPC at {@code /quest say} (default 8, 0 = no check)</li>
 *   <li>{@code nodes} - node id to {@code npc:} lines and {@code options:} replies (required)</li>
 * </ul>
 *
 * <p>Structural errors throw {@link IllegalArgumentException} (the quest validates INVALID); an
 * invalid {@code npc_key} makes the component inert with a warning, as on TALK_TO.</p>
 */
public class GenericNpcDialogueObjective implements Listener, NpcDialogueComponent {

    public static final String TYPE_NAME = DialogueParser.TYPE_NAME;

    private final DataDrivenQuest quest;
    private final String componentId;
    private final String npcKey;
    private final NpcClickFilter click;
    private final QuestState requiredState;
    private final String requiresPath;
    private final DialogueDefinition definition;
    private final List<String> warnings;

    /**
     * @param componentId the component id (the factory's key); used in sessions and hidden flags
     * @throws IllegalArgumentException on a structural error in {@code nodes}
     */
    public GenericNpcDialogueObjective(RVNKQuests plugin, DataDrivenQuest quest, String componentId,
                                       Map<String, Object> config) {
        this.quest = quest;
        this.componentId = componentId;
        LogManager logger = LogManager.getInstance(plugin, "GenericNpcDialogueObjective");

        this.requiredState = parseState(QuestComponentFactory.getStringConfig(config, "required_state", "QUEST_ACTIVE"));

        List<String> found = new ArrayList<>();
        this.definition = DialogueParser.parse(componentId, config, requiredState, found);

        String rawKey = QuestComponentFactory.getStringConfig(config, "npc_key", null);
        if (NpcKeyRules.isValid(rawKey)) {
            this.npcKey = NpcKeyRules.normalize(rawKey);
        } else {
            this.npcKey = null;
            found.add(TYPE_NAME + " npc_key " + (rawKey == null ? "is missing" : "'" + rawKey + "' is invalid")
                + " (needs " + NpcKeyRules.KEY_FORMAT + ") - this conversation can never open");
        }

        String clickRaw = QuestComponentFactory.getStringConfig(config, "click", null);
        NpcClickFilter parsed = NpcClickFilter.parse(clickRaw);
        if (parsed == null) {
            found.add(TYPE_NAME + " click '" + clickRaw + "' is not any/right/left - using right");
            parsed = NpcClickFilter.RIGHT;
        }
        this.click = parsed;

        String path = QuestComponentFactory.getStringConfig(config, "requires_path", null);
        this.requiresPath = path == null || path.isBlank() ? null : path;

        this.warnings = List.copyOf(found);
        for (String w : warnings) {
            logger.warning("Quest '" + questId() + "': " + w);
        }
    }

    // ==================== NpcDialogueComponent ====================

    @Override
    public DataDrivenQuest getQuest() {
        return quest;
    }

    @Override
    public String getNpcKey() {
        return npcKey;
    }

    @Override
    public boolean isTrigger() {
        return false;
    }

    @Override
    public String getTypeName() {
        return TYPE_NAME;
    }

    @Override
    public boolean acceptsClick(RvnkNpcInteractEvent.ClickType clickType) {
        return click.accepts(clickType);
    }

    @Override
    public QuestState getRequiredState() {
        return requiredState;
    }

    @Override
    public String getRequiresPath() {
        return requiresPath;
    }

    public String getComponentId() {
        return componentId;
    }

    public DialogueDefinition getDefinition() {
        return definition;
    }

    /** Warnings found at construction (unknown keys, limits, bad key), already logged. */
    public List<String> getWarnings() {
        return warnings;
    }

    private String questId() {
        return quest != null ? quest.getId() : "?";
    }

    private static QuestState parseState(String name) {
        try {
            return QuestState.valueOf(name.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException e) {
            return QuestState.QUEST_ACTIVE;
        }
    }
}
