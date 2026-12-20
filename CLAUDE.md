# RVNKQuests: AI Assistant Instructions

@import ../../.claude/rules/task-workflow.md
@import ../../.claude/rules/java-plugin-build.md

---

## Project Overview

**RVNKQuests** is a dynamic narrative quest system for Bukkit/Spigot/Paper servers. It provides event-driven quest progression, location and trigger-based quest activation, multi-objective quests with AND/OR/XOR logic, quest chains, a repeatable quest system with cooldowns, a player journal, leaderboards, and a category/tag system for organization. RVNKLore is a soft dependency for quest item lore book generation.

## Build Commands

```bash
# Build plugin JAR
mvn clean package

# Build without tests (faster)
mvn clean package -DskipTests

# Validate POM and dependencies
mvn validate

# Check dependency tree
mvn dependency:tree
```

**Output**: `target/RVNKQuests-1.1.0.jar`

**Current Status**: Active development. Status and history: `python scripts/sql-memory/recall.py --bank ravenkraftdev --entity RVNKQuests` (run from the parent repo).

## Remote Testing Workflow

Use `/rvnkdev-deploy` and `/rvnkdev-query` skills for remote server testing:

```bash
# Full deployment cycle (build locally first)
mvn clean package
/rvnkdev-deploy <server_id> full

# Query console for errors
/rvnkdev-query <server_id> errors

# Check plugin startup logs
/rvnkdev-query <server_id> plugin RVNKQuests

# Quick config iteration (no restart)
/rvnkdev-deploy <server_id> reload-only
```

Use `mcp__ravencast-mcp__find_servers` to look up current server IDs.

## Architecture

### Core Class Structure

