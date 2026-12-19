package org.fourz.RVNKQuests.data.dto;

/**
 * Enumeration of supported quest objective types.
 * 
 * <p>Each type defines a category of action the player must perform
 * to complete an objective.</p>
 */
public enum ObjectiveType {
    /**
     * Kill a certain number of entities.
     * Target: Entity type (e.g., "ZOMBIE", "PIGLIN")
     */
    KILL,
    
    /**
     * Collect a certain number of items.
     * Target: Item type (e.g., "DIAMOND", "GOLD_INGOT")
     */
    COLLECT,
    
    /**
     * Reach a specific location.
     * Target: Location identifier or coordinates
     */
    REACH,
    
    /**
     * Talk to an NPC or entity.
     * Target: NPC identifier or entity UUID
     */
    TALK_TO,
    
    /**
     * Interact with a block or object.
     * Target: Block type or interaction ID
     */
    INTERACT,
    
    /**
     * Craft a certain number of items (#1655). Config: item (Material or list; omitted = any),
     * amount, world (optional).
     */
    CRAFT,
    
    /**
     * Mine/break a certain number of blocks (#1655). Config: block (Material or list; omitted = any),
     * amount, world (optional).
     */
    MINE,
    
    /**
     * Place a certain number of blocks (#1655). Config: block (Material or list; omitted = any),
     * amount, world (optional).
     */
    PLACE,
    
    /**
     * Use an item a certain number of times (#1655): a right-click with it, or with use: consume, eating
     * or drinking it. Config: item (Material or list; omitted = any), amount, world (optional), use.
     */
    USE_ITEM,
    
    /**
     * Deliver items to an NPC or location.
     * Target: Delivery point identifier
     */
    DELIVER,
    
    /**
     * Explore or discover a location.
     * Target: Discovery point identifier
     */
    DISCOVER,
    
    /**
     * Escort an entity to a destination.
     * Target: Entity identifier or context key
     */
    ESCORT,

    /**
     * Defeat a group of spawned mobs at a location.
     * Target: Entity type to spawn and defeat
     */
    ENCOUNTER,

    /**
     * Clear a resettable dungeon: completes for its participants when the last roster mob dies
     * (RVNKWorlds, #2371). Config: dungeon. Needs RVNKCore 1.5.112-alpha+.
     */
    DUNGEON_CLEAR,

    /**
     * Set one or more blocks to a given BlockData state at once - a lever or switch puzzle (#2389).
     * Config: checks (list of world, x, y, z, block?, state), radius.
     */
    BLOCK_STATE,

    /**
     * Step into a WorldGuard region (#2703); the objective form of the REGION_ENTER trigger.
     * Config: region, world. Needs RVNKCore 1.5.100-alpha+ and WorldGuard.
     */
    REGION_ENTER,

    /**
     * Climb up a layer of an RVNKWorlds sky stack (#2704). Config: stack, layer (optional: the layer
     * arrived in). Needs RVNKWorlds (soft dependency).
     */
    SKYSTACK_ASCEND,

    /**
     * Fall down a layer of an RVNKWorlds sky stack (#2704). Config: stack, layer (optional: the layer
     * arrived in). Needs RVNKWorlds (soft dependency).
     */
    SKYSTACK_DESCEND,

    /**
     * A conversation with an RVNK-keyed NPC (#2702): NPC lines and clickable replies, chosen with
     * {@code /quest say}. A reply can branch the quest, set or clear per-player flags, give and take.
     * Config: npc_key, start, nodes (see docs/design/npc-dialogue.md). Opened by the NPC coordinator.
     */
    NPC_DIALOGUE,

    /**
     * Custom objective with plugin-defined behavior.
     * Target: Custom identifier
     */
    CUSTOM
}
