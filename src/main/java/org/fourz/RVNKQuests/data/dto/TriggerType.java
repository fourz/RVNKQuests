package org.fourz.RVNKQuests.data.dto;

/**
 * Enumeration of supported quest trigger types.
 * Triggers define how a quest is discovered or started by a player.
 */
public enum TriggerType {
    /** Spawn a mob when player enters proximity. Config: entity_type, custom_name, world, radius */
    PROXIMITY_MOB_SPAWN,

    /** Interact with a structure or block. Config: block_type, world, location */
    STRUCTURE_INTERACT,

    /** Discover an item (book, artifact). Config: item_type, world, location */
    ITEM_DISCOVERY,

    /** Enter proximity of an entity. Config: entity_type, world, radius */
    ENTITY_PROXIMITY,

    /** Enter proximity of a fixed location. Config: world, x, y, z, radius */
    LOCATION_PROXIMITY,

    /** World event triggers quest. Config: event_type, world */
    WORLD_EVENT,

    /** Manual command trigger. Config: command */
    COMMAND,

    /** Custom trigger with plugin-defined behavior. Config: custom handler class */
    CUSTOM,

    /** Right-click a lectern that has a specific book placed on it. Config: world, book_name|lore_book_id, cancel_interaction */
    LECTERN_BOOK_ON,

    /** Right-click a lectern while holding a specific book (book places naturally). Config: world, book_name|lore_book_id */
    LECTERN_BOOK_IN_HAND,

    /** Take a specific book off a lectern (Paper API only). Config: world, book_name|lore_book_id */
    LECTERN_BOOK_REMOVED,

    /**
     * Click an NPC that carries an RVNK key (RVNKCore NPC bridge, #2214).
     * Config: npc_key (required), click (any|right|left, default right), advance_state
     */
    NPC_INTERACT,

    /** A player enters a resettable dungeon (RVNKWorlds, #2371). Config: dungeon. Needs RVNKCore 1.5.112-alpha+. */
    DUNGEON_ENTER,

    /** A player leaves a resettable dungeon (#2371). Config: dungeon. */
    DUNGEON_LEAVE,

    /**
     * A player steps into a WorldGuard region (#2703), read through RVNKCore's IRegionService.
     * Config: region, world. Needs RVNKCore 1.5.100-alpha+ and WorldGuard.
     */
    REGION_ENTER
}
