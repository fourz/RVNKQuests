---
title: Data-Driven Quest Engine
tags: [rvnkquests, engine, reference, quests]
board: rvnkquests
status: active
updated: 2026-10-10
---

# Data-Driven Quest Engine

Complete reference for creating and managing quests via the database without writing Java code.

---

## 1. Overview

RVNKQuests uses a data-driven quest engine built on three cooperating classes:

- `DataDrivenQuest` — extends `AbstractQuest`; reads `state_mapping` from `QuestDTO` metadata to determine which components are active in each state
- `QuestComponentFactory` — creates trigger and objective listener instances from `ObjectiveType` / `TriggerType` + metadata JSON
- `QuestDefinitionSeeder` — seeds the initial built-in quest definitions on first startup; also exposes `reseed()` for forced reload

At startup, `QuestDefinitionSeeder.seedIfNeeded()` inserts the four built-in quests only if the `quest_definitions` table is empty. All subsequent quests are inserted directly into the database. Running `/quest reload reset` re-initializes quest listeners from the current DB state without restarting the server.

**Key guarantee**: No Java code changes are required to create a new quest. Insert rows into `quest_definitions` + `quest_definition_objectives` + `quest_definition_rewards`, run `/quest reload reset`, and the engine picks up the new quest automatically.

---

## 2. State Machine

Every quest goes through a six-state lifecycle defined in `QuestState.java`.

```
NOT_STARTED
    │  trigger fires (player enters proximity, picks up item, etc.)
    ▼
TRIGGER_FOUND
    │  player accepts / quest auto-advances
    ▼
QUEST_ACTIVE
    │  player completes objectives
    ▼
OBJECTIVE_FOUND
    │  final conditions met
    ▼
COMPLETED
    │
    └── (at any active state) player /quest abandon → ABANDONED
```

| State | Meaning |
|---|---|
| `NOT_STARTED` | Quest exists; player has not discovered it |
| `TRIGGER_FOUND` | Player discovered the trigger (mob, item, location) |
| `QUEST_ACTIVE` | Player has accepted the quest and is pursuing objectives |
| `OBJECTIVE_FOUND` | Player located the primary objective |
| `COMPLETED` | All requirements fulfilled; rewards delivered |
| `ABANDONED` | Player abandoned the quest; can restart |

### startQuest() behavior

`QuestManager.startQuest(playerUuid, questId)` sets player state to `QUEST_ACTIVE` directly, bypassing `TRIGGER_FOUND`. This is the code path used by `/quest journal assign` for staff assignment.

### Per-player state cache

`AbstractQuest.stateCache` (`ConcurrentHashMap`) holds one state per player UUID. The cache is populated on player join (`preloadStateForPlayer()`) with an async DB read, defaulting to `NOT_STARTED` if no record exists. It is evicted on quit (`evictStateForPlayer()`). Components read from this cache to determine whether to activate.

---

## 3. Quest Definition Schema

### quest_definitions table

```sql
CREATE TABLE quest_definitions (
    quest_id        VARCHAR(100) PRIMARY KEY,
    name            VARCHAR(200) NOT NULL,
    description     TEXT,
    category        VARCHAR(100),
    repeatable      BOOLEAN NOT NULL DEFAULT FALSE,
    cooldown_minutes INT NOT NULL DEFAULT 0,
    prerequisites   JSON,   -- list of quest_id strings that must be COMPLETED first
    metadata        JSON,   -- contains state_mapping, components, and other engine config
    created_at      TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);
```

### metadata JSON structure

The `metadata` column drives everything. The two required keys are `state_mapping` and `components`.

```json
{
  "state_mapping": {
    "NOT_STARTED":    ["component_id_1"],
    "TRIGGER_FOUND":  ["component_id_2"],
    "QUEST_ACTIVE":   ["component_id_3"],
    "OBJECTIVE_FOUND": ["component_id_4"]
  },
  "components": {
    "component_id_1": { "type": "ENTITY_PROXIMITY", ... },
    "component_id_2": { "objective_type": "KILL", ... },
    "component_id_3": { "objective_type": "COLLECT", ... },
    "component_id_4": { "objective_type": "REACH", ... }
  },
  "start_trigger": "Display name shown in UI"
}
```

`state_mapping` maps each `QuestState` name to a list of component IDs. When the engine activates a state for a player, it instantiates the listed components as Bukkit `Listener` instances.

Components with `"type"` are triggers. Components with `"objective_type"` are objectives.

### notify block (1.1.69, #2266; actionbar keys 1.1.87, #2440)

Optional per-quest control of the start/complete popups, the server-wide completion broadcast and
the actionbar beat lines.

```yaml
metadata:
  notify:
    start_popup: true      # "Quest Started" title + chat line
    complete_popup: true   # "Quest Complete!" title + chat line
    broadcast: false       # "<player> has completed the quest <name>!" to the whole server
    objective_reach: true  # actionbar "✓ Reached: <label>" on a mid-quest beat
    advance_rewards: true  # actionbar summary of delivered on_advance rewards
```

| Key | Default | Effect when `false` |
|---|---|---|
| `start_popup` | `true` | No start title/chat line (from `start()` and from a `WORLD_EVENT` opening beat) |
| `complete_popup` | `true` | No completion title/chat line |
| `broadcast` | `true` | No server-wide completion line for this quest |
| `objective_reach` | `true` | No `✓ Reached: <label>` actionbar line |
| `advance_rewards` | `true` | No actionbar summary of `on_advance` rewards (the rewards are still given) |