```
org.fourz.RVNKQuests
├── RVNKQuests.java              # Main plugin class, lifecycle management, RVNKCore registration
├── command/
│   ├── CommandManager.java      # Command registration (singleton)
│   ├── QuestCommand.java        # Main /quest command dispatcher
│   ├── RVNKCommand.java         # Legacy command interface (deprecated)
│   ├── BaseCommand.java         # Base command abstraction
│   ├── SubCommand.java          # Subcommand interface
│   ├── QuestStartSubCommand.java
│   ├── QuestAbandonSubCommand.java
│   ├── QuestCompleteSubCommand.java
│   ├── QuestListSubCommand.java
│   ├── QuestStateSubCommand.java
│   ├── QuestSetStateSubCommand.java
│   ├── QuestJournalSubCommand.java  # list/view/remove + console support
│   ├── QuestLeaderboardSubCommand.java
│   ├── QuestMenuSubCommand.java
│   ├── QuestTriggerSubCommand.java
│   ├── QuestMobsSubCommand.java     # list/kill — includes GenericMobSpawnTrigger mobs
│   ├── QuestValidateSubCommand.java
│   ├── QuestConfigSubCommand.java
│   ├── QuestReloadSubCommand.java
│   ├── QuestResetSubCommand.java
│   ├── ProgressSubCommand.java
│   └── SeedSubCommand.java
├── config/
│   └── ConfigManager.java       # YAML config management
├── data/
│   ├── DatabaseManager.java     # Database lifecycle (MySQL primary, YAML fallback)
│   ├── IQuestRepository.java    # Quest definition repository interface
│   ├── IQuestProgressRepository.java  # Player progress repository interface
│   ├── QuestProgressYamlRepository.java  # YAML fallback implementation
│   ├── QuestDefinitionSeeder.java  # Seeds data-driven quest definitions from DB
│   ├── dto/
│   │   ├── QuestDTO.java            # Includes metadata map for state_mapping
│   │   ├── QuestProgressDTO.java
│   │   ├── ObjectiveDTO.java
│   │   ├── EnhancedObjectiveDTO.java    # AND/OR/XOR objective logic
│   │   ├── ObjectiveGroup.java
│   │   ├── ObjectiveCondition.java
│   │   ├── ObjectiveType.java
│   │   ├── TriggerType.java            # Enum: LOCATION_PROXIMITY, PROXIMITY_MOB_SPAWN, ENTITY_PROXIMITY, ITEM_DISCOVERY, STRUCTURE_INTERACT, LECTERN_BOOK_ON, LECTERN_BOOK_IN_HAND, LECTERN_BOOK_REMOVED, NPC_INTERACT
│   │   ├── RewardDTO.java
│   │   ├── RewardType.java
│   │   ├── QuestChainDTO.java
│   │   ├── QuestPrerequisite.java
│   │   ├── JournalEntryDTO.java         # JournalAction enum (7 types), BIGINT epoch millis
│   │   ├── QuestCategoryDTO.java
│   │   ├── QuestTagDTO.java
│   │   ├── LeaderboardEntryDTO.java
│   │   ├── QuestObjectiveProgressDTO.java
│   │   ├── QuestRewardClaimedDTO.java
│   │   ├── QuestRepeatConfigDTO.java
│   │   └── PlayerQuestRepeatDTO.java
│   └── repository/
│       ├── IPreferenceRepository.java
│       ├── PreferenceRepositoryImpl.java
│       ├── IJournalRepository.java
│       ├── JournalRepositoryImpl.java   # quest_journal_entries table (MySQL BIGINT epoch millis)
│       ├── ICategoryRepository.java
│       ├── ITagRepository.java
│       └── ILeaderboardRepository.java
├── factory/
│   └── QuestComponentFactory.java   # Creates listeners from ObjectiveType + metadata
├── service/
│   ├── IQuestService.java            # Quest definitions and lifecycle
│   ├── IQuestProgressService.java    # Player quest state and progress
│   ├── IQuestDatabaseService.java    # Database access service
│   ├── IRewardService.java           # Reward delivery
│   ├── IQuestChainService.java       # Quest chain management
│   ├── IObjectiveService.java        # Objective management
│   ├── IJournalService.java          # Quest history and statistics (7 JournalAction types)
│   ├── IRepeatableQuestService.java  # Repeatability and cooldowns
│   ├── INotificationService.java     # Quest notifications
│   ├── IPlayerQuestService.java      # Player-facing quest operations
│   ├── QuestProgressServiceImpl.java
│   ├── RewardServiceImpl.java
│   ├── QuestChainServiceImpl.java
│   ├── ObjectiveServiceImpl.java
│   ├── JournalServiceImpl.java
│   ├── RepeatableQuestServiceImpl.java
│   ├── NotificationServiceImpl.java
│   ├── ConditionEvaluator.java       # AND/OR/XOR objective evaluation
│   ├── RewardProcessor.java          # Reward dispatch
│   └── reward/
│       ├── ItemRewardProcessor.java
│       ├── ExperienceRewardProcessor.java
│       ├── CurrencyRewardProcessor.java
│       ├── CommandRewardProcessor.java
│       ├── LoreRewardProcessor.java
│       ├── PermissionRewardProcessor.java
│       ├── QuestUnlockRewardProcessor.java
│       └── CustomRewardProcessor.java
├── quest/
│   ├── Quest.java               # Quest interface
│   ├── AbstractQuest.java       # Base class with per-player stateCache (ConcurrentHashMap)
│   ├── DataDrivenQuest.java     # Extends AbstractQuest, reads state_mapping from QuestDTO metadata
│   ├── QuestManager.java        # Quest registration, state tracking, event handling
│   ├── QuestState.java          # State enum (6 states)
│   └── QuestPiglinFarFromHome.java  # Legacy hardcoded quest implementation
├── objective/
│   ├── ListenerLonePiglin.java
│   ├── ListenerPreventMobInfighting.java
│   ├── ListenerPreventPortalUse.java
│   ├── ListenerQuestBookPlacer.java
│   └── generic/                     # Generic objective components (data-driven)
│       ├── GenericKillObjective.java
│       ├── GenericReachObjective.java
│       ├── GenericEscortObjective.java
│       ├── GenericEncounterObjective.java
│       ├── GenericInteractObjective.java
│       ├── GenericDiscoverObjective.java
│       ├── GenericCollectObjective.java
│       └── GenericTalkToObjective.java  # TALK_TO: click the RVNK-keyed NPC (#2214)
├── trigger/
│   ├── ListenerQuestPillarStart.java
│   └── generic/                     # Generic trigger components (data-driven)
│       ├── GenericMobSpawnTrigger.java       # Name+type+world mob detection, safe spawn, beg mechanic
│       ├── GenericStructureInteractTrigger.java
│       ├── GenericEntityProximityTrigger.java
│       ├── GenericNpcInteractTrigger.java    # NPC_INTERACT: click the RVNK-keyed NPC (#2214)
│       └── GenericItemDiscoveryTrigger.java  # RIGHT_CLICK only, off-hand guard, Paper 1.21 mainhand fallback; config: item_type, custom_name (or item_name), world, required_state (default: NOT_STARTED), advance_state (default: TRIGGER_FOUND)
├── event/
│   └── PlayerJoinQuitListener.java  # Progress load/save, stateCache preload/evict on join/quit
├── ui/
│   ├── QuestMenuManager.java        # Inventory GUI for quest browsing
│   ├── QuestDetailMenu.java         # Quest detail view
│   └── QuestMenuListener.java       # GUI interaction handling
├── category/
│   ├── QuestCategory.java
│   ├── QuestTag.java
│   ├── ICategoryService.java
│   └── CategoryServiceImpl.java
├── leaderboard/
│   ├── LeaderboardType.java
│   └── LeaderboardEntry.java
├── journal/
│   └── QuestStatistics.java
├── notification/
│   ├── NotificationType.java
│   └── NotificationChannel.java
├── npc/                             # RVNKCore NPC bridge consumers (#2214)
│   ├── NpcInteractionCoordinator.java  # ONE MONITOR listener: one dialogue line per click, key validation
│   ├── NpcQuestComponent.java       # implemented by NPC_INTERACT and TALK_TO
│   ├── NpcKeyRules.java / NpcClickFilter.java / DialogueContext.java / NpcApi.java
├── placeholder/                     # %rvnkquests_*% (#2214)
│   ├── PlaceholderRegistrar.java    # the ONLY class that touches the PAPI expansion
│   ├── RVNKQuestsPlaceholderExpansion.java
│   ├── QuestPlaceholderSource.java / QuestPlaceholderResolver.java / QuestStepModel.java
├── integration/
│   ├── ILoreIntegration.java
│   └── LoreIntegrationImpl.java     # Soft integration with RVNKLore
├── lore/
│   ├── LoreDatabase.java            # Optional narrative content store
│   └── LoreDiscovery.java
├── reward/
│   ├── QuestLoot.java
│   └── QuestItem.java               # Quest item generation (uses LoreIntegration)
└── util/
    ├── ConfigKeys.java
    ├── NameGenerator.java
    ├── FollowingMob.java
    ├── EntityFollow.java
    ├── EnvironmentEffects.java
    └── NMSUtil.java
```

