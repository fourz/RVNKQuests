package org.fourz.RVNKQuests.data.dto;

/**
 * Enumeration of supported quest reward types.
 * 
 * <p>Rewards can be given upon quest completion or at
 * specific milestones during the quest.</p>
 */
public enum RewardType {
    /**
     * Item reward - gives player item(s).
     * Value: Item serialization string or ID
     */
    ITEM,
    
    /**
     * Experience points reward.
     * Value: Amount of XP
     */
    EXPERIENCE,
    
    /**
     * Currency/token reward (via TokenEconomy).
     * Value: Amount of currency
     */
    CURRENCY,
    
    /**
     * Permission grant (via LuckPerms).
     * Value: Permission node
     */
    PERMISSION,
    
    /**
     * Command execution reward.
     * Value: Command to execute (with placeholders)
     */
    COMMAND,
    
    /**
     * Title/achievement display.
     * Value: Title configuration
     */
    TITLE,
    
    /**
     * Unlocks another quest.
     * Value: Quest ID to unlock
     */
    QUEST_UNLOCK,
    
    /**
     * Lore entry reward (via RVNKLore).
     * Value: Lore entry ID
     */
    LORE,

    /**
     * Lore ITEM reward — gives the player a specific RVNKLore item (book, artifact,
     * etc.) built by name via RVNKLore's item service. Unlike {@link #LORE} (which
     * unlocks a lore entry) this hands over a physical ItemStack.
     * Value: RVNKLore item name (e.g. "welcome_note_alphac"); Amount: copies to give.
     */
    LORE_ITEM,

    /**
     * RNG lore item reward — rolls a weighted-random item from an RVNKLore pool.
     * Metadata: pool_id (required), rarity_tier (optional filter)
     */
    RNG_ITEM,

    /**
     * Resets a resettable dungeon (RVNKWorlds, #2371). Value: the dungeon id. Reason QUEST, so a
     * dungeon whose policy refuses quest resets reports REFUSED. Needs RVNKCore 1.5.112-alpha+.
     */
    DUNGEON_RESET,

    /**
     * Sets or clears one WorldGuard flag on a region (#2703), through RVNKCore's IRegionService.
     * Value: the region id. Metadata: world, flag, flag_value ("clear" removes the flag).
     */
    REGION_FLAG,

    /**
     * Custom reward with plugin-defined behavior.
     * Value: Custom identifier
     */
    CUSTOM
}