**Actionbar beat lines (1.1.87, #2440).**

- **Reach line:** `✓ Reached: <label>`. It goes out when a component's advance commits and the
  advance is a reach beat: the component is not in the `NOT_STARTED` bucket (the start popup
  covers a start), the target is not `COMPLETED` (the completion popup covers it), and the
  component is a place: it has a waypoint, or it is a `REACH` objective or a `LOCATION_PROXIMITY`
  trigger. The label is the waypoint `label`, else the component `description`, else the
  component id made readable (`obj_well_head` becomes `Well head`).
- **Reward line:** a short summary of the `on_advance` rewards that were delivered, for example
  `+10 XP, 1 hook`. `EXPERIENCE` is `+N XP`, `CURRENCY` is `+N coins`, a reward with a
  `description` is `N <description>`, an `ITEM` is `N <item>`. Others are counted (`+1 reward`).
  When none can be described, the line is `Reward received`. A failed delivery sends nothing.
- **Both on one advance:** the reward line arrives a few ticks after the reach line. It is sent as
  one combined line, `✓ Reached: The boss chamber · +10 XP`, so the second line never hides the
  first. Parts of one beat combine for 3 seconds.
- Only a committed advance speaks; a refused one sends nothing. Each party member whose advance
  commits gets their own line. `/quest debug fire` sends the reach line too.
- The player's `objective_complete` preference and the `ACTION_BAR` channel toggle still apply.

- **Defaults are the old behaviour.** No block, a missing key, or a value that is not `true`/`false`
  reads as `true`. `/quest validate` and the load log name a bad key or value.
- **The player's own `/quest prefs` still win for popups.** The block decides only whether the
  notification service is asked; the service still applies the player's opt-out.
- **`quests.announce_completion` stays the master switch.** The broadcast goes out only when it AND
  `notify.broadcast` are true.
- Rewards, the journal and `QuestCompleteEvent` are not affected. Use this for a beat designed to be
  silent (the TFAH spire, #2244).

### quest_definition_objectives table

Holds the human-readable objective list shown in the UI and leaderboard. The engine uses the `metadata.components` entries in `quest_definitions` for actual logic — this table is for display only.

```sql
CREATE TABLE quest_definition_objectives (
    id           INT AUTO_INCREMENT PRIMARY KEY,
    quest_id     VARCHAR(100) NOT NULL,
    objective_id VARCHAR(100) NOT NULL,
    type         VARCHAR(50) NOT NULL,  -- ObjectiveType name
    target       VARCHAR(200),          -- Entity type, item name, etc.
    required_amount INT NOT NULL DEFAULT 1,
    description  TEXT,
    sort_order   INT NOT NULL DEFAULT 0,
    metadata     JSON,
    FOREIGN KEY (quest_id) REFERENCES quest_definitions(quest_id) ON DELETE CASCADE
);
```

### quest_definition_rewards table

```sql
CREATE TABLE quest_definition_rewards (
    id         INT AUTO_INCREMENT PRIMARY KEY,
    quest_id   VARCHAR(100) NOT NULL,
    reward_id  VARCHAR(100) NOT NULL,
    type       VARCHAR(50) NOT NULL,   -- RewardType name
    value      VARCHAR(500),           -- Material name, command string, permission node
    amount     INT NOT NULL DEFAULT 1,
    description TEXT,
    metadata   JSON,
    FOREIGN KEY (quest_id) REFERENCES quest_definitions(quest_id) ON DELETE CASCADE
);
```

---

## 4. Trigger Types

Triggers are components listed under `NOT_STARTED` in `state_mapping`. They listen for world events and advance the player to `TRIGGER_FOUND` (or directly to `QUEST_ACTIVE` for some patterns) when the trigger condition fires.

### LOCATION_PROXIMITY

Player walks within a fixed radius of specified coordinates.

```json
{
  "type": "LOCATION_PROXIMITY",
  "world": "event",
  "x": 150,
  "y": 64,
  "z": -300,
  "radius": 25
}
```

| Field | Type | Description |
|---|---|---|
| `world` | String | World name |
| `x`, `y`, `z` | Number | Centre coordinates |
| `radius` | Number | Trigger radius in blocks |

`advance_message` (and `advance_sound`, `advance_volume`, `advance_pitch`, `advance_feedback`) is
sent only when the advance **commits**. Since 1.1.68 (#1764, #2249) a player that the prerequisite
gate blocks, or whose state already moved, gets no line. Before 1.1.68 the line went out before the
commit, so a blocked player saw it on every step. This applies to every component that takes
`advance_message`.

### PROXIMITY_MOB_SPAWN

A named custom mob spawns near the player. The engine spawns the mob at the nearest safe surface location. Supports detecting pre-existing mobs by name+type on startup (useful after server restarts).

```json
{
  "type": "PROXIMITY_MOB_SPAWN",
  "entity_type": "WANDERING_TRADER",
  "custom_name": "Ashlan the Wanderer",
  "world": "event",
  "radius": 40,
  "context_key": "ashlan_entity",
  "detect_existing": true,
  "beg_on_attack": true,
  "beg_message": "Please, I need your help!",
  "beg_count": 1
}
```

| Field | Type | Description |
|---|---|---|
| `entity_type` | String | Bukkit EntityType name |
| `custom_name` | String | Display name for the spawned mob |
| `world` | String | World to spawn in |
| `radius` | Number | Spawn radius around player |
| `context_key` | String | Optional — stores the spawned entity reference for later use by other components |
| `context_location_key` | String | Optional — stores the spawn location in runtime context |
| `detect_existing` | Boolean | If `true`, scans loaded entities on activation to adopt pre-existing matching mobs |
| `beg_on_attack` | Boolean | Mob sends `beg_message` and is knocked back on hit instead of dying |
| `beg_message` | String | Message sent when mob is attacked |
| `beg_count` | Integer | Number of attacks before beg behaviour stops |
| `interact_book` | String | Lore book ID given when player right-clicks the mob |

### ENTITY_PROXIMITY

Player approaches any entity of a given type within a radius. No custom mob spawn — the entity must already exist in the world.

```json
{
  "type": "ENTITY_PROXIMITY",
  "entity_type": "ELDER_GUARDIAN",
  "world": "event",
  "radius": 50
}
```

| Field | Type | Description |
|---|---|---|
| `entity_type` | String | Bukkit EntityType name |
| `world` | String | World to scan |
| `radius` | Number | Detection radius in blocks |

### ITEM_DISCOVERY

Player picks up or holds a named item. It fires on any of these (#2461):

- the player picks the item up off the ground;
- the player closes a chest or other inventory with the item in their inventory (a chest take);
- the player switches the hotbar onto the item;
- the player right-clicks with the item in the main hand.

Only the right-click tells the player about a wrong beat. The other paths stay silent at a wrong
beat. A player who already carries the item when the beat opens gets it on the next of these
actions, not at once.

```json
{
  "type": "ITEM_DISCOVERY",
  "item_type": "WRITTEN_BOOK",
  "item_name": "The First City Prophecy",
  "world": "event"
}
```

| Field | Type | Description |
|---|---|---|
| `item_type` | String | Bukkit Material name |
| `item_name` | String | Text the item's display name must contain (colour codes stripped). `custom_name` is the preferred alias. |
| `world` | String | Restricts to this world if set |

### STRUCTURE_INTERACT

Player right-clicks a specific block type to trigger the quest.

```json
{
  "type": "STRUCTURE_INTERACT",
  "block_type": "LECTERN",
  "world": "event",
  "x": 0,
  "y": 65,
  "z": 0,
  "radius": 2
}
```

| Field | Type | Description |
|---|---|---|
| `block_type` | String | Bukkit Material name |
| `world` | String | World to restrict to |
| `x`, `y`, `z` | Number | Optional — restrict to specific coordinates |
| `radius` | Number | Optional — tolerance radius around coordinates |

`STRUCTURE_INTERACT` is item-state-unaware — any right-click on the block fires it. For book-aware
lectern interactions, use the `LECTERN_BOOK_*` triggers below.

---

### Lectern book triggers — `LECTERN_BOOK_ON`, `LECTERN_BOOK_IN_HAND`, `LECTERN_BOOK_REMOVED`

Three variants that match a **specific book** at a lectern, for quest-giver / activation / relic
mechanics. All three share the same book-matching and config; they differ only in the interaction.

| Type | Fires when | Event |
|---|---|---|
| `LECTERN_BOOK_ON` | player right-clicks a lectern that **already has** the book on it (read) | `PlayerInteractEvent` |
| `LECTERN_BOOK_IN_HAND` | player right-clicks a lectern while **holding** the book (place) | `PlayerInteractEvent` |
| `LECTERN_BOOK_REMOVED` | player **takes** the book off a lectern | `PlayerTakeLecternBookEvent` |

```json
{
  "type": "LECTERN_BOOK_REMOVED",
  "world": "alphac",
  "book_name": "Welcome to Alpha Centauri",
  "advance_state": "COMPLETED"
}
```

| Field | Type | Description |
|---|---|---|
| `world` | String | **Required.** World the lectern must be in. |
| `book_name` | String | Display name to match — the **anvil/custom name** (`ItemMeta.getDisplayName()`), *not* the signed book title. Color codes are stripped before comparison. |
| `lore_book_id` | String | RVNKLore item name from the item's PDC tag (preferred; requires RVNKLore). Exactly one of `book_name` or `lore_book_id` is required. |
| `required_state` | String | Player state that allows the trigger. Default `NOT_STARTED`. |
| `advance_state` | String | State to advance to on match. Default `TRIGGER_FOUND`. |
| `cancel_interaction` | Boolean | `LECTERN_BOOK_ON` only — cancel the lectern-open event. Default `false`. |
| `debug` | Boolean | When `true`, logs an author-facing diagnostic **at WARNING** for every candidate interaction, naming which gate stopped it (world / book / state) and showing seen-vs-expected book. Default `false`. Set it while wiring a trigger, then remove it. |

> **Matching gotcha:** `book_name` matches the item **display name** (an anvil rename or a `custom_name`
> component), not the written-book title. A book titled "Arcology" but renamed to "Welcome" matches
> `book_name: "Welcome"`. If a trigger silently never fires, set `"debug": true` — without it a
> wrong-world interaction and a name mismatch produce identical silence, and the diagnostic is
> suppressed entirely on a server running at the default WARNING log level unless `debug` forces it.

---

### NPC_INTERACT

*(1.1.66, #2214)* Player clicks an NPC that carries an **RVNK key**. The quest references the key,
never a Citizens numeric id. Staff attach the key with `/rvnk npc tag <key> [npcId]` (RVNKCore
1.5.99-alpha+). RVNKQuests listens to RVNKCore's `RvnkNpcInteractEvent` and has no Citizens
dependency.

```json
{
  "type": "NPC_INTERACT",
  "npc_key": "archivist",
  "click": "right",
  "advance_state": "QUEST_ACTIVE"
}
```

| Field | Type | Description |
|---|---|---|
| `npc_key` | String | **Required.** RVNK key, `[a-z0-9_-]{1,48}`. Any case; compared case-insensitively. |
| `click` | String | `right` (default), `left` or `any`. A left click is an attack, so `right` is the default. |
| `required_state` | String | Default `NOT_STARTED`. The `state_mapping` bucket overrides it (#1764). |
| `advance_state` | String | Default `TRIGGER_FOUND`. Use `QUEST_ACTIVE` to start the quest on the click. |
| `description` | String | Optional. Text for `%rvnkquests_active_objective%`. |

Eligibility is the same as every other trigger: the state gate, then `advanceStateForPlayer`, which
applies the prerequisite gate on `NOT_STARTED -> TRIGGER_FOUND`. A completed quest (including a
repeatable quest in its cooldown) is not `NOT_STARTED`, so the trigger does not offer it again.

An invalid or missing `npc_key` logs a warning that names the quest and leaves the component inert;
the quest still loads. `/quest component add` rejects it. A few seconds after quests load, every
NPC key is checked against RVNKCore's `INpcService`: a key no NPC carries gets a warning naming the
quest. With no NPC provider (no Citizens), one warning is logged instead of one per component.

### REGION_ENTER

*(1.1.92, #2703)* Player steps into a **WorldGuard region**. RVNKQuests reads the region through
RVNKCore's `IRegionService` (RVNKCore 1.5.100-alpha+) and never names WorldGuard itself, so
WorldGuard stays a soft dependency. The same type works as an objective (`objective_type:
REGION_ENTER`); only the default states differ.

```yaml
trig_gate:
  type: REGION_ENTER
  region: lanternfall_gate
  world: world
  advance_state: QUEST_ACTIVE
```

| Field | Type | Description |
|---|---|---|
| `region` | String | **Required.** WorldGuard region id. Any case; WorldGuard stores ids lower-case. |
| `world` | String | **Required.** The world the region is in. |
| `required_state` | String | Default `NOT_STARTED` (trigger) or `QUEST_ACTIVE` (objective). The `state_mapping` bucket overrides it (#1764). |
| `advance_state` | String | Default `TRIGGER_FOUND` (trigger) or `OBJECTIVE_FOUND` (objective). |
| `description`, `advance_message`, `on_advance`, `waypoint` | | As for every component. |

- **Inside, not crossing.** It fires on the first block step or teleport that ends inside the
  region while the player is in `required_state`. A player who already stands inside when the state
  arrives fires on the next step. A refused advance (prerequisite gate) re-arms after 10 seconds, or
  at once when the player leaves the region, as `LOCATION_PROXIMITY` does (#1938).
- **Box.** The region's box is read from `IRegionService.info` and kept for 30 seconds, so a
  `/rvnk region define` that moves the region is picked up without a reload. A polygon region is
  matched on its bounding box. The global region has no box and never fires.
- **No WorldGuard.** The factory skips the component with a warning naming the quest (`REGION_ENTER
  disabled - WorldGuard not installed`), like the dungeon components. A region that is not defined
  leaves the component inert and logs one warning.
- **Preflight** (`/quest debug preflight <id>`) reports a blocker when the region is not defined:
  `REGION_ENTER region 'x' is not defined in 'world' - /rvnk region define ...`.

Define a region from the console with RVNKCore (no WorldEdit selection needed):
`rvnk region define <id> <world> <x1> <y1> <z1> <x2> <y2> <z2> [flag=value ...]`.

---

### Wrong-beat lines (`out_of_order_feedback`)

`ITEM_DISCOVERY`, `STRUCTURE_INTERACT` and the `INTERACT` objective answer a deliberate click at the
wrong beat with a line, so a quest the player is already on does not look broken. A player at
`NOT_STARTED` hears nothing (no hint of hidden content), and so does a player at `ABANDONED` or
`PAUSED`. Movement components never send these lines.

| Key | Default | Use |
|---|---|---|
| `out_of_order_feedback` | `true` | `false` turns both lines off for this component |
| `out_of_order_message` | `&7Nothing here answers you - not yet.` | The player has not reached this beat |
| `already_past_message` | `&7Whatever was here, you have already taken it.` | The player is past this beat |
| `out_of_order_cooldown_ms` | `20000` | Gap per player between two lines |

An empty string silences one line and keeps the other. Set `already_past_message: ''` when the
player is expected to click again after the beat: a lectern they may read twice, or an item they keep
using after the hand-in. On RVNK Event (2026-12-19) the default line fired after the lodestone-key
hand-in (`tfah_worldforge_aether`) and on a second read of the Zeal arrival lectern
(`tfah_zeal_arrival`), and read as if something had been taken (#2696, #1886).

## 5. Objective Types

Objectives are components listed under `TRIGGER_FOUND`, `QUEST_ACTIVE`, or `OBJECTIVE_FOUND` in `state_mapping`. All objectives share the fields `required_state` (the state in which the objective is active) and `advance_state` (the state to transition to on completion).

### on_advance — give on advance (any trigger or objective, 1.1.69, #2267)

A component can give rewards when **its own advance commits**, not only at quest completion. The
list holds entries of the existing reward types (section 6). A lore item by name is a `COMMAND`
entry, as in the example.

```yaml
obj_gold_door:
  objective_type: INTERACT
  block_type: GOLD_BLOCK
  world: sotw_city
  x: 120
  y: 64
  z: -40
  advance_state: OBJECTIVE_FOUND
  on_advance:
  - reward_id: a_key
    type: COMMAND
    value: lore item give %player% Lodestone Key
  - reward_id: b_xp
    type: EXPERIENCE
    amount: 25
```

| Entry key | Description |
|---|---|
| `reward_id` | Optional. Sort key; default `<component>_NN` from the list position |
| `type` | **Required.** A `RewardType`: `ITEM`, `COMMAND`, `EXPERIENCE`, `LORE_ITEM`, ... |
| `value`, `amount`, `description`, `metadata` | As for a completion reward |
| `once` | Optional. `server` = only the first player on the server gets it (section 6) |

- **When:** at the commit point that `advance_message` uses (`tryAdvanceStateForPlayer`, #2249).
  A refused advance (prerequisite gate, monotonic guard, state already moved) gives nothing.
- **Once per player per transition.** The commit is the guard: the per-player write chain makes
  the state change atomic, so a second fire of the same component finds the state already moved
  and cannot commit again. A repeatable quest gives the list again on the next run, like its
  completion rewards. A party member whose fan-out advance commits gets the list too.
- **Order:** sorted by `reward_id`, then delivered through `RewardServiceImpl`, which applies the
  same stable processor-priority sort as completion rewards.
- **The player must be online** when the advance commits; an offline player gets nothing, and a
  warning is logged.
- **Storage:** the list is part of the component config in `quest_definitions.metadata`, so
  `/quest import` and `/quest export` carry it with no schema change. A map keyed by reward id
  (the shape of `rewards:`) is accepted too.
- `/quest debug fire` runs the component's `on_advance` on commit, so it can be QA'd from console.
- When the advance also completes the quest, the completion side effects run first.

### waypoint — objective waypoints (any trigger or objective, 1.1.70, #2264)

A component can carry a `waypoint`: where the player should go while that component is active. The
player sees it on a bossbar (label, distance, an arrow from their facing), on their compass, or as a
short particle trail. It works from any world: in the wrong world the bar names the target's world.

```yaml
metadata:
  waypoints: auto                # optional, default off (see Auto mode)
  components:
    obj_lodestone_key:
      objective_type: INTERACT
      block_type: LODESTONE
      advance_state: OBJECTIVE_FOUND
      waypoint:
        world: sotw_sky_0
        x: -421
        y: 98
        z: 19
        label: The gold door     # optional
        style: bossbar           # bossbar (default) | compass | particles
```

| Key | Default | Description |
|---|---|---|
| `world` | — | **Required.** Target world name (any case) |
| `x`, `y`, `z` | — | **Required.** Target block |
| `label` | component `description`, then the component id | Text on the bar |
| `style` | `bossbar` | `bossbar`, `compass` or `particles` |

**Which waypoint the player sees**

1. **Active set:** the components in `state_mapping` for the player's current state that have a
   waypoint, in `state_mapping` order.
2. **Shown:** the nearest of those in the player's world (straight-line distance). If none is in the
   player's world, the first of the set.
3. **One tracked quest per player.** Starting a quest that has a waypoint (a commit from
   `NOT_STARTED`) tracks it when nothing else is tracked. `/quest track <quest_id>` switches;
   `/quest track off` stops. The tracked quest is saved in `quest_player_preferences`
   (`tracked_quest`) and survives relog. Completing, abandoning or resetting the quest untracks it.
4. A state with no waypoint shows nothing; the quest stays tracked.

**Styles**

| Style | Same world | Other world |
|---|---|---|
| `bossbar` | `<label> - <N>m <arrow> [<height tag>]`; progress `1 - min(1, dist / startDist)` | `<label> - in <world display name>` |
| `compass` | Holding a compass (either hand): the compass points at the target and the bar hides. Not holding one: the bar | The bar |
| `particles` | The bar. The author marks the trail as the aid: `/quest track <id> --trail` | The bar |

- **Arrow:** one of `↑ ↗ → ↘ ↓ ↙ ← ↖` (8 sectors of 45 degrees, ahead = `↑`), from the player's yaw
  to the target. `↕` when the target is within one block horizontally (straight above or below).
- **Height tag (1.1.87, #2440):** when the target's y differs from the player's (feet) y by more
  than 4 blocks, the title adds `▲<gap>` (target above) or `▼<gap>` (target below) after the arrow,
  in aqua. The gap is the rounded absolute difference, so the tag starts at 5. Within 4 blocks there
  is no tag. Example: `The boss chamber - 31m ↗ ▼120`. The distance stays the straight-line one.
- **startDist** is captured on the first update in the target's world after tracking starts or the
  target changes. `/quest track` on the quest already tracked keeps it, so progress does not drop
  to 0 (#2440). When the quest has moved to another objective, the new target resets it.
- **World display name:** from RVNKWorlds (`display_names` in its worlds.yml) through the RVNKCore
  `IRVNKWorldsApiService`, cached and refreshed at most once a minute on a miss. Without RVNKWorlds,
  the world name.
- **Compass:** `Player.setCompassTarget` turns a normal compass only, same world only (vanilla
  limit). A lodestone compass keeps pointing at its lodestone. Untracking or a new target gives the
  compass its world spawn back.
- **Trail (`--trail`, any style):** gold dust along the first 9 blocks toward the target, every
  10 ticks for 5 seconds, sent only to that player. Same world only.

**Auto mode.** `metadata.waypoints: auto` gives each `LOCATION_PROXIMITY` trigger and `REACH`
objective that has no `waypoint` block one from its own `world/x/y/z`, with the component defaults
(world `world`, y 64; `x` and `z` must be set). A `REACH` with `context_location_key` is skipped.
A `BLOCK_STATE` objective takes the block of its first check (#2389).
`waypoint: off` opts one component out. **Auto is off by default**, so a quest that does not ask for
it gets no waypoint it did not author.

**Player switch.** `/quest prefs waypoints <on|off>` (default on, key `waypoints_enabled`). Off hides
every bar and keeps the tracked quest.

**Runtime.** One repeating task every 10 ticks, online tracked players only. It reads memory only:
the tracker, the quest's waypoint sets (computed once at quest load), and the quest's per-player
state cache. Prefs and the tracked quest load asynchronously on join. Until they load, the bar
shows nothing (#2440), so a player with waypoints off never sees a bar at join. The bar title is
rebuilt only when the whole metres, the arrow or the height tag change. The bar is removed on complete, abandon, reset, a state
without a waypoint, `/quest track off`, `prefs waypoints off`, quit and plugin disable.

**Storage and validation.** The block is part of the component config in
`quest_definitions.metadata`; `/quest import` and `/quest export` carry it with no schema change. A
bad block (no world, a missing coordinate, not a map, an unknown style) is listed by `/quest validate`
and the load log; that component has no waypoint and the quest still loads. Quests without a
`waypoint` block and without `waypoints: auto` behave exactly as before.

### KILL

Kill entities by type. Supports filtering by custom name to restrict tracking to quest mobs.

```json
{
  "objective_type": "KILL",
  "entity_type": "ZOMBIE",
  "custom_name": "Undead Bounty",
  "required_kills": 3,
  "quest_mob_only": true,
  "required_state": "QUEST_ACTIVE",
  "advance_state": "COMPLETED"
}
```

| Field | Type | Description |
|---|---|---|
| `entity_type` | String | Bukkit EntityType name |
| `custom_name` | String | Optional — only count kills of this named mob |
| `required_kills` | Integer | Number of kills required |
| `quest_mob_only` | Boolean | If `true`, only count mobs spawned by the quest engine |
| `sets_path` | String | Optional — records this path label in `quest_progress.path_choice` (XOR branching) |

### COLLECT

Gather items. Items can be consumed on collection. Optionally restricts the collection zone to coordinates.

```json
{
  "objective_type": "COLLECT",
  "items": {
    "SOUL_TORCH": 4,
    "GHAST_TEAR": 1
  },
  "consume": true,
  "world": "event",
  "x": 250,
  "y": 65,
  "z": -350,
  "radius": 10,
  "required_state": "QUEST_ACTIVE",
  "advance_state": "OBJECTIVE_FOUND"
}
```

| Field | Type | Description |
|---|---|---|
| `items` | Object | Map of `Material: count` pairs |
| `consume` | Boolean | If `true`, items are removed from inventory on collection |
| `world` | String | Optional — world restriction |
| `x`, `y`, `z`, `radius` | Number | Optional — restrict collection to this zone |

**Note**: Only the `items` map format is supported — there is no `item_type`/`required_amount` shorthand. Always use `"items": {"MATERIAL_NAME": count}`.

Material names must match Bukkit's `Material` enum for the server's MC version. Common names that changed in 1.13+:
- `WRITABLE_BOOK` (was `BOOK_AND_QUILL`)
- `WRITTEN_BOOK` (unchanged)

### CRAFT, MINE, PLACE, USE_ITEM

*(1.1.92, #1655)* Count a vanilla action until it reaches `amount`. Before 1.1.92 these four types
were declared but built nothing: a quest that named one loaded and never advanced.

```yaml
obj_planks:
  objective_type: CRAFT
  item: OAK_PLANKS
  amount: 8
obj_quarry:
  objective_type: MINE
  block: [STONE, DEEPSLATE]
  amount: 20
  world: world
obj_signal:
  objective_type: USE_ITEM
  item: FIREWORK_ROCKET
  amount: 3
```

| Field | Type | Description |
|---|---|---|
| `item` (CRAFT, USE_ITEM) / `block` (MINE, PLACE) | String or list | Bukkit `Material` name(s); `minecraft:` ids work. `material` is accepted for every type. Omitted: any material counts. An unknown name fails the component (`quest component add` rejects it). |
| `amount` | Integer | How many; default 1. `required_amount` is accepted too. |
| `world` | String | Optional. Count only in this world. |
| `use` | String | USE_ITEM only. `click` (default): a right-click with the item, on air or a block. `consume`: eating or drinking it. |
| `required_state` / `advance_state` | String | Defaults `QUEST_ACTIVE` / `OBJECTIVE_FOUND`, as for KILL. |
| `context_key` | String | Runtime context key for the count; default `<type>_count`. |
| `requires_path`, `sets_path` | String | XOR branching, as for KILL. |

What counts:

| Type | Event | Counts |
|---|---|---|
| `CRAFT` | `CraftItemEvent` | The result's stack size. A shift-click counts as many crafts as the scarcest ingredient allows (a full inventory can make fewer). |
| `MINE` | `BlockBreakEvent` | One per block broken, by its block type. Blocks the player placed count too. |
| `PLACE` | `BlockPlaceEvent` | One per block placed, by the **placed block** type (wheat seeds place `WHEAT`). |
| `USE_ITEM` | `PlayerInteractEvent` / `PlayerItemConsumeEvent` | One per right-click with the item (`click`), or one per item eaten or drunk (`consume`). |

Cancelled events never count (WorldGuard, a protected block). Counts are per player and in memory,
like KILL: a restart, `/quest reload` or a quit starts them again, and so does any action while the
player is out of `required_state`.

### REACH

Player walks to a location. The target can be fixed coordinates or a runtime context location set by a trigger.

Fixed coordinates:

```json
{
  "objective_type": "REACH",
  "world": "event",
  "x": 0,
  "y": 64,
  "z": 0,
  "radius": 10.0,
  "required_state": "OBJECTIVE_FOUND",
  "advance_state": "COMPLETED"
}
```

Context location (coordinates stored by trigger at runtime):

```json
{
  "objective_type": "REACH",
  "context_location_key": "portal_location",
  "radius": 5.0,
  "required_state": "OBJECTIVE_FOUND",
  "advance_state": "COMPLETED"
}
```

| Field | Type | Description |
|---|---|---|
| `context_location_key` | String | Runtime context key set by a trigger component |
| `world`, `x`, `y`, `z` | Number | Fixed target coordinates (used when no context key) |
| `radius` | Number | Arrival tolerance in blocks |

### INTERACT

Player right-clicks a block type. Optionally restricts to specific coordinates.

```json
{
  "objective_type": "INTERACT",
  "block_type": "SOUL_CAMPFIRE",
  "world": "event",
  "x": 400,
  "y": 63,
  "z": -500,
  "radius": 3,
  "required_count": 1,
  "required_state": "OBJECTIVE_FOUND",
  "advance_state": "COMPLETED"
}
```

| Field | Type | Description |
|---|---|---|
| `block_type` | String | Bukkit Material name |
| `world` | String | Optional world restriction |
| `x`, `y`, `z`, `radius` | Number | Optional coordinate restriction |
| `required_count` | Integer | Number of interactions required (default 1) |

### TALK_TO

*(1.1.66, #2214 — the one-click subset of #1018)* Player clicks the NPC with this RVNK key while the
objective is active. It completes like every generic objective: `advanceStateForPlayer` to
`advance_state`. Rewards, the completion notice and `QuestCompleteEvent` fire inside
`AbstractQuest` when that reaches `COMPLETED`. Dialogue trees, choices and `/quest reply` stay in
#1018.

```json
{
  "objective_type": "TALK_TO",
  "npc_key": "courier",
  "advance_state": "COMPLETED",
  "description": "Find the courier and pass on the archivist's message"
}
```

| Field | Type | Description |
|---|---|---|
| `npc_key` | String | **Required.** RVNK key, as on `NPC_INTERACT`. |
| `click` | String | `right` (default), `left` or `any`. |
| `required_state` | String | Default `QUEST_ACTIVE`; the `state_mapping` bucket overrides it. |
| `advance_state` | String | Default `OBJECTIVE_FOUND`. Use `COMPLETED` to finish the quest. |
| `requires_path` / `sets_path` | String | Optional branching, as on `INTERACT`. |
| `description` | String | Optional. Text for `%rvnkquests_active_objective%`; default `Talk to <npc_key>`. |

### DELIVER

*(1.1.81, #2390)* The player right-clicks the NPC with this RVNK key while holding the right item
in the **main hand**. The item is taken and the step advances. It listens to RVNKCore's
`RvnkNpcInteractEvent`, like `TALK_TO`; there is no Citizens dependency.

- **Taken only on commit.** The item is taken after `ComponentAdvance.tryAdvance` returns `true`. A
  refused advance (prerequisite gate, monotonic guard, a failed write) takes nothing.
- **Once per click.** One click makes at most one delivery, across every `DELIVER` that hears it.
  A second click while the first advance is in flight is ignored. Only the main hand is read.
- **Wrong item, too few, or an empty hand:** the item is kept and nothing advances. With
  `wrong_item_message`, the NPC says that line instead of its usual dialogue line. It goes through
  `NpcInteractionCoordinator`, so the click still gives one line. Without it, the click gives the
  usual `npc_<key>_active` line.
- **The wrong beat** (the player is not in `required_state`) does nothing, and sends no message.

Example: the player hands a ledger book to the outpost guide.

```yaml
state_mapping:
  QUEST_ACTIVE: [obj_hand_in_ledger]
components:
  obj_hand_in_ledger:
    objective_type: DELIVER
    npc_key: guide_outpost
    item_type: WRITTEN_BOOK
    custom_name: Outpost Ledger        # colour codes ignored; "contains" match
    # lore_item_id: 42                 # or the RVNKLore item (number = id, text = item name)
    amount: 1
    advance_state: COMPLETED
    description: Bring the ledger to the outpost guide
    wrong_item_message: "&7That is not the ledger. Find the book with the outpost seal."
```

| Field | Type | Description |
|---|---|---|
| `npc_key` | String | **Required.** RVNK key, as on `NPC_INTERACT`. An invalid key makes the component inert with a warning; `/quest component add` rejects it. |
| `item_type` | String | Material, `WRITTEN_BOOK` or `minecraft:written_book`. |
| `custom_name` / `item_name` | String | Display name. Colour codes and the Paper JSON quotes are stripped from both sides; the item name must **contain** this text (the `ITEM_DISCOVERY` rule). |
| `lore_item_id` | Number or String | RVNKLore item. A number matches the `rvnklore:lore_item_id` INTEGER tag; text matches the `rvnklore:lore_item_name` STRING tag, case ignored. The numeric id differs between server databases, so prefer the name for a quest that ships to several tiers. |
| `amount` | Integer | Items taken, default 1, at least 1. The main-hand stack must hold that many. |
| `click` | String | `right` (default), `left` or `any`. |
| `wrong_item_message` | String | Optional NPC line for a click at this beat with the wrong item. `&` colour codes allowed. |
| `required_state` / `advance_state` | String | Defaults `QUEST_ACTIVE` / `OBJECTIVE_FOUND`; the `state_mapping` bucket overrides `required_state`. |
| `requires_path` / `sets_path` | String | Optional branching, as on `INTERACT`. |
| `description` | String | Optional. Text for `%rvnkquests_active_objective%`; default `Deliver to <npc_key>`. |
| `on_advance`, `waypoint` | | As on every component. `waypoints: auto` does not derive a point from the NPC. |

At least one of `item_type`, `custom_name`/`item_name`, `lore_item_id` is required, and every one
given must match. No item key, an unknown `item_type`, or `amount` below 1 fails construction:
`/quest validate` reports the quest INVALID and `/quest component add` rejects it. The lore tags
are read from the item's PersistentDataContainer by key, so RVNKQuests needs no RVNKLore class for
this. If the player moves the item between the click and the commit, the same number of matching
items is taken from the rest of the inventory; if too few are left, a warning is logged.

### NPC_DIALOGUE

*(1.1.94, #2702)* A conversation with the NPC with this RVNK key: NPC lines and clickable replies,
chosen with `/quest say`. A reply can branch the quest, set or clear per-player flags, give and take.
Full reference: section 13, [NPC conversations with choices](#npc-conversations-with-choices-npc_dialogue-1194-2702).

### BLOCK_STATE

*(1.1.80, #2389)* Completes when **every** block check matches at the same time. Built for lever
and switch puzzles, but any BlockData property works: `powered`, `open`, `facing`, `power`, `lit`.
The engine reads the property names from `BlockData.getAsString()`
(`minecraft:lever[face=wall,facing=north,powered=true]`), so no block needs its own code.

It evaluates on events, not on a poll. A right-click on a target block credits that player. A
redstone change within one block of a target (a lever, a door half, a lamp) credits every player in
the objective's state within `radius` of the first check. Both run one tick later, after the block
has changed, and all events in one tick share one evaluation. The wrong combination does nothing:
there is no message and no state change.

Example: a 3-lever puzzle. The left and right levers must be on, the middle one off.

```yaml
state_mapping:
  QUEST_ACTIVE: [obj_lever_puzzle]
components:
  obj_lever_puzzle:
    objective_type: BLOCK_STATE
    description: Set the three levers of the gate
    world: outpost                 # default for checks without their own world
    radius: 16                     # redstone credit radius (default 16)
    advance_state: OBJECTIVE_FOUND
    advance_message: "&7Somewhere below, a bolt slides back."
    checks:
      - {x: 120, y: 65, z: -40, block: LEVER, state: {powered: true}}
      - {x: 122, y: 65, z: -40, block: LEVER, state: {powered: false}}
      - {x: 124, y: 65, z: -40, block: LEVER, state: {powered: true}}
```

| Field | Type | Description |
|---|---|---|
| `checks` | List | **Required**, not empty. Each check has `world`, `x`, `y`, `z`, an optional `block` and a `state` map. |
| `checks[].world` | String | World of the block. Falls back to the component `world`. One of the two is required. |
| `checks[].x`, `y`, `z` | Number | **Required** block coordinates. |
| `checks[].block` | String | Optional material (`LEVER` or `minecraft:lever`). Omit it to accept any block. |
| `checks[].state` | Map | Property to value, e.g. `powered: true`, `open: true`, `facing: north`. Case does not matter. A property the block does not have never matches. |
| `radius` | Number | Players credited for a redstone change with no player (default 16). |
| `required_state` / `advance_state` | String | Defaults `QUEST_ACTIVE` / `OBJECTIVE_FOUND`; the `state_mapping` bucket overrides `required_state`. |
| `requires_path` / `sets_path` | String | Optional branching, as on `INTERACT`. |

A check needs `block`, `state` or both. A check with no world, a missing or non-numeric coordinate,
an unknown block, or neither `block` nor `state` fails construction: `/quest validate` reports the
quest INVALID and `/quest component add` rejects it. A check in an unloaded chunk does not match.
`BlockPhysicsEvent` is not used, so a block changed by a plugin or by `/setblock` is seen only at the
next interact or redstone change near a target.

### ENCOUNTER

Spawns a group of named mobs at coordinates when the player enters a trigger radius. The player must kill all spawned mobs to complete the objective.

```json
{
  "objective_type": "ENCOUNTER",
  "entity_type": "SKELETON",
  "spawn_count": 3,
  "required_kills": 3,
  "custom_name": "Test Revenant",
  "world": "event",
  "x": 0,
  "y": 64,
  "z": 0,
  "trigger_radius": 15,
  "spawn_radius": 5,
  "prevent_infighting": true,
  "block_portals": false,
  "required_state": "QUEST_ACTIVE",
  "advance_state": "OBJECTIVE_FOUND"
}
```

| Field | Type | Description |
|---|---|---|
| `entity_type` | String | Bukkit EntityType name |
| `spawn_count` | Integer | Number of mobs to spawn |
| `required_kills` | Integer | Kills needed (usually equals `spawn_count`) |
| `custom_name` | String | Display name for spawned mobs |
| `x`, `y`, `z` | Number | Encounter centre coordinates |
| `trigger_radius` | Number | Player must enter this radius to activate the spawn |
| `spawn_radius` | Number | Mobs spawn within this radius of the centre |
| `prevent_infighting` | Boolean | Mobs will not attack each other |
| `block_portals` | Boolean | Prevent portal use in the encounter zone |
| `context_location_key` | String | Alternative to fixed coords — read location from runtime context |

**Who gets kill credit (1.1.84, #2067).** Each player who enters the trigger radius gets their own wave, and every mob belongs to the player it was spawned for (the owner). A mob's death counts for its owner only when:

- the owner killed it, or
- a member of the owner's quest party killed it, or
- it died without a player killer (lava, a fall, a golem) while the owner was still engaged near it (`credit_radius`, #1904).

Any other player kill gives no credit to anyone. This includes a player who already finished the encounter. Before 1.1.84 every player kill counted for the owner, so a bystander could clear another player's wave. A dead mob still leaves the owner's wave either way. When the whole wave is gone without enough credit, the encounter resets, and the owner's next approach spawns a new wave. A quest mob that belongs to no live wave of the encounter credits nobody.

### DISCOVER

Player finds a structure identified by block material composition within a detection radius.

```json
{
  "objective_type": "DISCOVER",
  "world": "event",
  "detection_radius": 30,
  "detection_materials": "PRISMARINE,PRISMARINE_BRICKS,DARK_PRISMARINE,SEA_LANTERN",
  "min_blocks": 5,
  "required_state": "QUEST_ACTIVE",
  "advance_state": "OBJECTIVE_FOUND"
}
```

| Field | Type | Description |
|---|---|---|
| `world` | String | World to scan |
| `detection_radius` | Number | Block scan radius around player |
| `detection_materials` | String | Comma-separated list of Bukkit Material names |
| `min_blocks` | Integer | Minimum matching blocks required to count as discovered |

### REGION_ENTER (objective)

The objective form of the [REGION_ENTER trigger](#region_enter): `objective_type: REGION_ENTER`,
same `region` and `world`, defaults `required_state: QUEST_ACTIVE` and
`advance_state: OBJECTIVE_FOUND` (#2703).

### SKYSTACK_ASCEND / SKYSTACK_DESCEND

*(1.1.92, #2704)* Player climbs up (`SKYSTACK_ASCEND`) or falls down (`SKYSTACK_DESCEND`) one layer of
an RVNKWorlds sky stack.

```yaml
obj_climb:
  objective_type: SKYSTACK_ASCEND
  stack: hallow          # the sky-stack world group
  layer: 1               # optional: arrive in hallow_sky_1
  advance_state: OBJECTIVE_FOUND
```

| Field | Type | Description |
|---|---|---|
| `stack` | String | **Required.** The RVNKWorlds world group that holds the stack (`/world group list`). Any case. |
| `layer` | String/Integer | Optional. The layer the player **arrives in**: a number `n` (the world ending in `_sky_<n>`; 0 is just above the ground), `ground` (the plain overworld), `deep_<n>` (the world ending in `_deep_<n>`), or an exact world name. Omitted: any layer. |
| `required_state` | String | Default `QUEST_ACTIVE`. |
| `advance_state` | String | Default `OBJECTIVE_FOUND`. |
| `description`, `advance_message`, `on_advance`, `waypoint` | | As for every component. |

- **How it hears the move.** RVNKWorlds fires `PlayerSkyStackAscendEvent` / `PlayerSkyStackDescentEvent`
  just before it moves a player between layers: an ascent when a block is placed at the build ceiling
  or a flying player passes it, a descent when a player falls below Y -32 of a sky layer or places a
  block in the floor band. RVNKQuests does not compile against RVNKWorlds; a small relay
  (`SkyStackBridge`) listens to those two events by class name at MONITOR and fires RVNKQuests' own
  `SkyStackTraverseEvent`. A cancelled RVNKWorlds event never reaches the objective.
- **Soft dependency.** Without RVNKWorlds (or with an RVNKWorlds that has no sky-stack events) the
  startup log says `Sky-stack objectives inactive`, and the factory skips each component with a
  warning naming the quest. A PlugMan reload of RVNKWorlds re-attaches the relay.
- **Preflight** checks that `stack` is a world group with an enabled sky stack, and that a layer
  matches `layer`: `SKYSTACK_ASCEND stack hallow [hallow_sky_2, hallow_sky_1, hallow_sky_0, hallow], sky layer 1`.

---

## 6. Reward Types

Rewards are defined in `quest_definition_rewards`. The engine delivers all rewards when the quest reaches `COMPLETED`.

| `type` value | `value` field | `amount` field |
|---|---|---|
| `EXPERIENCE` | Ignored | XP points to award |
| `ITEM` | Bukkit Material name | Stack size |
| `COMMAND` | Console command string. `%player%` is substituted with the player's name | Ignored |
| `PERMISSION` | Permission node string | Ignored |

Double reward delivery is prevented by the state machine: completion side effects run once, on the
commit to `COMPLETED`, and a second advance to `COMPLETED` is refused. (`quest_rewards_claimed` has a
unique key on `(player_uuid, quest_id, reward_id)`, but completion delivery does not consult it.)

### REGION_FLAG — set a WorldGuard flag (1.1.92, #2703)

Sets or clears one flag on a WorldGuard region, through RVNKCore's `IRegionService`: open a gate
area (`entry allow`), stop mob spawning (`mob-spawning deny`). It changes the world for everyone,
so pair it with `once: server` when only the first completion should write it. It also works in
`on_advance`, to set the flag when a beat commits rather than at completion.

```yaml
rewards:
  open_gate:
    type: REGION_FLAG
    value: lanternfall_gate      # region id
    once: server
    metadata:
      world: world
      flag: mob-spawning
      flag_value: deny           # "clear" removes the flag
```

| Field | Description |
|---|---|
| `value` | **Required.** Region id. |
| `metadata.world` | **Required.** World of the region. |
| `metadata.flag` | **Required.** WorldGuard flag name, e.g. `entry`, `mob-spawning`, `greeting`. |
| `metadata.flag_value` | **Required.** Raw WorldGuard value (`allow`, `deny`, text), or `clear` to remove the flag. |

The write runs on the main thread. It does not need the player online. Failures are reported, not
thrown: `NO_FLAG_VALUE`, `REGION_UNAVAILABLE` (no WorldGuard), `REGION_FLAG_FAILED` (WorldGuard
refused, for example an unknown region or flag). Preflight checks that the region exists and the
flag is registered. Read the result with `rvnk region info <id> <world>`.

### once: server — run-once world rewards (1.1.69, #2268)

A reward with `once: server` fires on the **first completion on the server** and never again. Use it
for a world change: open a wall, ring a bell, set a block.

```yaml
rewards:
  cavern_wake:
    type: COMMAND
    value: fill 10 60 10 12 62 10 minecraft:air
    once: server
  cavern_xp:
    type: EXPERIENCE
    value: points
    amount: 50
```

- Stored as the reward metadata key `once` = `server`, so no change to `quest_definition_rewards`.
  In SQL: `metadata = '{"once":"server"}'`.
- Fired rewards are recorded in `quest_once_rewards` (`quest_id`, `reward_id`, `fired_by`,
  `fired_at`), primary key `(quest_id, reward_id)`. Migration V3, created on start by the schema
  files for MySQL and SQLite; YAML storage mode uses `once_rewards.yml`.
- **Atomic.** The claim is `INSERT IGNORE` (MySQL) / `INSERT OR IGNORE` (SQLite) and the update count
  decides: two completions in the same instant fire it once. The claim happens before delivery and
  stays recorded, so a delivery that fails is not retried.
- **Fails closed.** If the store cannot be reached, the reward is skipped, not recorded, and a
  warning names it; the next completion tries again. Other rewards are not affected.
- Works on `on_advance` entries too; their record key is `<component>/<reward_id>`.
- `/quest reward list <quest>` tags `[once: server]` and lists fired records.
  `/quest reward reset-once <quest> [reward_id]` clears records so they fire again (console-safe).

**Migrating the TFAH cavern wake.** The two-command scoreboard gate (`cavern_wake_1_glass` checks
and sets a flag score, `cavern_wake_2_flag` acts on it) existed only to make a world change run
once, and it depended on reward_id order. Replace both with one `once: server` `COMMAND` reward that
holds the world change, and drop the scoreboard objective. Steps, on Dev first: export the quest
(`/quest export <id>`), edit the YAML, `/quest import <id>`, complete it with two players, check
`/quest reward list <id>` shows one fired record. Live quest content is not changed by 1.1.69.

SQL examples:

```sql
-- 500 XP
INSERT INTO quest_definition_rewards (quest_id, reward_id, type, value, amount)
VALUES ('dev_undead_bounty', 'bounty_xp', 'EXPERIENCE', NULL, 500);

-- 3 rotten flesh
INSERT INTO quest_definition_rewards (quest_id, reward_id, type, value, amount)
VALUES ('dev_undead_bounty', 'bounty_loot', 'ITEM', 'ROTTEN_FLESH', 3);

-- Title command
INSERT INTO quest_definition_rewards (quest_id, reward_id, type, value, amount)
VALUES ('first_city_prophecy', 'prophecy_title', 'COMMAND',
        'title %player% subtitle {"text":"City Founder","color":"gold"}', 1);

-- Temporary permission
INSERT INTO quest_definition_rewards (quest_id, reward_id, type, value, amount)
VALUES ('some_quest', 'perm_reward', 'PERMISSION', 'rvnkquests.special.access', 1);
```

---

## 7. Quest Chains

Chain quests are linked by `prerequisites` and decorated with `chain` / `chapter` metadata.

### prerequisites column

The `quest_definitions.prerequisites` column holds a JSON array of quest IDs that must all be in `COMPLETED` state before this quest is available.

```sql
UPDATE quest_definitions
SET prerequisites = '["ashen_pilgrim"]'
WHERE quest_id = 'ashen_pilgrim_epilogue';
```

### chain and chapter metadata

Optional narrative metadata stored in the `metadata` column. The UI uses these to display chain progress.

```json
{
  "chain": "clavenshaft_chronicles",
  "chapter": 1,
  "state_mapping": { ... },
  "components": { ... }
}
```

| Key | Type | Description |
|---|---|---|
| `chain` | String | Shared chain identifier for all quests in the series |
| `chapter` | Integer | Chapter number within the chain (for ordering) |

Querying all quests in a chain:

```sql
SELECT quest_id, name,
       JSON_UNQUOTE(JSON_EXTRACT(metadata, '$.chapter')) AS chapter
FROM quest_definitions
WHERE JSON_UNQUOTE(JSON_EXTRACT(metadata, '$.chain')) = 'clavenshaft_chronicles'
ORDER BY chapter;
```

---

## 8. Repeatable Quests

Set `repeatable = TRUE` and `cooldown_minutes > 0` in `quest_definitions`.

```sql
INSERT INTO quest_definitions (quest_id, name, description, category, repeatable, cooldown_minutes, metadata)
VALUES (
  'dev_undead_bounty',
  'Undead Bounty',
  'Kill 3 zombies. Repeatable every hour.',
  'combat',
  TRUE,
  60,
  '{ "state_mapping": { "NOT_STARTED": ["trigger_proximity"], "QUEST_ACTIVE": ["obj_kill_zombies"] }, "components": { ... } }'
);
```

When a repeatable quest reaches `COMPLETED`, `RepeatableQuestServiceImpl` records the completion timestamp in `PlayerQuestRepeatDTO`. On the next attempt, the engine checks whether `cooldown_minutes` has elapsed before allowing restart. Players who attempt to start during cooldown receive a "Quest on cooldown" message showing the remaining time.

---

## 9. XOR Branching

XOR branching presents two or more competing objectives in the same state. Completing any one of them records the chosen path and advances the state, suppressing the others.

Use `sets_path` on each competing component to tag which branch was taken. The chosen path label is written to `quest_progress.path_choice` and available to later components via context.

```json
"state_mapping": {
  "TRIGGER_FOUND": ["obj_kill_piglin", "obj_escort_piglin"]
},
"components": {
  "obj_kill_piglin": {
    "objective_type": "KILL",
    "entity_type": "PIGLIN",
    "custom_name": "GrotSnout",
    "required_kills": 1,
    "quest_mob_only": true,
    "required_state": "TRIGGER_FOUND",
    "advance_state": "QUEST_ACTIVE",
    "sets_path": "COMBAT_PATH"
  },
  "obj_escort_piglin": {
    "objective_type": "REACH",
    "context_location_key": "portal_location",
    "radius": 10.0,
    "required_state": "TRIGGER_FOUND",
    "advance_state": "QUEST_ACTIVE",
    "sets_path": "ESCORT_PATH"
  }
}
```

When the player kills GrotSnout, `COMBAT_PATH` is stored and the escort listener is deregistered. When the player escorts GrotSnout to the portal, `ESCORT_PATH` is stored and the kill listener is deregistered. Downstream components can branch on `path_choice` to deliver different encounters.

---

## 10. Creating a Quest (Step-by-Step)

### Step 1 — Design the state flow

Map each game event to a state transition:

```
NOT_STARTED   → zombie enters spawn area      → QUEST_ACTIVE
QUEST_ACTIVE  → player kills 3 zombies        → COMPLETED
```

### Step 2 — Write the metadata JSON

Assign a component ID to each trigger and objective, then build `state_mapping` and `components`:

```json
{
  "state_mapping": {
    "NOT_STARTED": ["trigger_proximity"],
    "QUEST_ACTIVE": ["obj_kill_zombies"]
  },
  "components": {
    "trigger_proximity": {
      "type": "LOCATION_PROXIMITY",
      "world": "event",
      "x": 0,
      "y": 64,
      "z": 0,
      "radius": 30
    },
    "obj_kill_zombies": {
      "objective_type": "KILL",
      "entity_type": "ZOMBIE",
      "required_kills": 3,
      "required_state": "QUEST_ACTIVE",
      "advance_state": "COMPLETED"
    }
  },
  "start_trigger": "Zombie Threat Near Spawn"
}
```

### Step 3 — Insert into quest_definitions

```sql
INSERT INTO quest_definitions (quest_id, name, description, category, repeatable, cooldown_minutes, metadata)
VALUES (
  'dev_undead_bounty',
  'Undead Bounty',
  'A horde of zombies has been spotted near spawn. Eliminate 3 of them.',
  'combat',
  TRUE,
  60,
  '{
    "state_mapping": {
      "NOT_STARTED": ["trigger_proximity"],
      "QUEST_ACTIVE": ["obj_kill_zombies"]
    },
    "components": {
      "trigger_proximity": {
        "type": "LOCATION_PROXIMITY",
        "world": "event",
        "x": 0, "y": 64, "z": 0,
        "radius": 30
      },
      "obj_kill_zombies": {
        "objective_type": "KILL",
        "entity_type": "ZOMBIE",
        "required_kills": 3,
        "required_state": "QUEST_ACTIVE",
        "advance_state": "COMPLETED"
      }
    },
    "start_trigger": "Zombie Threat Near Spawn"
  }'
);
```

### Step 4 — Insert objectives and rewards

```sql
INSERT INTO quest_definition_objectives (quest_id, objective_id, type, target, required_amount, description, sort_order)
VALUES ('dev_undead_bounty', 'kill_zombies', 'KILL', 'ZOMBIE', 3, 'Kill 3 zombies near spawn', 1);

INSERT INTO quest_definition_rewards (quest_id, reward_id, type, value, amount)
VALUES
  ('dev_undead_bounty', 'bounty_xp',   'EXPERIENCE', NULL,           500),
  ('dev_undead_bounty', 'bounty_loot', 'ITEM',       'ROTTEN_FLESH', 3);
```

### Step 5 — Load without restart

```
/quest reload reset
```

This calls `QuestManager.cleanupQuests()` then `QuestManager.initializeQuests()`, which reads the current DB state and creates `DataDrivenQuest` instances for all definitions.

### Step 6 — Verify and assign

```
/quest list                                    -- confirm quest appears
/quest journal assign dev_undead_bounty Steve  -- place player into quest
/quest progress dev_undead_bounty              -- check Steve's state
```

---

## 11. Console Admin Commands

| Command | Permission | Description |
|---|---|---|
| `/quest list` | `rvnkquests.command.list` | List all registered quests |
| `/quest reload reset` | `rvnkquests.admin.reload` | Reload config + reinitialize all quest listeners from DB |
| `/quest reload reseed` | `rvnkquests.admin.reload` | Re-seed built-in definitions then reinitialize |
| `/quest journal assign <id> <player>` | `rvnkquests.journal.staff` | Set player state to QUEST_ACTIVE; works offline |
| `/quest journal unassign <id> <player>` | `rvnkquests.journal.staff` | Clear journal entries; preserves quest progress |
| `/quest journal view <id> <player>` | `rvnkquests.journal.other` | View journal entries for a quest |
| `/quest journal remove <id> <player>` | `rvnkquests.journal.remove` | Delete all journal entries for a quest |
| `/quest progress <id> [player]` | `rvnkquests.command.progress` | View current quest state and objective counts |
| `/quest state <id> <state>` | `rvnkquests.command.state` | Manually set a quest state |
| `/quest reset <id> [player]` | `rvnkquests.command.reset` | Reset quest progress to NOT_STARTED |
| `/quest mobs list` | `rvnkquests.command.mobs` | List all active quest mobs in loaded chunks |
| `/quest mobs kill` | `rvnkquests.command.mobs` | Despawn all active quest mobs |
| `/quest validate` | `rvnkquests.command.validate` | Check quest definitions for configuration errors |
| `/quest seed` | `rvnkquests.command.seed` | Manually trigger the definition seeder |
| `/quest debug fire <quest> <component> <player>` | `rvnkquests.admin` | Run one component's advance (and its `on_advance`). Dev/test: any target. Other tiers: only a target with `rvnkcore.qa.subject`. Unknown tier: refused. One INFO audit line per attempt (1.1.69, #2265) |
| `/quest reward list <quest_id>` | `rvnkquests.admin.edit` | List rewards; `[once: server]` tags and fired records |
| `/quest reward reset-once <quest_id> [reward_id]` | `rvnkquests.admin.edit` | Clear fired `once: server` records so they fire again (1.1.69, #2268) |
| `/quest debug waypoint <player>` | `rvnkquests.admin` | Tracked quest, waypoints on/off, state, active set, resolved target, world, distance, arrow, progress, height difference (`dy`) with its tag (1.1.87, #2440) and style. Read-only (1.1.70, #2264) |
| `/quest track <quest_id\|off> [--trail] <player>` | `rvnkquests.admin` (for another player) | Track or untrack a started quest's waypoint for a player (1.1.70, #2264) |

All commands support console execution — no player required. Exception: `/quest prefs` reads the
sender's own preferences and is player-only.

### quest debug fire on Event (1.1.69, #2265)

The gate is `QaFireGate`, a copy of RVNKCore's `NpcClickGate` rules (RVNKQuests does not link that
class, because Event ran RVNKCore 1.5.101, which lacks it):

| Tier (`server-id`) | Target without `rvnkcore.qa.subject` | Target with it |
|---|---|---|
| `dev`, `test` | allowed | allowed |
| `event`, `nations`, any other | refused | allowed |
| unset, blank, `local` | refused | refused |

The sender always needs `rvnkquests.admin`. Grant the node through the QA group:
`lp user <player> parent add qa`. RVNKCore 1.5.102+ declares `rvnkcore.qa.subject`; on an older
RVNKCore, RVNKQuests declares it at startup with default `false`, so an op is not a QA subject by
accident. Audit line format:

```
[quest debug fire] sender=CONSOLE target=Shad0melt quest=tfah_cavern component=trig_well tier=event result=ALLOWED (tier 'event', target has rvnkcore.qa.subject), advanced NOT_STARTED -> QUEST_ACTIVE
```

`trace` and `session` stay Dev only.

---

## 12. Full Quest Examples

### Example 1 — dev_undead_bounty (Repeatable Kill Quest)

A repeatable bounty quest. Players kill 3 zombies near spawn. Resets every 60 minutes.

```sql
-- Quest definition
INSERT INTO quest_definitions (quest_id, name, description, category, repeatable, cooldown_minutes, metadata)
VALUES (
  'dev_undead_bounty',
  'Undead Bounty',
  'A horde of zombies has been spotted near spawn. Kill 3 of them to earn a bounty reward.',
  'combat',
  TRUE,
  60,
  '{
    "state_mapping": {
      "NOT_STARTED": ["trigger_spawn_proximity"],
      "QUEST_ACTIVE": ["obj_kill_zombies"]
    },
    "components": {
      "trigger_spawn_proximity": {
        "type": "LOCATION_PROXIMITY",
        "world": "event",
        "x": 0, "y": 64, "z": 0,
        "radius": 30
      },
      "obj_kill_zombies": {
        "objective_type": "KILL",
        "entity_type": "ZOMBIE",
        "required_kills": 3,
        "required_state": "QUEST_ACTIVE",
        "advance_state": "COMPLETED"
      }
    },
    "start_trigger": "Undead near spawn"
  }'
);

-- Display objectives
INSERT INTO quest_definition_objectives (quest_id, objective_id, type, target, required_amount, description, sort_order)
VALUES ('dev_undead_bounty', 'kill_3_zombies', 'KILL', 'ZOMBIE', 3, 'Kill 3 zombies near spawn', 1);

-- Rewards
INSERT INTO quest_definition_rewards (quest_id, reward_id, type, value, amount)
VALUES
  ('dev_undead_bounty', 'bounty_xp',   'EXPERIENCE', NULL,           500),
  ('dev_undead_bounty', 'bounty_loot', 'ITEM',       'ROTTEN_FLESH', 3);
```

### Example 2 — dev_shrine_assault (Encounter Quest)

A one-shot encounter quest. Staff assign players to it; skeletons named "Test Revenant" spawn at spawn coordinates when the player approaches.

```sql
-- Quest definition
INSERT INTO quest_definitions (quest_id, name, description, category, repeatable, cooldown_minutes, metadata)
VALUES (
  'dev_shrine_assault',
  'Shrine Assault',
  'A dark shrine has appeared near spawn. Three revenants guard it. Destroy them.',
  'combat',
  FALSE,
  0,
  '{
    "state_mapping": {
      "QUEST_ACTIVE": ["obj_revenant_encounter"]
    },
    "components": {
      "obj_revenant_encounter": {
        "objective_type": "ENCOUNTER",
        "entity_type": "SKELETON",
        "spawn_count": 3,
        "required_kills": 3,
        "custom_name": "Test Revenant",
        "world": "event",
        "x": 0, "y": 64, "z": 0,
        "trigger_radius": 20,
        "spawn_radius": 5,
        "prevent_infighting": true,
        "required_state": "QUEST_ACTIVE",
        "advance_state": "COMPLETED"
      }
    },
    "start_trigger": "Shrine Revenant"
  }'
);

-- Display objectives
INSERT INTO quest_definition_objectives (quest_id, objective_id, type, target, required_amount, description, sort_order)
VALUES ('dev_shrine_assault', 'kill_revenants', 'KILL', 'SKELETON', 3, 'Destroy the 3 Test Revenants', 1);

-- Rewards
INSERT INTO quest_definition_rewards (quest_id, reward_id, type, value, amount)
VALUES
  ('dev_shrine_assault', 'shrine_xp',   'EXPERIENCE', NULL,         750),
  ('dev_shrine_assault', 'shrine_bone', 'ITEM',       'BONE_BLOCK', 1);

-- Staff assign to a player
-- /quest journal assign dev_shrine_assault Steve
```

### Example 3 — dev_iron_salvage (Collect Quest with Consume)

Staff assign players to collect 5 iron ingots; ingots are consumed on completion.

```sql
-- Quest definition
INSERT INTO quest_definitions (quest_id, name, description, category, repeatable, cooldown_minutes, metadata)
VALUES (
  'dev_iron_salvage',
  'Iron Salvage',
  'The forge needs iron. Gather 5 iron ingots from any source and bring them to the collection point.',
  'gathering',
  FALSE,
  0,
  '{
    "state_mapping": {
      "QUEST_ACTIVE": ["obj_collect_iron"]
    },
    "components": {
      "obj_collect_iron": {
        "objective_type": "COLLECT",
        "items": {"IRON_INGOT": 5},
        "consume": true,
        "required_state": "QUEST_ACTIVE",
        "advance_state": "COMPLETED"
      }
    },
    "start_trigger": "Iron Salvage"
  }'
);

-- Display objectives
INSERT INTO quest_definition_objectives (quest_id, objective_id, type, target, required_amount, description, sort_order)
VALUES ('dev_iron_salvage', 'collect_iron', 'COLLECT', 'IRON_INGOT', 5, 'Collect 5 iron ingots', 1);

-- Rewards
INSERT INTO quest_definition_rewards (quest_id, reward_id, type, value, amount)
VALUES
  ('dev_iron_salvage', 'salvage_xp',   'EXPERIENCE', NULL,         300),
  ('dev_iron_salvage', 'salvage_steel', 'ITEM',       'IRON_BLOCK', 1);
```

---

### Example 4 — npc_courier_errand (NPC quest, YAML)

*(1.1.66, #2214)* An `archivist` NPC offers the quest on right-click; a `TALK_TO` on a `courier` NPC
completes it. This file ships as `quests/npc_courier_errand.yml`. Copy it to
`plugins/RVNKQuests/quests/` and run `/quest import npc_courier_errand`.

```yaml
quest_id: npc_courier_errand
name: The Archivist's Errand
description: The archivist needs a message carried. Find the courier and tell them the
  archive is open again.
repeatable: false
cooldown_minutes: 0
metadata:
  components:
    trig_archivist:
      type: NPC_INTERACT
      npc_key: archivist
      click: right
      advance_state: QUEST_ACTIVE
    obj_courier:
      objective_type: TALK_TO
      npc_key: courier
      advance_state: COMPLETED
      description: Find the courier and pass on the archivist's message
  state_mapping:
    NOT_STARTED:
    - trig_archivist
    QUEST_ACTIVE:
    - obj_courier
rewards:
  npc_courier_errand_experience:
    type: EXPERIENCE
    value: points
    amount: 50
```

Optional dialogue (RVNKLore entries): `npc_archivist_offer`, `npc_archivist_active`,
`npc_archivist_done`, `npc_courier_active`, `npc_courier_done`.

`quests/npc_sealed_stacks.yml` *(1.1.68, #2249)* lists `npc_courier_errand` under `prerequisites`
and gives its `keeper` NPC a locked line, `npc_keeper_locked`. See the locked context in section 13.

---

## 13. NPC Dialogue and Placeholders

### NPC dialogue lines (#2214)

When a player clicks a keyed NPC, the NPC says **at most one** line: the description of the RVNKLore entry `npc_<key>_<context>`, read through
`ILoreIntegration.getNPCDialogue(key, context)`. It shows as `<NPC name>: <line>`, with `&` colour
codes honoured.

| Context | When |
|---|---|
| `offer` | an `NPC_INTERACT` trigger advanced the quest on this click |
| `active` | a `TALK_TO` or `DELIVER` advanced the quest without completing it, **or** nothing advanced and the player has a quest with this NPC in progress |
| `done` | the click completed the quest, **or** nothing advanced and the player completed a quest with this NPC |
| `locked` | *(1.1.68, #2249)* nothing above applies, and a quest with this NPC is `NOT_STARTED` for the player with a prerequisite that is not `COMPLETED` |
| `idle` | *(1.1.82, #2417)* nothing above applies, and the click is a right-click. Covers a player who has not reached the NPC's quest step, and an NPC that no quest uses |

- One click gives one line, even when several quests use the same NPC. Components never speak;
  they report to one central listener (`npc/NpcInteractionCoordinator`) that runs at `MONITOR`
  priority after them and picks the highest context: `done` > `offer` > `active` > `locked` > `idle`.
- An advance that did not commit (for example, the prerequisite gate refused the offer) does not
  count as an offer. It can give the `locked` line, see below.
- A quest the player has not started, and that has no unmet prerequisite, gives no quest line from
  its NPC. *(1.1.82, #2417)* A right-click then plays `npc_<key>_idle` if that entry exists, so the
  NPC can greet the player and point to the quest's start. Write the idle line so it names no
  hidden quest step; it plays to every player with nothing else to hear. A left-click plays no
  idle line.
- No lore entry, no RVNKLore, or a cancelled click: no line. The quest action still happens.
- *(1.1.95, #2696)* A second click event from the same player on the same NPC with the same click
  type within 250 ms speaks nothing and opens no conversation. One real right-click can reach the
  server as two events (a client sends a second, off-hand interaction when the first does nothing).
  The first event advances the quest and speaks; the second used to find the quest already active
  and speak the `active` line too (Warden Tolla on RVNK Event, 2026-11-22). The MCC QA bot sends
  one event per click, so it cannot reproduce this; a real client can.
- *(1.1.81, #2390)* A `DELIVER` refused for the wrong item sends its `wrong_item_message`
  instead of the fallback and `locked` lines, when no advance on the click committed.

#### The locked rule (#2249)

The NPC plays `npc_<key>_locked` when **all** of these are true:

1. No component committed an advance on this click, and the fallback found no quest with this NPC
   in progress or completed. (`locked` is the lowest context.)
2. A quest has an `NPC_INTERACT` or `TALK_TO` component with this `npc_key`, and that component
   accepts the click type.
3. That quest is `NOT_STARTED` for the player.
4. At least one of that quest's `prerequisites` is not `COMPLETED` for the player. This is the same
   check the prerequisite gate uses (`getUnmetPrerequisites`). It only reads; it changes no state.
5. The RVNKLore entry `npc_<key>_locked` exists. **No entry means silence**, as before 1.1.68. This
   is the leak guard: a quest whose NPC has no locked line is never advertised.

The component's own `required_state` is not consulted. The gate guards only
`NOT_STARTED` -> `TRIGGER_FOUND`, and that edge often belongs to another component. A quest can open
on a `LOCATION_PROXIMITY` trigger and use the NPC only on `TRIGGER_FOUND` -> `QUEST_ACTIVE`. While
that quest is `NOT_STARTED` with an unmet prerequisite, the player cannot reach the NPC's edge, so
the NPC still plays the locked line.

Not locked: a quest past `NOT_STARTED` (including `ABANDONED`), a quest with no prerequisites, and a
prerequisite read that fails. The locked line is per NPC key, not per quest: one NPC with two gated
quests plays one `npc_<key>_locked` line. Give the gated quest its own NPC key; on an NPC that the
prerequisite quest also uses, that quest's own `offer`/`active`/`done` line outranks `locked`.

### NPC conversations with choices: `NPC_DIALOGUE` (1.1.94, #2702)

The design, with Derek's five decisions (section 10), is [`design/npc-dialogue.md`](design/npc-dialogue.md).
The Dev demo is `quests/qa2702_dialogue.yml` (NPC `gloam_misprint`, Gloamwick).

- An `NPC_DIALOGUE` objective holds `nodes`: NPC lines (`npc:`, max 4) and up to 6 clickable replies
  (`options:`), written inside the quest YAML. It has no event handler; the NPC coordinator opens it.
- **Opening.** When a click commits an advance, its line plays and nothing opens; the player clicks
  again to talk. When no advance commits, a conversation whose component state is the player's current
  state (and whose `requires_path` matches) opens and replaces the `active` / `locked` / `idle` /
  `wrong_item_message` line. Two quests with a conversation on one NPC: the higher state wins, then
  the lower quest id; preflight warns.
- **Choosing.** A reply line runs `/quest say <id> <step>`. A player may type `/quest say <id>` or
  `/quest say <n>` (the n-th numbered line). Bare `/quest say` shows the node again. Console:
  `/quest say <id> <step> --as <player>` (`rvnkquests.admin` and the `/quest debug fire` tier gate).
  `rvnkquests.say` is default true.
- **Refusals** (first failing check wins, nothing changes): `You are not in a conversation.` (none, or
  timed out after `timeout_seconds`, default 120) - `The conversation has ended.` (the quest moved on,
  or was reloaded without the component) - `You are too far from <NPC>.` (`max_distance`, default 8,
  `0` = off; same world) - `One moment...` (a choice is still applying) - `That choice is no longer
  open.` (old step, forged id, id of another node, or an `if` that fails now) - `You do not have what
  that needs.` (the `take` cannot be paid). A choice within 500 ms of the last is ignored silently.
- **Conditions** (`if:`, all must hold): `has_item` / `lacks_item` (`DeliverItemMatch` keys +
  `amount`), `has_discovery: <lore id>`, `has_flag` / `lacks_flag: <flag>` or `<quest>:<flag>`,
  `quest_done: <quest>`, `path: <PATH>`. A failed reply is hidden, or shown grey with `locked_text`.
  A reply whose `take` cannot be paid counts as failed.
- **Effects.** No `advance_state`: take, `sets_path`, `set_flag` / `clear_flag`, `give`, then `goto`
  or close. With `advance_state` (forward only; under `NOT_STARTED` only `TRIGGER_FOUND` /
  `QUEST_ACTIVE`): `sets_path` first, then the advance; only if it commits: take, flags, give, `goto`.
  A refused advance takes and gives nothing and closes with `Nothing happens.` A `give` on a reply
  with no advance gives once per quest run (hidden flag `~gave.<component>.<option>`).
  `take.currency` withdraws through Vault; with no economy the reply is hidden.
- **Flags** live in `quest_player_flags` (YAML mode: `player_flags.yml`). They clear when the quest is
  reset, abandoned or repeated. `/quest progress <quest>` shows `Path:` and `Flags:` lines; admins use
  `/quest debug flags <player> <quest> [set|clear <flag>]`.
- **Validation.** Structural errors (bad `start`/`goto`, `goto` + `end`, bad or duplicate ids, ids that
  read as booleans, bad `advance_state`, bad conditions, another quest's flag in `set_flag`, bad
  `take`) fail construction: `quest validate` INVALID, `quest component add` refuses. Unknown keys and
  size limits warn. `/quest debug preflight` adds: the NPC key check, one state only (BLOCKER),
  unreachable nodes, loops with no way out, all-conditional nodes, unloaded quests in conditions,
  `has_discovery` entries missing in RVNKLore, currency with no economy (BLOCKER), and a shared NPC key.

```yaml
talk_misprint:
  objective_type: NPC_DIALOGUE
  npc_key: gloam_misprint
  start: greet
  nodes:
    greet:
      npc: ["You are here about the lamps?"]
      options:
      - {id: lamps, text: "Why are the lamps dark?", goto: lamps}
      - {id: bye, text: "Never mind.", end: true}
    lamps:
      npc: ["Four measures of glowdust would wake them."]
      options:
      - id: relight
        text: "Here is the glowdust."
        if: [{has_item: {item_type: GLOWSTONE_DUST, amount: 4}}]
        locked_text: "(You need 4 glowstone dust.)"
        take: {items: [{item_type: GLOWSTONE_DUST, amount: 4}]}
        sets_path: KEEPER
        advance_state: COMPLETED
        give: [{reward_id: keeper_xp, type: EXPERIENCE, value: points, amount: 100}]
        goto: end_keeper
    end_keeper:
      npc: ["The lamps wake, one by one."]
```

### PlaceholderAPI expansion `%rvnkquests_*%` (#2214)

Registered when PlaceholderAPI is enabled (`softdepend`). `persist()` is true. Values come from the
in-memory progress cache that loads on join; nothing reads the database on the PlaceholderAPI
thread.

| Placeholder | Value |
|---|---|
| `%rvnkquests_active_name%` (alias `%rvnkquests_active%`) | name of the active quest |
| `%rvnkquests_active_progress%` | `n/m` objective steps of the active quest |
| `%rvnkquests_active_objective%` | the `description` of the first component in the player's current state bucket that has one (`TALK_TO` defaults to `Talk to <npc_key>`) |
| `%rvnkquests_completed_count%` | quests the player has completed |

- **Active quest:** there is no "tracked quest" setting, so it is the **most recently started**
  quest that is in progress (`TRIGGER_FOUND`, `QUEST_ACTIVE` or `OBJECTIVE_FOUND`) and registered on
  this server. Ties go to the lower quest id.
- **Objective steps:** each non-empty `state_mapping` bucket for `TRIGGER_FOUND`, `QUEST_ACTIVE` and
  `OBJECTIVE_FOUND` is one step; `n` is the steps before the player's state. The sample quest
  above reads `0/1` while active.
- **Fallback:** `-` for no data — no player, progress not loaded, no active quest, a quest with no
  steps, or an unknown key. Citizens resolves NPC names and holograms with a **null player**, so
  every `%rvnkquests_*%` key reads `-` on an NPC name line. Use them in per-player text (scoreboards,
  chat, tab list).

---

## Reference

- Source: `src/main/java/org/fourz/RVNKQuests/quest/DataDrivenQuest.java`
- Factory: `src/main/java/org/fourz/RVNKQuests/factory/QuestComponentFactory.java`
- Seeder: `src/main/java/org/fourz/RVNKQuests/data/QuestDefinitionSeeder.java`
- Schema: `src/main/resources/schema/mysql.sql`
- Staff commands: `src/main/java/org/fourz/RVNKQuests/command/QuestJournalSubCommand.java`
