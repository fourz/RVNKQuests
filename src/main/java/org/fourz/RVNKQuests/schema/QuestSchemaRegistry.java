package org.fourz.RVNKQuests.schema;

import org.fourz.RVNKQuests.data.dto.ObjectiveType;
import org.fourz.RVNKQuests.data.dto.RewardType;
import org.fourz.RVNKQuests.data.dto.TriggerType;
import org.fourz.RVNKQuests.dungeon.GenericDungeonClearObjective;
import org.fourz.RVNKQuests.dungeon.GenericDungeonTrigger;
import org.fourz.RVNKQuests.objective.generic.GenericActionObjective;
import org.fourz.RVNKQuests.objective.generic.GenericBlockStateObjective;
import org.fourz.RVNKQuests.objective.generic.GenericCollectObjective;
import org.fourz.RVNKQuests.objective.generic.GenericDeliverObjective;
import org.fourz.RVNKQuests.objective.generic.GenericDiscoverObjective;
import org.fourz.RVNKQuests.objective.generic.GenericEncounterObjective;
import org.fourz.RVNKQuests.objective.generic.GenericEscortObjective;
import org.fourz.RVNKQuests.objective.generic.GenericInteractObjective;
import org.fourz.RVNKQuests.objective.generic.GenericKillObjective;
import org.fourz.RVNKQuests.objective.generic.GenericReachObjective;
import org.fourz.RVNKQuests.objective.generic.GenericTalkToObjective;
import org.fourz.RVNKQuests.region.GenericRegionEnterComponent;
import org.fourz.RVNKQuests.schema.ComponentSpec.Kind;
import org.fourz.RVNKQuests.schema.ComponentSpec.Requirement;
import org.fourz.RVNKQuests.skystack.GenericSkyStackObjective;
import org.fourz.RVNKQuests.skystack.SkyStackTraverseEvent;
import org.fourz.RVNKQuests.trigger.generic.GenericCommandTrigger;
import org.fourz.RVNKQuests.trigger.generic.GenericEntityProximityTrigger;
import org.fourz.RVNKQuests.trigger.generic.GenericItemDiscoveryTrigger;
import org.fourz.RVNKQuests.trigger.generic.GenericLocationProximityTrigger;
import org.fourz.RVNKQuests.trigger.generic.GenericMobSpawnTrigger;
import org.fourz.RVNKQuests.trigger.generic.GenericNpcInteractTrigger;
import org.fourz.RVNKQuests.trigger.generic.GenericStructureInteractTrigger;
import org.fourz.RVNKQuests.trigger.generic.GenericWorldEventTrigger;
import org.fourz.RVNKQuests.trigger.lectern.LecternBookInHandTrigger;
import org.fourz.RVNKQuests.trigger.lectern.LecternBookOnTrigger;
import org.fourz.RVNKQuests.trigger.lectern.LecternBookRemovedTrigger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The one list of trigger, objective and reward types of this build (#2887).
 *
 * <p>{@code GET /quests/schema} publishes it, the validation service checks keys against it, and
 * {@link org.fourz.RVNKQuests.factory.QuestComponentFactory} builds every component through the
 * {@link ComponentSpec#build builder} stored here. A type that is added to an enum but not to this
 * class is therefore not buildable, and {@code QuestSchemaRegistryTest} fails.</p>
 *
 * <p>The key lists describe what each component class reads. When a class starts to read a new key,
 * add the key here in the same change.</p>
 */
public final class QuestSchemaRegistry {

    /** Raise it when a field of the schema JSON changes meaning or is removed. */
    public static final int SCHEMA_VERSION = 1;

    private static final String NOT_STARTED = "NOT_STARTED";
    private static final String TRIGGER_FOUND = "TRIGGER_FOUND";
    private static final String QUEST_ACTIVE = "QUEST_ACTIVE";
    private static final String OBJECTIVE_FOUND = "OBJECTIVE_FOUND";
    private static final String COMPLETED = "COMPLETED";

    private static final String LOCATION = "location";

    private static final Map<TriggerType, ComponentSpec> TRIGGERS = new EnumMap<>(TriggerType.class);
    private static final Map<ObjectiveType, ComponentSpec> OBJECTIVES = new EnumMap<>(ObjectiveType.class);
    private static final Map<RewardType, RewardSpec> REWARDS = new EnumMap<>(RewardType.class);

    /** The metadata key every reward type accepts. */
    public static final KeySpec ONCE = KeySpec.enumOf("once", "server")
        .help("server: the reward fires on the first completion on this server, then never again.");

    private static final List<KeySpec> FEEDBACK_KEYS = List.of(
        KeySpec.text("advance_message").help("Line sent to the player when this component advances."),
        KeySpec.string("advance_sound").def("minecraft:entity.experience_orb.pickup").ref("sound")
            .help("Namespaced sound, or none for text only."),
        KeySpec.number("advance_volume").def(0.7).help("Sound volume."),
        KeySpec.number("advance_pitch").def(1.2).help("Sound pitch."),
        KeySpec.bool("advance_feedback").def(true).help("false turns the line and the sound off."));

    private static final List<KeySpec> PATH_KEYS = List.of(
        KeySpec.string("requires_path").help("The component only advances for a player on this branch."),
        KeySpec.string("sets_path").help("Branch label stored for the player when this component advances."));

    private static final KeySpec WAYPOINT = KeySpec.object("waypoint",
            KeySpec.string("world").required().ref("world").help("World of the waypoint."),
            KeySpec.number("x").required().help("X of the waypoint."),
            KeySpec.number("y").required().help("Y of the waypoint."),
            KeySpec.number("z").required().help("Z of the waypoint."),
            KeySpec.text("label").help("Shown to the player. Default: description, then the component id."),
            KeySpec.enumOf("style", "bossbar", "compass", "particles").def("bossbar")
                .help("How the waypoint is shown."))
        .help("Where this beat is. The text \"off\" opts one component out of waypoints: auto.");

    private static final KeySpec ON_ADVANCE = KeySpec.of("on_advance", KeySpec.REWARDS)
        .help("Rewards paid when this component advances: reward_id, type, value, amount, description, "
            + "metadata, once.");

    private static final List<KeySpec> COMMON_KEYS;
    private static final List<KeySpec> QUEST_KEYS;

    private QuestSchemaRegistry() {
    }

    // ── shared key builders ─────────────────────────────────────────────────────────────────────

    private static KeySpec world(String help) {
        return KeySpec.string("world").ref("world").group(LOCATION).help(help);
    }

    private static KeySpec coord(String name) {
        return KeySpec.number(name).group(LOCATION).help(name.toUpperCase() + " of the point.");
    }

    private static KeySpec entityType(String def) {
        return KeySpec.string("entity_type").def(def).ref("entity_type").help("Bukkit entity type.");
    }

    private static KeySpec npcKey() {
        return KeySpec.string("npc_key").required().ref("npc").help("Key of a tagged NPC (/rvnk npc tag).");
    }

    private static KeySpec click() {
        return KeySpec.enumOf("click", "right", "left", "any").def("right").help("Which click counts.");
    }

    private static KeySpec[] outOfOrderKeys() {
        return new KeySpec[] {
            KeySpec.bool("out_of_order_feedback").def(true).help("false: say nothing on a click in the wrong state."),
            KeySpec.text("out_of_order_message").help("Line for a click that comes too early."),
            KeySpec.text("already_past_message").help("Line for a click after this beat is done."),
            KeySpec.text("prereq_blocked_message").help("Line when a prerequisite quest is not completed."),
            KeySpec.text("party_out_of_range_message").help("Line for a party member who is too far away."),
            KeySpec.integer("out_of_order_cooldown_ms").def(20000).min(0).help("Pause between two such lines.")
        };
    }

    private static KeySpec[] lecternKeys(boolean cancel) {
        List<KeySpec> keys = new ArrayList<>(List.of(
            KeySpec.string("world").ref("world").help("World the lectern is in."),
            KeySpec.string("lore_book_id").ref("lore_book")
                .help("RVNKLore item name stored in the book. A player cannot fake it."),
            KeySpec.string("book_name").help("Display name of the book, case-sensitive, colours removed."),
            KeySpec.bool("debug").def(false).help("Log which gate stopped each click. Remove after wiring.")));
        if (cancel) {
            keys.add(KeySpec.bool("cancel_interaction").def(false).help("true: the click does not open the book."));
        }
        return keys.toArray(new KeySpec[0]);
    }

    private static KeySpec[] concat(KeySpec[] first, KeySpec... more) {
        List<KeySpec> out = new ArrayList<>(List.of(first));
        out.addAll(List.of(more));
        return out.toArray(new KeySpec[0]);
    }

    // ── the registry ────────────────────────────────────────────────────────────────────────────

    static {
        COMMON_KEYS = List.of(
            KeySpec.enumOf("advance_state", NOT_STARTED, TRIGGER_FOUND, QUEST_ACTIVE, OBJECTIVE_FOUND, COMPLETED,
                "ABANDONED", "PAUSED").help("The state the player moves to. The default differs by type."),
            KeySpec.text("description").help("Text of the active objective and the default waypoint label."),
            KeySpec.string("required_state").ignored()
                .help("Ignored at runtime: the state_mapping bucket sets it."),
            FEEDBACK_KEYS.get(0), FEEDBACK_KEYS.get(1), FEEDBACK_KEYS.get(2), FEEDBACK_KEYS.get(3),
            FEEDBACK_KEYS.get(4),
            ON_ADVANCE, WAYPOINT, PATH_KEYS.get(0), PATH_KEYS.get(1));

        QUEST_KEYS = List.of(
            KeySpec.text("start_trigger").help("Where the quest starts, as shown in the quest list and journal."),
            KeySpec.string("chain").help("Chain id. Quests of one chain are shown together."),
            KeySpec.integer("chapter").min(0).help("Position in the chain."),
            KeySpec.object("start_location",
                KeySpec.string("world").required().ref("world").help("World of the start."),
                KeySpec.number("x").required().help("X of the start."),
                KeySpec.number("y").required().help("Y of the start."),
                KeySpec.number("z").required().help("Z of the start.")).help("Where the quest starts in the world."),
            KeySpec.list("required_worlds", KeySpec.STRING).ref("world")
                .help("Worlds the quest uses. They are activated when the quest loads."),
            KeySpec.string("required_permission").ref("permission")
                .help("The player needs this permission to start the quest."),
            KeySpec.text("required_permission_message").help("Line sent to a player without the permission."),
            KeySpec.object("notify",
                KeySpec.bool("start_popup").def(true).help("The Quest Started title and chat line."),
                KeySpec.bool("complete_popup").def(true).help("The Quest Complete title and chat line."),
                KeySpec.bool("broadcast").def(true).help("The server-wide completion line."),
                KeySpec.bool("objective_reach").def(true).help("The Reached actionbar of a mid-quest beat."),
                KeySpec.bool("advance_rewards").def(true).help("The actionbar summary of on_advance rewards."))
                .help("Which notices the quest sends. A missing key means true."),
            KeySpec.enumOf("waypoints", "auto", "off").def("off")
                .help("auto: LOCATION_PROXIMITY, REACH and BLOCK_STATE get a waypoint from their own coordinates."),
            KeySpec.of("state_mapping", KeySpec.OBJECT)
                .help("For each state, the component ids that listen in it. The editor draws it as columns."),
            KeySpec.of("components", KeySpec.OBJECT).help("The components, by id."));

        // ── triggers ────────────────────────────────────────────────────────────────────────────

        trigger(ComponentSpec.built("LOCATION_PROXIMITY", Kind.TRIGGER, "Reach a place",
                "Fires when the player comes within the radius of a point.", TRIGGER_FOUND,
                (p, q, id, c) -> new GenericLocationProximityTrigger(p, q, c))
            .feedback().autoWaypoint()
            .keys(world("World of the point.").def("world"), coord("x").def(0), coord("y").def(64), coord("z").def(0),
                KeySpec.string("site").ref("site").group(LOCATION)
                    .help("A site name that RVNKCore resolves. It replaces x, y and z."),
                KeySpec.number("radius").def(20).min(0).group(LOCATION)
                    .help("Blocks from the point at which the trigger fires."))
            .constraint("all_or_none", "keys", List.of("x", "y", "z")));

        trigger(ComponentSpec.built("PROXIMITY_MOB_SPAWN", Kind.TRIGGER, "Meet a named mob",
                "Spawns or adopts a named mob; fires when the player finds it.", TRIGGER_FOUND,
                (p, q, id, c) -> new GenericMobSpawnTrigger(p, q, c))
            .feedback()
            .keys(entityType("ZOMBIE"), KeySpec.text("custom_name").help("Name of the mob."),
                world("World the mob is in.").def("world"), coord("x"), coord("y"), coord("z"),
                KeySpec.number("trigger_radius").def(48).min(0).group(LOCATION)
                    .help("With x, y, z: how close the player must come before the mob spawns."),
                KeySpec.number("radius").def(50).min(0)
                    .help("Search radius for an existing mob to adopt. It is not a trigger gate."),
                KeySpec.string("context_key").def("spawned_entity")
                    .help("Name under which the mob is stored for later components (ESCORT)."),
                KeySpec.string("context_location_key")
                    .help("Name under which the spawn place is stored for later components."),
                KeySpec.string("interact_book").ref("quest_item")
                    .help("QuestItem key of a book the mob gives on a click."),
                KeySpec.string("death_drop_book").ref("quest_item")
                    .help("QuestItem key of a book the mob drops when it dies."),
                KeySpec.text("death_drop_recovery_message")
                    .help("Line shown when a lost death-drop book is given back to the player."),
                KeySpec.bool("beg_on_attack").def(false).help("true: the mob speaks when it is hit."),
                KeySpec.text("beg_message").def("Please don't hurt me!").help("What the mob says when it is hit."),
                KeySpec.integer("beg_count").def(1).min(1).help("How many hits get the line."),
                KeySpec.bool("respawn_if_lost").def(true)
                    .help("Post the mob again for a player left at the advance state with no mob."),
                KeySpec.integer("respawn_delay_ms").def(300000).min(0).help("Wait before the mob is posted again."),
                KeySpec.integer("respawn_cooldown_ms").def(120000).min(0).help("Pause between two respawns."),
                KeySpec.bool("detect_existing").help("Adopt a matching mob that is already in the world. "
                    + "Default: the server setting."))
            .constraint("all_or_none", "keys", List.of("x", "y", "z")));

        trigger(ComponentSpec.built("ENTITY_PROXIMITY", Kind.TRIGGER, "Come near a mob type",
                "Fires when the player is within the radius of a mob of one type.", TRIGGER_FOUND,
                (p, q, id, c) -> new GenericEntityProximityTrigger(p, q, c))
            .feedback()
            .keys(entityType("ELDER_GUARDIAN"), world("World to watch.").def("world"),
                KeySpec.number("radius").def(50).min(0).help("Blocks from the mob.")));

        trigger(ComponentSpec.built("ITEM_DISCOVERY", Kind.TRIGGER, "Find an item",
                "Fires when the player picks up or holds an item of a type and name.", TRIGGER_FOUND,
                (p, q, id, c) -> new GenericItemDiscoveryTrigger(p, q, c))
            .feedback()
            .keys(concat(outOfOrderKeys(),
                KeySpec.string("item_type").def("WRITTEN_BOOK").ref("material").help("Material of the item."),
                KeySpec.text("custom_name").help("Display name the item must have."),
                KeySpec.text("item_name").help("Old name of custom_name. custom_name wins when both are set."),
                KeySpec.string("world").ref("world").help("Only in this world. Absent: any world."))));

        trigger(ComponentSpec.built("STRUCTURE_INTERACT", Kind.TRIGGER, "Click a block",
                "Fires when the player right-clicks a block of one type, at one place or anywhere in a world.",
                TRIGGER_FOUND, (p, q, id, c) -> new GenericStructureInteractTrigger(p, q, c))
            .feedback()
            .keys(concat(outOfOrderKeys(),
                KeySpec.string("block_type").def("LECTERN").ref("material").help("Material of the block."),
                world("World of the block."), coord("x"), coord("y"), coord("z"),
                KeySpec.number("radius").def(3).min(0).group(LOCATION)
                    .help("With x, y, z: how far from the point the block may be.")))
            .constraint("all_or_none", "keys", List.of("x", "y", "z")));

        trigger(ComponentSpec.built("LECTERN_BOOK_ON", Kind.TRIGGER, "Read a book on a lectern",
                "Fires when the player right-clicks a lectern that holds the book.", TRIGGER_FOUND,
                (p, q, id, c) -> new LecternBookOnTrigger(p, q, c))
            .keys(lecternKeys(true))
            .constraint("exactly_one", "keys", List.of("lore_book_id", "book_name")));

        trigger(ComponentSpec.built("LECTERN_BOOK_IN_HAND", Kind.TRIGGER, "Bring a book to a lectern",
                "Fires when the player right-clicks a lectern while holding the book.", TRIGGER_FOUND,
                (p, q, id, c) -> new LecternBookInHandTrigger(p, q, c))
            .keys(lecternKeys(false))
            .constraint("exactly_one", "keys", List.of("lore_book_id", "book_name")));

        trigger(ComponentSpec.built("LECTERN_BOOK_REMOVED", Kind.TRIGGER, "Take a book off a lectern",
                "Fires when the player takes the book off a lectern.", TRIGGER_FOUND,
                (p, q, id, c) -> new LecternBookRemovedTrigger(p, q, c))
            .keys(lecternKeys(false))
            .constraint("exactly_one", "keys", List.of("lore_book_id", "book_name")));

        trigger(ComponentSpec.built("COMMAND", Kind.TRIGGER, "Staff command",
                "Fired by /quest trigger. It lets state_mapping and the checks see the beat.", QUEST_ACTIVE,
                (p, q, id, c) -> new GenericCommandTrigger(p, q, c)));

        trigger(ComponentSpec.built("WORLD_EVENT", Kind.TRIGGER, "World event",
                "Fires on a storm, a time of day, a moon phase or a player join in one world.", QUEST_ACTIVE,
                (p, q, id, c) -> new GenericWorldEventTrigger(p, q, c))
            .feedback()
            .keys(KeySpec.enumOf("event_type", "STORM_START", "STORM_END", "TIME_NIGHT", "TIME_DAY", "PLAYER_JOIN",
                    "MOON_PHASE").required().help("The event."),
                KeySpec.string("world").required().ref("world").help("World the event happens in."),
                KeySpec.integer("priority").def(10)
                    .help("When several quests use one event in one world, the lowest number fires."),
                KeySpec.enumOf("moon_phase", "FULL", "CRESCENT", "QUARTER", "NEW")
                    .help("Needed for MOON_PHASE."))
            .requiresKey("moon_phase", "event_type"));

        trigger(ComponentSpec.built("NPC_INTERACT", Kind.TRIGGER, "Talk to an NPC",
                "Fires when the player clicks a tagged NPC.", TRIGGER_FOUND,
                (p, q, id, c) -> new GenericNpcInteractTrigger(p, q, c))
            .requires(Requirement.NPC)
            .keys(npcKey(), click()));

        trigger(ComponentSpec.built("DUNGEON_ENTER", Kind.TRIGGER, "Enter a dungeon",
                "Fires when the player enters the dungeon box.", TRIGGER_FOUND,
                (p, q, id, c) -> new GenericDungeonTrigger(p, q, c, GenericDungeonTrigger.Mode.ENTER))
            .requires(Requirement.DUNGEON).feedback()
            .keys(KeySpec.string("dungeon").required().ref("dungeon").help("Dungeon id (RVNKWorlds).")));

        trigger(ComponentSpec.built("DUNGEON_LEAVE", Kind.TRIGGER, "Leave a dungeon",
                "Fires when the player leaves the dungeon box.", OBJECTIVE_FOUND,
                (p, q, id, c) -> new GenericDungeonTrigger(p, q, c, GenericDungeonTrigger.Mode.LEAVE))
            .requires(Requirement.DUNGEON).feedback()
            .keys(KeySpec.string("dungeon").required().ref("dungeon").help("Dungeon id (RVNKWorlds).")));

        trigger(ComponentSpec.built("REGION_ENTER", Kind.TRIGGER, "Enter a region",
                "Fires when the player enters a WorldGuard region.", TRIGGER_FOUND,
                (p, q, id, c) -> new GenericRegionEnterComponent(p, q, c, GenericRegionEnterComponent.Mode.TRIGGER))
            .requires(Requirement.REGION).feedback()
            .keys(KeySpec.string("region").required().ref("region").help("WorldGuard region id."),
                KeySpec.string("world").required().ref("world").help("World of the region.")));

        trigger(ComponentSpec.notBuilt("CUSTOM", Kind.TRIGGER, "Custom",
            "Not built: the factory makes nothing for it. Do not use it."));

        // ── objectives ──────────────────────────────────────────────────────────────────────────

        objective(ComponentSpec.built("KILL", Kind.OBJECTIVE, "Kill mobs",
                "The player kills a number of mobs of one type.", OBJECTIVE_FOUND,
                (p, q, id, c) -> new GenericKillObjective(p, q, c))
            .feedback().paths()
            .keys(entityType("ZOMBIE"), KeySpec.text("custom_name").help("Only mobs whose name contains this."),
                KeySpec.integer("required_kills").def(1).min(1).help("How many kills."),
                KeySpec.bool("quest_mob_only").def(false).help("true: only mobs that this quest spawned count."),
                KeySpec.string("context_key").def("kill_count").help("Name under which the count is stored.")));

        objective(ComponentSpec.built("COLLECT", Kind.OBJECTIVE, "Hold items",
                "The player holds a set of items, anywhere or at a hand-in point.", OBJECTIVE_FOUND,
                (p, q, id, c) -> new GenericCollectObjective(p, q, c))
            .feedback().paths()
            .keys(KeySpec.of("items", KeySpec.OBJECT).required().ref("material")
                    .help("Material name to count, for example {\"IRON_INGOT\": 5}."),
                KeySpec.bool("consume").def(true).help("true: the items are removed when the objective completes."),
                world("World of the hand-in point."), coord("x").def(0), coord("y").def(64), coord("z").def(0),
                KeySpec.number("radius").def(0).min(0).group(LOCATION).help("0 means anywhere."),
                KeySpec.string("context_location_key").group(LOCATION)
                    .help("A place stored by an earlier component, in place of x, y, z.")));

        objective(ComponentSpec.built("REACH", Kind.OBJECTIVE, "Go to a place",
                "The player comes within the radius of a point.", OBJECTIVE_FOUND,
                (p, q, id, c) -> new GenericReachObjective(p, q, c))
            .feedback().paths().autoWaypoint()
            .keys(world("World of the point.").def("world"), coord("x").def(0), coord("y").def(64), coord("z").def(0),
                KeySpec.string("site").ref("site").group(LOCATION)
                    .help("A site name that RVNKCore resolves. It replaces x, y and z."),
                KeySpec.string("context_location_key").group(LOCATION)
                    .help("A place stored by an earlier component, in place of x, y, z."),
                KeySpec.number("radius").def(5).min(0).group(LOCATION).help("Blocks from the point."))
            .constraint("all_or_none", "keys", List.of("x", "y", "z")));

        objective(ComponentSpec.built("TALK_TO", Kind.OBJECTIVE, "Talk to an NPC",
                "One click on a tagged NPC advances the objective.", OBJECTIVE_FOUND,
                (p, q, id, c) -> new GenericTalkToObjective(p, q, c))
            .requires(Requirement.NPC).paths()
            .keys(npcKey(), click()));

        objective(ComponentSpec.built("INTERACT", Kind.OBJECTIVE, "Use a block or an item",
                "The player clicks a block type or uses an item type. With x, y, z only a click at that place counts.",
                OBJECTIVE_FOUND, (p, q, id, c) -> new GenericInteractObjective(p, q, c))
            .feedback().paths()
            .keys(concat(outOfOrderKeys(),
                KeySpec.string("block_type").ref("material").help("Material of the block to click."),
                KeySpec.string("item_type").ref("material").help("Material of the item to use."),
                KeySpec.integer("required_count").def(1).min(1).help("How many times."),
                KeySpec.string("world").ref("world").help("Only in this world. Absent: any world."),
                coord("x"), coord("y"), coord("z"),
                KeySpec.number("radius").def(3).min(0).group(LOCATION)
                    .help("With x, y, z: blocks from the point that still count. Without them: not used.")))
            .constraint("exactly_one", "keys", List.of("block_type", "item_type"))
            .constraint("all_or_none", "keys", List.of("x", "y", "z")));

        objective(actionSpec("CRAFT", "Craft items", "The player crafts a number of items.", "item",
            GenericActionObjective.Kind.CRAFT));
        objective(actionSpec("MINE", "Mine blocks", "The player breaks a number of blocks.", "block",
            GenericActionObjective.Kind.MINE));
        objective(actionSpec("PLACE", "Place blocks", "The player places a number of blocks.", "block",
            GenericActionObjective.Kind.PLACE));
        objective(actionSpec("USE_ITEM", "Use an item", "The player clicks with or consumes an item.", "item",
            GenericActionObjective.Kind.USE_ITEM));

        objective(ComponentSpec.built("DELIVER", Kind.OBJECTIVE, "Hand an item to an NPC",
                "The player clicks a tagged NPC with the item in the main hand. The item is taken.",
                OBJECTIVE_FOUND, (p, q, id, c) -> new GenericDeliverObjective(p, q, c))
            .requires(Requirement.NPC).feedback().paths()
            .keys(npcKey(), click(),
                KeySpec.string("item_type").ref("material").help("Material of the item."),
                KeySpec.text("custom_name").help("The display name must contain this. Alias: item_name."),
                KeySpec.text("item_name").help("Alias of custom_name."),
                KeySpec.string("lore_item_id").ref("lore_item")
                    .help("RVNKLore item: a number is the item id, text is the item name."),
                KeySpec.integer("amount").def(1).min(1).help("How many must be in the main-hand stack."),
                KeySpec.text("wrong_item_message").help("Line when the player holds another item.")));

        objective(ComponentSpec.built("DISCOVER", Kind.OBJECTIVE, "Find a structure",
                "The player comes near a structure that is found by its block materials.", OBJECTIVE_FOUND,
                (p, q, id, c) -> new GenericDiscoverObjective(p, q, c))
            .feedback().paths()
            .keys(KeySpec.string("world").def("world").ref("world").help("World to search."),
                KeySpec.number("detection_radius").def(30).min(1).help("Blocks around the player to search."),
                KeySpec.string("detection_materials").required().ref("material")
                    .help("Material names, separated by commas."),
                KeySpec.integer("min_blocks").def(3).min(1).help("How many matching blocks make a find.")));

        objective(ComponentSpec.built("ESCORT", Kind.OBJECTIVE, "Escort a mob",
                "A mob spawned by PROXIMITY_MOB_SPAWN follows the player to a place.", QUEST_ACTIVE,
                (p, q, id, c) -> new GenericEscortObjective(p, q, c))
            .feedback().paths()
            .keys(KeySpec.string("context_entity_key").def("spawned_entity")
                    .help("Must equal the context_key of the spawn trigger."),
                world("World of the destination.").def("world"), coord("x").def(0), coord("y").def(64),
                coord("z").def(0),
                KeySpec.string("context_location_key").group(LOCATION)
                    .help("A place stored by an earlier component, in place of x, y, z."),
                KeySpec.number("radius").def(10).min(0).group(LOCATION).help("Blocks from the destination."),
                KeySpec.number("follow_distance").def(3.0).min(0).help("How close the mob follows."),
                KeySpec.number("follow_speed").def(1.05).min(0).help("Speed of the mob."),
                KeySpec.enumOf("fail_state", NOT_STARTED, TRIGGER_FOUND, QUEST_ACTIVE, OBJECTIVE_FOUND, "ABANDONED")
                    .help("State when the mob dies. Absent: nothing happens.")));

        objective(ComponentSpec.built("ENCOUNTER", Kind.OBJECTIVE, "Fight an ambush",
                "Spawns named mobs at a place; the player kills them.", OBJECTIVE_FOUND,
                (p, q, id, c) -> new GenericEncounterObjective(p, q, c))
            .feedback().paths()
            .keys(entityType("ZOMBIE"), KeySpec.text("custom_name").help("Name of the mobs."),
                KeySpec.integer("spawn_count").def(3).min(1).help("How many mobs spawn."),
                KeySpec.integer("required_kills").min(1).help("How many kills. Default: spawn_count."),
                world("World of the place.").def("world"), coord("x").def(0), coord("y").def(64), coord("z").def(0),
                KeySpec.string("context_location_key").group(LOCATION)
                    .help("A place stored by an earlier component, in place of x, y, z."),
                KeySpec.number("trigger_radius").def(20).min(0).group(LOCATION)
                    .help("How close the player must come to start the spawn."),
                KeySpec.number("spawn_radius").def(5).min(0).help("Scatter radius of the mobs."),
                KeySpec.number("credit_radius").def(64).min(0)
                    .help("A quest mob that dies with no player killer counts for a player inside this radius."),
                KeySpec.of("loot_drops", KeySpec.OBJECT).ref("material")
                    .help("Material name to count, added to the drops of the last mob."),
                KeySpec.bool("prevent_infighting").def(false).help("true: the mobs do not attack each other."),
                KeySpec.bool("block_portals").def(false).help("true: the mobs cannot use portals.")));

        objective(ComponentSpec.built("DUNGEON_CLEAR", Kind.OBJECTIVE, "Clear a dungeon",
                "Advances every online participant when the last roster mob dies.", COMPLETED,
                (p, q, id, c) -> new GenericDungeonClearObjective(p, q, c))
            .requires(Requirement.DUNGEON).feedback()
            .keys(KeySpec.string("dungeon").required().ref("dungeon").help("Dungeon id (RVNKWorlds).")));

        objective(ComponentSpec.built("BLOCK_STATE", Kind.OBJECTIVE, "Set blocks (puzzle)",
                "Every block check must match at the same time (levers, doors, lamps).", OBJECTIVE_FOUND,
                (p, q, id, c) -> new GenericBlockStateObjective(p, q, c))
            .feedback().paths().autoWaypoint()
            .keys(KeySpec.string("world").ref("world").help("World of the checks that name none."),
                KeySpec.list("checks", KeySpec.OBJECT).required()
                    .help("Each check: x, y, z, optional world, optional block (material), "
                        + "state (BlockData properties, for example {\"powered\": true})."),
                KeySpec.number("radius").def(16).min(0)
                    .help("A redstone change with no player credits holders within this radius.")));

        objective(ComponentSpec.built("REGION_ENTER", Kind.OBJECTIVE, "Enter a region",
                "The player enters a WorldGuard region.", OBJECTIVE_FOUND,
                (p, q, id, c) -> new GenericRegionEnterComponent(p, q, c, GenericRegionEnterComponent.Mode.OBJECTIVE))
            .requires(Requirement.REGION).feedback()
            .keys(KeySpec.string("region").required().ref("region").help("WorldGuard region id."),
                KeySpec.string("world").required().ref("world").help("World of the region.")));

        objective(skyStackSpec("SKYSTACK_ASCEND", "Go up a sky stack",
            "The player goes up into a layer of a sky stack.", SkyStackTraverseEvent.Direction.ASCEND));
        objective(skyStackSpec("SKYSTACK_DESCEND", "Go down a sky stack",
            "The player goes down into a layer of a sky stack.", SkyStackTraverseEvent.Direction.DESCEND));

        objective(ComponentSpec.built("NPC_DIALOGUE", Kind.OBJECTIVE, "Conversation with an NPC",
                "A conversation tree. The options set the path and the next state.", null,
                (p, q, id, c) -> new org.fourz.RVNKQuests.dialogue.GenericNpcDialogueObjective(p, q, id, c))
            .requires(Requirement.NPC)
            .keys(npcKey(), click(),
                KeySpec.string("requires_path").help("The conversation only opens for a player on this branch."),
                KeySpec.string("start").help("Id of the first node. Default: the first node."),
                KeySpec.integer("timeout_seconds").def(120).min(10).help("The conversation closes after this time."),
                KeySpec.number("max_distance").def(8.0).min(0).help("The conversation closes past this distance."),
                KeySpec.of("nodes", KeySpec.OBJECT).required()
                    .help("Node id to {npc: lines, options: [{id, text, if, locked_text, goto, end, sets_path, "
                        + "advance_state, set_flag, clear_flag, give, take}]}.")));

        objective(ComponentSpec.notBuilt("CUSTOM", Kind.OBJECTIVE, "Custom",
            "Not built: the factory makes nothing for it. Do not use it."));

        // ── rewards ─────────────────────────────────────────────────────────────────────────────

        reward(RewardType.EXPERIENCE, RewardSpec.of("EXPERIENCE", "Experience",
                KeySpec.enumOf("value", "points", "levels").help("Mode. The number goes in amount."))
            .amount("How many points or levels.")
            .metadata(KeySpec.enumOf("mode", "points", "levels").help("Overrides the mode in value."))
            .notes("A number in value (old quests) reads as points. The amount column is what is paid."));
        reward(RewardType.ITEM, RewardSpec.of("ITEM", "Item",
                KeySpec.string("value").ref("material").help("Material name."))
            .amount("How many items.")
            .metadata(KeySpec.text("displayName").help("Name of the item."),
                KeySpec.string("lore").help("Lore lines, split at every comma. It needs displayName."),
                KeySpec.bool("dropOnFull").help("true: drop the item when the inventory is full."),
                KeySpec.enumOf("item_source", "preset").help("preset: value is a QuestItem key."))
            .notes("For a named RVNKLore item use LORE_ITEM."));
        reward(RewardType.CURRENCY, RewardSpec.of("CURRENCY", "Currency",
                KeySpec.string("value").help("Currency name. Default: tokens."))
            .amount("How much.")
            .metadata(KeySpec.string("economy").help("Economy to pay into. Default: Vault.")));
        reward(RewardType.PERMISSION, RewardSpec.of("PERMISSION", "Permission",
                KeySpec.string("value").ref("permission").help("Permission node."))
            .metadata(KeySpec.string("permission").ref("permission").help("Overrides value."),
                KeySpec.integer("duration").min(1).help("Seconds. Absent: permanent."),
                KeySpec.string("world").ref("world").help("LuckPerms world context."),
                KeySpec.string("server").help("LuckPerms server context."))
            .notes("Granted through LuckPerms."));
        reward(RewardType.COMMAND, RewardSpec.of("COMMAND", "Console command",
                KeySpec.string("value").help("The command, without the slash."))
            .metadata(KeySpec.bool("asPlayer").help("true: the player runs the command, not the console."))
            .notes("Placeholders: %player%, {uuid}, {amount}.",
                "Refused: a command that contains op, deop, stop or restart."));
        reward(RewardType.TITLE, RewardSpec.of("TITLE", "Title on screen",
                KeySpec.text("value").help("Title text."))
            .metadata(KeySpec.text("subtitle").help("Second line."),
                KeySpec.integer("fadeIn").min(0).help("Ticks."), KeySpec.integer("stay").min(0).help("Ticks."),
                KeySpec.integer("fadeOut").min(0).help("Ticks."),
                KeySpec.string("sound").ref("sound").help("Sound played with the title.")));
        reward(RewardType.QUEST_UNLOCK, RewardSpec.of("QUEST_UNLOCK", "Start another quest", null)
            .metadata(KeySpec.string("questId").required().ref("quest").help("The quest to start."))
            .notes("The prerequisite gate of that quest applies."));
        reward(RewardType.LORE, RewardSpec.of("LORE", "Lore entry",
                KeySpec.string("value").ref("lore_entry").help("Lore entry id."))
            .metadata(KeySpec.string("loreId").ref("lore_entry").help("Lore entry id. quest reward add copies "
                + "value into it."), KeySpec.string("category").help("Lore category.")));
        reward(RewardType.LORE_ITEM, RewardSpec.of("LORE_ITEM", "RVNKLore item",
                KeySpec.string("value").ref("lore_item").help("RVNKLore item name."))
            .amount("How many copies.")
            .metadata(KeySpec.bool("dropOnFull").help("true: drop the item when the inventory is full."))
            .notes("Needs RVNKLore."));
        reward(RewardType.RNG_ITEM, RewardSpec.of("RNG_ITEM", "Random RVNKLore item", null)
            .metadata(KeySpec.string("pool_id").required().ref("rng_pool").help("RVNKLore RNG pool."),
                KeySpec.string("rarity_tier").help("Only this rarity tier."),
                KeySpec.bool("dropOnFull").help("true: drop the item when the inventory is full."))
            .notes("Needs RVNKLore."));
        reward(RewardType.DUNGEON_RESET, RewardSpec.of("DUNGEON_RESET", "Reset a dungeon",
                KeySpec.string("value").ref("dungeon").help("Dungeon id."))
            .requires(Requirement.DUNGEON)
            .notes("A dungeon whose policy refuses quest resets reports REFUSED."));
        reward(RewardType.REGION_FLAG, RewardSpec.of("REGION_FLAG", "Set a region flag",
                KeySpec.string("value").ref("region").help("WorldGuard region id."))
            .requires(Requirement.REGION)
            .metadata(KeySpec.string("world").required().ref("world").help("World of the region."),
                KeySpec.string("flag").required().help("WorldGuard flag name."),
                KeySpec.string("flag_value").required().help("Flag value, or clear to remove the flag.")));
        reward(RewardType.CUSTOM, RewardSpec.of("CUSTOM", "Custom handler", null)
            .metadata(KeySpec.string("handler").required().help("Name of a registered handler."))
            .notes("No handler is registered by default. Do not use it."));
    }

    private static ComponentSpec actionSpec(String type, String label, String help, String materialKey,
                                            GenericActionObjective.Kind kind) {
        List<KeySpec> keys = new ArrayList<>(List.of(
            KeySpec.of(materialKey, KeySpec.STRING).ref("material")
                .help("Material name, or a list of names. Absent: any."),
            KeySpec.of("material", KeySpec.STRING).ref("material").help("Alias of " + materialKey + "."),
            KeySpec.integer("amount").def(1).min(1).help("How many."),
            KeySpec.integer("required_amount").def(1).min(1).help("Alias of amount."),
            KeySpec.string("world").ref("world").help("Only in this world. Absent: any world."),
            KeySpec.string("context_key").def(type.toLowerCase() + "_count")
                .help("Name under which the count is stored.")));
        if (kind == GenericActionObjective.Kind.USE_ITEM) {
            keys.add(KeySpec.enumOf("use", "click", "consume").help("click: a right-click. consume: eat or drink."));
        }
        return ComponentSpec.built(type, Kind.OBJECTIVE, label, help, OBJECTIVE_FOUND,
                (p, q, id, c) -> new GenericActionObjective(p, q, c, kind))
            .feedback().paths()
            .keys(keys.toArray(new KeySpec[0]));
    }

    private static ComponentSpec skyStackSpec(String type, String label, String help,
                                              SkyStackTraverseEvent.Direction direction) {
        return ComponentSpec.built(type, Kind.OBJECTIVE, label, help, OBJECTIVE_FOUND,
                (p, q, id, c) -> new GenericSkyStackObjective(p, q, c, direction))
            .requires(Requirement.SKYSTACK).feedback()
            .keys(KeySpec.string("stack").required().ref("world").help("The sky-stack world group (RVNKWorlds)."),
                KeySpec.string("layer").help("Only this layer. Absent: any layer."));
    }

    private static void trigger(ComponentSpec spec) {
        TRIGGERS.put(TriggerType.valueOf(spec.type()), spec);
    }

    private static void objective(ComponentSpec spec) {
        OBJECTIVES.put(ObjectiveType.valueOf(spec.type()), spec);
    }

    private static void reward(RewardType type, RewardSpec spec) {
        REWARDS.put(type, spec);
    }

    // ── lookups ─────────────────────────────────────────────────────────────────────────────────

    /** The spec of a trigger type, or null when the registry has none (a defect; the unit test fails). */
    public static ComponentSpec trigger(TriggerType type) {
        return TRIGGERS.get(type);
    }

    public static ComponentSpec objective(ObjectiveType type) {
        return OBJECTIVES.get(type);
    }

    public static RewardSpec reward(RewardType type) {
        return REWARDS.get(type);
    }

    /** The trigger spec for a {@code type} value, or null when the name is no trigger type. */
    public static ComponentSpec triggerByName(String name) {
        try {
            return name == null ? null : TRIGGERS.get(TriggerType.valueOf(name));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** The objective spec for an {@code objective_type} value, or null when the name is no objective type. */
    public static ComponentSpec objectiveByName(String name) {
        try {
            return name == null ? null : OBJECTIVES.get(ObjectiveType.valueOf(name));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public static List<KeySpec> commonKeys() {
        return COMMON_KEYS;
    }

    public static List<KeySpec> questKeys() {
        return QUEST_KEYS;
    }

    /**
     * Every key name a component of this type may carry: its id key, its own keys and the common keys
     * that the type supports.
     */
    public static Set<String> allowedKeys(ComponentSpec spec) {
        Set<String> out = new LinkedHashSet<>();
        out.add(spec.kind().idKey());
        for (KeySpec k : spec.keys()) {
            out.add(k.name());
        }
        out.add("advance_state");
        out.add("description");
        out.add("required_state");
        out.add(ON_ADVANCE.name());
        if (spec.supportsWaypoint()) {
            out.add(WAYPOINT.name());
        }
        if (spec.supportsAdvanceFeedback()) {
            for (KeySpec k : FEEDBACK_KEYS) {
                out.add(k.name());
            }
        }
        if (spec.supportsPaths()) {
            for (KeySpec k : PATH_KEYS) {
                out.add(k.name());
            }
        }
        return Collections.unmodifiableSet(out);
    }

    /** The key spec of a component key: the type's own key first, then the common key. */
    public static KeySpec keyOf(ComponentSpec spec, String name) {
        KeySpec own = spec.key(name);
        if (own != null) return own;
        for (KeySpec k : COMMON_KEYS) {
            if (k.name().equals(name)) return k;
        }
        return null;
    }

    // ── the endpoint payload ────────────────────────────────────────────────────────────────────

    /**
     * The payload of {@code GET /quests/schema}.
     *
     * @param pluginVersion the RVNKQuests version
     * @param available     true when the running server meets a requirement
     */
    public static Map<String, Object> toSchema(String pluginVersion, Predicate<Requirement> available) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("schemaVersion", SCHEMA_VERSION);
        Map<String, Object> plugin = new LinkedHashMap<>();
        plugin.put("name", "RVNKQuests");
        plugin.put("version", pluginVersion);
        out.put("plugin", plugin);

        List<Map<String, Object>> states = new ArrayList<>();
        states.add(state(NOT_STARTED, true, 0));
        states.add(state(TRIGGER_FOUND, true, 1));
        states.add(state(QUEST_ACTIVE, true, 2));
        states.add(state(OBJECTIVE_FOUND, true, 3));
        states.add(state(COMPLETED, false, 4));
        states.add(state("ABANDONED", false, -1));
        states.add(state("PAUSED", false, -1));
        out.put("states", states);

        out.put("questKeys", maps(QUEST_KEYS));
        out.put("commonKeys", maps(COMMON_KEYS));

        List<Map<String, Object>> components = new ArrayList<>();
        for (TriggerType t : TriggerType.values()) {
            ComponentSpec spec = TRIGGERS.get(t);
            if (spec != null) components.add(spec.toMap(available));
        }
        for (ObjectiveType t : ObjectiveType.values()) {
            ComponentSpec spec = OBJECTIVES.get(t);
            if (spec != null) components.add(spec.toMap(available));
        }
        out.put("components", components);

        List<Map<String, Object>> rewards = new ArrayList<>();
        for (RewardType t : RewardType.values()) {
            RewardSpec spec = REWARDS.get(t);
            if (spec != null) rewards.add(spec.toMap(available, ONCE));
        }
        out.put("rewards", rewards);
        out.put("placeholders", List.of("%player%", "{uuid}", "{amount}"));
        return out;
    }

    private static Map<String, Object> state(String id, boolean bucket, int order) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", id);
        out.put("bucket", bucket);
        out.put("order", order);
        return out;
    }

    private static List<Map<String, Object>> maps(List<KeySpec> keys) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (KeySpec k : keys) {
            out.add(k.toMap());
        }
        return out;
    }
}