### Key Patterns

**Manager Lifecycle**: All managers implement `initialize()` and `shutdown()`/`cleanup()` pattern
**Service Pattern**: Core services implement service interfaces registered with RVNKCore ServiceRegistry
**Repository Pattern**: Data access through repository interfaces with DTO layer
**Subcommand Pattern**: RVNKCommand dispatches to Quest*SubCommand implementations
**Quest State Machine**: 6-state lifecycle (see below)
**Fallback Pattern**: MySQL primary with YAML fallback via QuestProgressYamlRepository (not SQLite)
**Generic Quest Engine**: DataDrivenQuest extends AbstractQuest, reads `state_mapping` from QuestDTO metadata; QuestComponentFactory creates trigger/objective listeners from ObjectiveType + metadata; QuestDefinitionSeeder seeds quest definitions from database
**Per-Player State Cache**: AbstractQuest.stateCache (ConcurrentHashMap) with `preloadStateForPlayer()` on join, `evictStateForPlayer()` on quit, async DB load with NOT_STARTED default. `quest reset` evicts cache immediately — DB and memory are always consistent after reset.
**COMPLETED state side-effects**: All completion logic (rewards via `onComplete()`, notifications, broadcast, `QuestCompleteEvent`) fires inside `AbstractQuest.advanceStateForPlayer()` when `newState == COMPLETED`. This ensures rewards and events trigger regardless of whether completion came from a trigger component or from `complete(Player)`. Do NOT put reward delivery inside `complete(Player)` — it will never fire for data-driven trigger completions.
**Trigger/Objective event hooks**: All location-based components (GenericLocationProximityTrigger, GenericReachObjective, GenericCollectObjective) hook both `PlayerMoveEvent` AND `PlayerTeleportEvent`. Adding a new location component must hook both. AFK+ may freeze PlayerMoveEvent for static players — see #1138.
**Off-hand guard**: `GenericItemDiscoveryTrigger` fires only on `RIGHT_CLICK_AIR` / `RIGHT_CLICK_BLOCK` with `EquipmentSlot.HAND` — prevents duplicate events from off-hand interactions. On Paper 1.21+, `event.getItem()` can return null for WRITTEN_BOOK right-clicks; the trigger falls back to `player.getInventory().getItemInMainHand()`. Item name comparison strips color codes via `ChatColor.stripColor` (#1140).
**Mob Detection**: GenericMobSpawnTrigger scans for existing mobs by entity_type + custom_name + world; supports restart recovery and admin-placed mob adoption; config: `mob_detection.name_type_matching`, `mob_detection.scan_interval_ms`
**Safe Spawn**: `world.getHighestBlockYAt(spawnLoc) + 1` prevents mob suffocation in GenericMobSpawnTrigger
**Beg Mechanic**: `beg_on_attack` config with hit counting, knockback, and `beg_message` for quest mobs

### Quest State Machine

```
NOT_STARTED → TRIGGER_FOUND → QUEST_ACTIVE → OBJECTIVE_FOUND → COMPLETED
                                                               ↘
                                                           ABANDONED
```

States defined in `QuestState.java`:
- `NOT_STARTED` — Quest exists, player has not discovered it
- `TRIGGER_FOUND` — Player discovered the quest trigger (book, pillar, NPC, etc.)
- `QUEST_ACTIVE` — Player has accepted and is pursuing objectives
- `OBJECTIVE_FOUND` — Player has located the primary objective
- `COMPLETED` — All quest requirements fulfilled
- `ABANDONED` — Player abandoned the quest (can restart)

### Service Registration (RVNKCore Integration)

RVNKQuests uses reflection-based service registration to avoid hard dependencies on RVNKCore. The main plugin class registers eight services with the RVNKCore ServiceRegistry:

```java
// Services registered (if RVNKCore available):
- IQuestService          → QuestManager
- IQuestProgressService  → QuestProgressServiceImpl
- IQuestDatabaseService  → DatabaseManager
- IRewardService         → RewardServiceImpl
- IQuestChainService     → QuestChainServiceImpl
- IObjectiveService      → ObjectiveServiceImpl
- IJournalService        → JournalServiceImpl
- IRepeatableQuestService → RepeatableQuestServiceImpl
```

Registration occurs in `onEnable()` via `registerWithRVNKCore()` and cleanup in `onDisable()` via `unregisterFromRVNKCore()`.

Additionally, 8 notification types are registered with `PlayerPreferencesService` under the `rvnkquests` namespace: `quest_start`, `quest_complete`, `quest_failed`, `objective_progress`, `objective_complete`, `quest_available`, `milestone`, `chain_progress`.

### Database System

```
Primary:   MySQL (configurable)
Fallback:  YAML via QuestProgressYamlRepository (automatic on consecutive DB failures)
Tracker:   FallbackTracker (from RVNKCore) monitors failure count and recovery
```

Note: RVNKQuests uses YAML as its fallback, not SQLite like some sibling plugins.

### Journal System

```
IJournalService → JournalRepositoryImpl → quest_journal_entries (MySQL, BIGINT epoch millis)
```

**JournalAction types** (JournalEntryDTO enum): `STARTED`, `COMPLETED`, `ABANDONED`, `OBJECTIVE_COMPLETE`, `FAILED`, `PATH_CHOSEN`, `REWARD_CLAIMED`

All 7 action types are wired into quest lifecycle events. `QuestJournalSubCommand` supports `list`, `view`, `remove` subcommands with console support.

### Performance

- 82 unit tests passing (QuestPerformanceTest suite)
- Quest lookup avg 86ns (target: <1ms)
- Concurrent lookup avg 1293ns

### RVNKLore Soft Integration

`LoreIntegrationImpl` provides optional integration with RVNKLore for quest item lore book generation. If RVNKLore is not present, quest items fall back to hardcoded descriptions. `QuestItem.populateFromLoreAsync()` seeds quest books asynchronously at startup.

## NPC Bridge and Placeholders (1.1.66, #2214)

Full reference: [docs/quest-engine.md](docs/quest-engine.md) — `NPC_INTERACT` in section 4, `TALK_TO`
in section 5, Example 4, and section 13 (dialogue and placeholders). Sample quest:
`quests/npc_courier_errand.yml`.

- **NPC_INTERACT** trigger and **TALK_TO** objective take `npc_key` (RVNK key, case-insensitive) and
  `click` (`right` default, `left`, `any`). They listen to RVNKCore's `RvnkNpcInteractEvent`.
  RVNKQuests has **no Citizens dependency** — do not add Citizens to `depend`/`softdepend`.
- Both advance through `tryAdvanceStateForPlayer` (via `ComponentAdvance.tryAdvance`), so
  prerequisites, the monotonic guard and the COMPLETED side effects behave as for every other
  component. The coordinator counts a click's advance only when that call returned `true` (#2277).
- **Dialogue:** components never send chat. They report to `NpcInteractionCoordinator`, which runs
  at `MONITOR` and sends one line per click from the RVNKLore entry
  `npc_<key>_<offer|active|done|locked>`. Priority: `done` > `offer` > `active` > `locked`.
  No entry or no RVNKLore means silence. *(1.1.95, #2696)* A repeat event for the same player, NPC
  key and click type within 250 ms speaks nothing (`setDuplicateClickWindow`, set by the plugin; 0 in
  unit tests): one real click can arrive as two events.
- **Locked (1.1.68, #2249):** when nothing else applies, the NPC plays `npc_<key>_locked` if a quest
  with a component for that key is `NOT_STARTED` and has a prerequisite that is not `COMPLETED`.
  This holds for **any** NPC component of the quest, not only one on the gated
  `NOT_STARTED` -> `TRIGGER_FOUND` edge. The check reads `getUnmetPrerequisites` and changes nothing.
  No `npc_<key>_locked` entry means silence, which is the leak guard. Rule: docs/quest-engine.md
  section 13. Sample: `quests/npc_sealed_stacks.yml`.
- **Idle (1.1.82, #2417):** lowest of all. A right-click with no other line plays `npc_<key>_idle`
  if it exists; a left-click stays silent. Before this, an NPC was mute to every player who had not
  reached its quest step (Warden Halvard on Event).
- **`advance_message` only on commit (1.1.68, #1764):** components call
  `AbstractQuest.tryAdvanceStateForPlayer`, which returns `true` only when the state write landed,
  and send the line through `AdvanceFeedback.notifyIfCommitted`. A refused advance (prerequisite
  gate, monotonic guard, already at the target) sends nothing. The `Void` `advanceStateForPlayer`
  overloads are unchanged. COMPLETED side effects stay in `performAdvance`.
- **Placeholders:** `%rvnkquests_active_name%` (alias `active`), `active_progress`,
  `active_objective`, `completed_count`. Read from the in-memory progress cache only; `-` when there
  is no data or the player is null (Citizens names and holograms).
- **PAPI isolation:** reach PlaceholderAPI only through `placeholder/PlaceholderRegistrar`, after the
  enabled check. `PlaceholderIsolationTest` fails if the main class links a `me.clip` type.
- An RVNKCore older than 1.5.99-alpha disables both NPC component types with a warning
  (`NpcApi.isPresent()`), instead of throwing `NoClassDefFoundError` during quest registration.

## Guided-quest engine keys (1.1.69, #2263)

Full reference: [docs/quest-engine.md](docs/quest-engine.md) sections 3, 5, 6 and 11.

- **`quest debug fire` gate (#2265):** `util/QaFireGate` is a pure copy of RVNKCore's `NpcClickGate`
  rules. Do not link `NpcClickGate`: RVNK Event ran RVNKCore 1.5.101, which lacks it. Dev/test allow
  any target; other tiers need the TARGET to hold `rvnkcore.qa.subject`; an unknown tier refuses.
  Each attempt writes one INFO audit line through `plugin.getLogger()` (not LogManager, whose level
  can hide INFO). The node is declared at startup, default false, only when RVNKCore has not
  declared it — not in plugin.yml, which would log a duplicate-permission warning on 1.5.102+.
- **`metadata.notify` (#2266):** `quest/QuestNotifyPolicy`. Defaults all true (old behaviour). Read
  in `AbstractQuest.performAdvance` / `start()` and `GenericWorldEventTrigger.announce`. Player
  prefs still apply inside `NotificationServiceImpl`; `announce_completion` stays the master switch.
- **`on_advance` (#2267):** components advance through `quest/ComponentAdvance`, which makes the
  pre-1.1.69 call when the component has no `on_advance`, and otherwise passes
  `DataDrivenQuest.onAdvanceHook` to the 4-argument `tryAdvanceStateForPlayer`. The hook runs per
  committed player (firer and party members), never for a refused advance. New components must
  call `ComponentAdvance`, not the quest directly.
- **`once: server` (#2268):** reward metadata `once=server`; `service/OnceRewards.claimAndFilter`
  claims through `data/IOnceRewardStore` (`quest_once_rewards`, migration V3, insert-ignore) before
  delivery. Fails closed. `/quest reward reset-once` clears records.

## Objective waypoints (1.1.70, #2264)

Full reference: [docs/quest-engine.md](docs/quest-engine.md) section 5 (`waypoint`).

- **Package `waypoint/`.** Pure, unit-tested helpers: `WaypointParser` (the `waypoint` block and
  `metadata.waypoints: auto`), `WaypointResolver` (active set from `state_mapping`, nearest
  same-world pick, progress), `BearingArrow` (8 sectors from yaw), `TrackRequest`
  (`/quest track` grammar), `WaypointPrefs`. Runtime: `WaypointService` (one 10-tick task, bars,
  compass, trail) and `WorldDisplayNames` (RVNKWorlds names through RVNKCore's
  `IRVNKWorldsApiService`, never blocking).
- **No database in the tick.** Prefs (`waypoints_enabled`) and the tracked quest (`tracked_quest`)
  live in `quest_player_preferences`, load async on join, and are cached in the tracker. Quest state
  comes from `AbstractQuest`'s state cache; an uncached state is requested async and skipped.
- **Hook:** `AbstractQuest.performAdvance` calls `WaypointService.onStateCommitted` on the main
  thread after the listener refresh, in a try/catch: auto-track on a start from `NOT_STARTED`,
  untrack on COMPLETED/ABANDONED/NOT_STARTED, re-resolve otherwise.
- `DataDrivenQuest` parses waypoints once at construction (`getActiveWaypoints(state)`); waypoint
  problems join `getEngineKeyProblems()`, so `/quest validate` lists them.
- **Height tag (1.1.87, #2440):** the same-world title adds `▲<gap>`/`▼<gap>` when the target's y
  differs by more than 4 blocks (`WaypointService.heightTag(dy)`, `title(label, m, arrow, tag)`).
  The bar re-renders when the tag changes. The distance stays straight-line.
- `/quest track` on the quest already tracked keeps the start distance. Until the prefs load at
  join, the tick shows nothing.
- **Actionbar beat lines (1.1.87, #2440):** `quest/AdvanceActionbar`. `✓ Reached: <label>` rides
  the commit hook in `ComponentAdvance` (`DataDrivenQuest.objectiveReachHook`); the `on_advance`
  summary is sent after delivery. Two parts of one beat within 3 s are sent as one combined line,
  so neither hides the other. Keys `notify.objective_reach` and `notify.advance_rewards`, default
  true. The Worldforge quests set both false.

## Command Formatting Standards

Use consistent message prefixes in command handlers:
- `&c▶` - Usage instructions
- `&6⚙` - Operations in progress
- `&a✓` - Success messages
- `&c✖` - Error messages
- `&e⚠` - Warnings
- `&7   ` - Additional tips

**Console/Debug**: No emojis, no color codes. Use `LogManager` from RVNKCore for all logging.

## Dependencies

| Dependency | Version | Purpose |
|------------|---------|---------|
| spigot-api | 26.1.2-R0.1-SNAPSHOT | Bukkit API |
| rvnkcore | 1.5.99-alpha | Shared services, ServiceRegistry, LogManager, NPC bridge (provided) |
| placeholderapi | 2.12.3 | `%rvnkquests_*%` expansion (provided, optional; softdepend) |
| snakeyaml | 2.0 | YAML configuration |
| gson | 2.8.9 | JSON serialization |

**Java Version**: 21 (compile target)

**Note**: RVNKCore uses `provided` scope — JAR must be in server plugins folder at runtime. The `lib/rvnkcore-*.jar` file is for IDE reference only.

## Documentation References

### Local Documentation
- [README.md](README.md) - Features, commands, configuration, API usage
- [ROADMAP.md](ROADMAP.md) - Development roadmap and milestone tracking
- **sql-memory** — Status and history: `python scripts/sql-memory/recall.py --bank ravenkraftdev --entity RVNKQuests`

### Parent Board Standards (Cross-cutting)
Documents on Ravenkraft Dev board (`4787f505-e92e-474d-ba54-f5ac7993ccfe`):
- [Coding Standards](../../docs/standard/coding-standards.md) - Java 21 conventions
- [RVNKCore Integration](../../docs/standard/rvnkcore-integration.md) - ServiceRegistry usage patterns
- [Database Patterns](../../docs/standard/database-patterns.md) - Repository pattern, HikariCP

## Development Checklist

Before committing changes:
1. `mvn clean package` - Build succeeds
2. Test on local MCSS server or deploy to test server
3. Verify console output for errors: `/rvnkdev-query <id> errors`
4. Check plugin loads correctly: `/rvnkdev-query <id> plugin RVNKQuests`
5. Validate RVNKCore service registration in logs (8 services)
6. Test key commands: `/quest list`, `/quest start`, `/quest journal`
7. Verify database connectivity and fallback behavior if applicable
