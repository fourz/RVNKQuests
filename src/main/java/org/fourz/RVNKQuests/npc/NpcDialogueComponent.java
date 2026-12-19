package org.fourz.RVNKQuests.npc;

import org.fourz.RVNKQuests.quest.QuestState;

/**
 * An NPC component that holds a conversation instead of advancing on the click (#2702,
 * {@code NPC_DIALOGUE}). It has no event handler: {@link NpcInteractionCoordinator} opens it when no
 * advance committed for the click, so one click still gives one voice.
 */
public interface NpcDialogueComponent extends NpcQuestComponent {

    /** The state_mapping state the conversation opens in. */
    QuestState getRequiredState();

    /** The path the player must be on, or null for any. */
    String getRequiresPath();
}
