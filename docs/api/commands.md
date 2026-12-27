# RVNKQuests Command Reference

**Version**: 1.1.96 (from `pom.xml` and the command classes at that version)
**Last Updated**: 2026-12-27
**Source**: `src/main/java/org/fourz/RVNKQuests/command/` and `src/main/resources/plugin.yml`

This page lists every `/quest` subcommand that 1.1.96 registers (`QuestCommand.registerCoreCommands()`)
and every `/quest debug` action (`QuestDebugSubCommand`). Each fact comes from the class named in
the table. Mismatches between `plugin.yml`, the usage strings and the code are listed in
[plugin.yml and code mismatches](#pluginyml-and-code-mismatches).

---

## Overview

- **Base command**: `/quest`. **Aliases**: `/quests`, `/q` (`plugin.yml`).
- **Base permission**: `rvnkquests.quest` (default true). Without it every `/quest` call answers
  `You don't have permission to use this command.`
- **Dispatch** (`BaseCommand.execute`): a player-only verb from the console answers
  `This command can only be used by players.` Each subcommand then checks its own permission
  (`BaseSubCommand.execute`). An unknown verb answers `Unknown subcommand: <verb>` and
  `Use '/quest help' for available commands.`
- **Help**: `/quest` or `/quest help` prints `Subcommands (<n>):` with only the verbs the sender has
  permission for, sorted by name. A `*` marks a verb with worked examples. `/quest help <verb>`
  prints the description, usage, "Players only" when it applies, the permission node, and the
  examples. The examples ship in the jar (`SubCommand.getExamples()`), so `/quest help <verb>` on the
  server is the current source for example lines.
- **Tab completion** offers only verbs the sender has permission for, and hides player-only verbs
  from the console.

### How many verbs each sender sees

1.1.96 registers **34** top-level verbs.

| Sender | `Subcommands (n)` | Why |
|--------|-------------------|-----|
| Op | 34 | Ops hold every `default: op` node. `probe` and `trigger` check nodes that `plugin.yml` does not declare; Bukkit gives an undeclared node to ops by default. |
| Default player | 12 | the 12 player verbs below, all `default: true` |

> The bot playbook (2026-12-13) counted 33 and 11. `/quest say` was added on 2026-12-19 (#2702),
> which accounts for the extra verb in both counts.

---

## Player commands

Default `true` in `plugin.yml`. "Console" means the verb runs from the console; most need a player
name there. "Writes" means the command changes stored state.

| Command | Permission | Console | Writes | Class |
|---------|------------|---------|--------|-------|
| `/quest list` | `rvnkquests.list` or `rvnkquests.player` (or op) | Yes | No | `QuestListSubCommand` |
| `/quest start <quest_id> [player]` | `rvnkquests.start`; another player needs `rvnkquests.admin.other` | Yes, with player | Yes | `QuestStartSubCommand` |
| `/quest progress <quest_id> [player]` | `rvnkquests.progress` | Yes, with player | No | `ProgressSubCommand` |
| `/quest abandon <quest_id> [player]` | `rvnkquests.abandon`; another player needs `rvnkquests.admin.other` | Yes, with player | Yes | `QuestAbandonSubCommand` |
| `/quest journal [view\|remove] [quest_id] [player]` | `rvnkquests.journal`; see [journal](#quest-journal) | Yes, with player | `remove`, `assign`, `unassign` | `QuestJournalSubCommand` |
| `/quest menu [filter] [player]` | `rvnkquests.menu`; another player needs `rvnkquests.menu.other` | Yes, with filter and player | No | `QuestMenuSubCommand` |
| `/quest leaderboard [type]` | `rvnkquests.leaderboard` | Yes | No | `QuestLeaderboardSubCommand` |
| `/quest chain <list\|start\|status\|reset> [chain_id] [player]` | `rvnkquests.chain`; `reset` needs `rvnkquests.admin`; `start` for another player needs `rvnkquests.admin.other` | Yes | `start`, `reset` | `QuestChainSubCommand` |
| `/quest prefs [action]` | `rvnkquests.prefs` | Only the admin guide form | Yes (own preferences) | `QuestPrefsSubCommand` |
| `/quest track [<quest_id> [--trail] \| off] [player]` | `rvnkquests.track`; another player needs `rvnkquests.admin` | Yes, with player | Yes (tracked quest) | `QuestTrackSubCommand` |
| `/quest say [<reply> [step]] [--as <player>]` | `rvnkquests.say`; `--as` needs `rvnkquests.admin` and the QA gate | Yes, with `--as` | Yes (conversation step) | `QuestSaySubCommand` |
| `/quest party <invite <player>\|accept\|leave\|list\|disband>` | `rvnkquests.party` | **No** (player only) | Yes (party membership, in memory) | `QuestPartySubCommand` |

### /quest list

Lists the registered quests. `hasPermission()` accepts `rvnkquests.list`, `rvnkquests.player` or op.

### /quest start, /quest abandon, /quest progress

`<quest_id> [player]`. A player without a name acts on themselves. The console must name a player
(`Console must specify a player: /quest start <quest_id> <player>`). For another player, `start` and
`abandon` call `checkOtherPlayerPermission()`: a player sender needs `rvnkquests.admin.other` or
`rvnkquests.admin` (#2633); the console always passes. `progress` has no such check.

### /quest journal

| Form | Permission |
|------|------------|
| `/quest journal [player]` | `rvnkquests.journal`; another player needs `rvnkquests.journal.other` |
| `/quest journal view <quest_id> [player]` | same |
| `/quest journal remove <quest_id> [player]` | also `rvnkquests.journal.remove` |
| `/quest journal assign <quest_id> <player>` | `rvnkquests.journal.staff`; offline players allowed |
| `/quest journal unassign <quest_id> <player>` | `rvnkquests.journal.staff` |

### /quest menu

`[filter] [player]`. Filters: `active` (`a`), `available` (`av`), `completed` (`c`); anything else
shows all. The console must give a filter and a player.

### /quest leaderboard

`[type]`, default `quests`. Types (name or alias): `MOST_COMPLETED` / `quests`,
`FASTEST_COMPLETION` / `fastest`, `DAILY_CHAMPION` / `today`, `WEEKLY_CHAMPION` / `week`,
`STREAK_MASTER` / `streak`. Shows the top 10.

### /quest chain

| Action | Notes |
|--------|-------|
| `list` (`ls`) | chains |
| `start <chain_id> [player]` | another player needs `rvnkquests.admin.other` |
| `status <chain_id> [player]` (`info`) | progress through a chain |
| `reset <chain_id> <player>` | `rvnkquests.admin` only (`You don't have permission to reset chain progress`) |

### /quest prefs

| Action | Effect |
|--------|--------|
| (none) | show settings |
| `toggle` | all quest notifications on or off |
| `enable <type>`, `disable <type>` | one notification type |
| `quiet <startHour> <endHour>`, `quiet disable` | quiet hours |
| `channel <type> <channel> <on\|off>` | delivery channel per type |
| `waypoints <on\|off>` (`waypoint`) | objective waypoints (#2264) |
| `guide <qa\|event\|tour> <on\|off>` (`guides`) | guide bars (#2591) |
| `<player\|uuid> guide <qa\|event\|tour> <on\|off>` | admin form; needs `rvnkquests.admin` or op; the only form the console can run |

### /quest track

`/quest track <quest_id> [--trail]` points a waypoint at the next objective of a started quest;
`--trail` also shows a 5-second particle line. `/quest track off` clears it. One tracked quest per
player. A `[player]` that is not the sender needs `rvnkquests.admin`.

### /quest say

Chooses a reply in an NPC conversation (`NPC_DIALOGUE`, #2702). The clickable reply lines in chat
run this command. With `--as <player>` staff or the console choose for another online player. That
form goes through `QaFireGate`: the sender needs `rvnkquests.admin` (or op); on Dev any target is
allowed; on other tiers only a target with `rvnkcore.qa.subject`; an unknown tier refuses. Each
`--as` attempt is logged at INFO.

### /quest party

Players only. `invite <player>`, `accept`, `leave`, `list`, `disband` (#1982).

---

## Staff and admin commands

All `default: op`. "Console" is Yes for every row: none of these is player-only.

| Command | Permission | Writes | Class |
|---------|------------|--------|-------|
| `/quest item <item_name> [player]` | `rvnkquests.item` | Yes (gives an item) | `QuestItemSubCommand` |
| `/quest state <quest_id> <state> [player]` | `rvnkquests.state` | **Yes** | `QuestStateSubCommand` |
| `/quest trigger <player\|--all> <quest_id> [--world <name>] [--force]` | `rvnkquests.admin.trigger` (**not in plugin.yml**) | **Yes** | `QuestTriggerSubCommand` |
| `/quest complete <quest_id> [player]` | `rvnkquests.admin.complete` | **Yes**, grants rewards | `QuestCompleteSubCommand` |
| `/quest reset <quest_id> [player]` | `rvnkquests.admin.reset` | **Yes** | `QuestResetSubCommand` |
| `/quest objective <quest_id> <objective_id> <set <value>\|complete\|reset> [player]` | `rvnkquests.admin.objective` | **Yes** | `QuestObjectiveSubCommand` |
| `/quest reload [reset\|reseed\|<quest_id>]` | `rvnkquests.admin.reload` (or op) | Yes, see below | `QuestReloadSubCommand` |
| `/quest mobs <kill\|list>` | `rvnkquests.admin.mobs` (or op) | `kill` | `QuestMobsSubCommand` |
| `/quest config <enable\|disable\|list> [quest_id\|all]` | `rvnkquests.admin.config` (or op) | `enable`, `disable` | `QuestConfigSubCommand` |
| `/quest validate` | `rvnkquests.admin.validate` (or op) | No | `QuestValidateSubCommand` |
| `/quest probe <player> \| <world> <x> <y> <z> [radius]` | `rvnkquests.admin.probe` (**not in plugin.yml**) | No | `QuestProbeSubCommand` |
| `/quest world <list\|ensure> <quest>` | `rvnkquests.admin` | `ensure` activates worlds through RVNKWorlds | `QuestWorldSubCommand` |
| `/quest guide <player[,player]> [set <qa\|event\|tour> <world> <x> <y> <z> [n/m] [#issue] <label> \| pass \| clear]` | `rvnkquests.admin` | Yes (guide bar) | `QuestGuideSubCommand` |
| `/quest debug <action> ...` | `rvnkquests.admin` (or op) | depends, see [/quest debug](#quest-debug) | `QuestDebugSubCommand` |

### Quest authoring (admin)

| Command | Permission | Writes | Class |
|---------|------------|--------|-------|
| `/quest create <id> <name...>` | `rvnkquests.admin.create` | **Yes** (DB) | `QuestCreateSubCommand` |
| `/quest delete <id> confirm` | `rvnkquests.admin.delete` | **Yes**, permanent; objectives and rewards cascade | `QuestDeleteSubCommand` |
| `/quest edit <id> <description\|category\|repeatable\|cooldown\|metadata\|prerequisite> <value>` | `rvnkquests.admin.edit` | **Yes**, then hot-reloads the quest | `QuestEditSubCommand` |
| `/quest component <add\|del\|list> <quest_id> [comp_id] [json]` | `rvnkquests.admin.edit` | `add`, `del` | `QuestComponentSubCommand` |
| `/quest def-objective <add\|del\|list> <quest_id> [obj_id] [type] [target] [amount] [desc]` | `rvnkquests.admin.edit` | `add`, `del` | `QuestDefObjectiveSubCommand` |
| `/quest reward <add\|remove\|list\|reset-once> <quest_id> ...` | `rvnkquests.admin.edit` | all but `list` | `QuestRewardSubCommand` |
| `/quest export <quest_id\|all>` | `rvnkquests.admin.export` | **Yes**: writes `plugins/RVNKQuests/quests/<id>.yml` | `QuestExportSubCommand` |
| `/quest import <filename\|all>` | `rvnkquests.admin.import` | **Yes**: upserts definitions from YAML | `QuestImportSubCommand` |

Notes:

- `/quest edit <id> prerequisite <add|remove|clear|list> [questId]` has its own sub-actions.
  `/quest edit <id> metadata <json>` replaces the metadata; `metadata <key> <value>` merges one
  scalar key (#2353).
- `/quest reward reset-once <quest_id> [reward_id]` lets `once:server` rewards fire again (#2268).
- `/quest delete` does nothing without the literal `confirm`.
- `/quest trigger --force` bypasses the `required_state` check.

### /quest reload

| Form | Effect |
|------|--------|
| `/quest reload` | reloads the configuration and applies the configured log level |
| `/quest reload <quest_id>` | hot-reloads one quest from the database (not in the usage line) |
| `/quest reload reset` | full reload; `QuestManager.cleanupQuests()` then `initializeQuests()`. Player progress in the database is not reset (the code has a TODO for it). |
| `/quest reload reseed` | re-seeds definitions from config (`QuestDefinitionSeeder`), then the same quest reset |

---

## /quest debug

`QuestDebugSubCommand`. Needs `rvnkquests.admin` or op. Every action runs from the console. Some
actions call a second class with its own permission, listed in the table.

| Action (alias) | Writes | Tier gate | Notes |
|----------------|--------|-----------|-------|
| `diagnostics` (`diag`) | No | — | plugin version, registered quests and their state counts, system health |
| `list` (`ls`) | No | — | registered quests |
| `player [name]` (`p`) | No | — | a player's quest progress |
| `loglevel [level]` (`level`) | **Yes**: saves `general.logLevel` to `config.yml` | — | No level: shows the current value. Persists across restarts; set it back to WARNING. |
| `seed <minimal\|standard\|stress\|cleanup [uuid]\|status>` | **Yes** except `status` | — | `SeedSubCommand`, also needs `rvnkquests.admin.seed` |
| `setstate <quest_id> <state> [player]` | **Yes**, no transition check | — | `QuestSetStateSubCommand`, also needs `rvnkquests.admin.debug`. States: `NOT_STARTED`, `TRIGGER_FOUND`, `QUEST_ACTIVE`, `OBJECTIVE_FOUND`, `COMPLETED`, `ABANDONED`. Setting `COMPLETED` fires the rewards. |
| `setup` | **Yes**: runs `lp group ... permission set` commands | — | Needs LuckPerms. Grants `rvnkquests.admin` to `admin`; `rvnkquests.admin.reset` and `.complete` to `moderator`; `list`, `start`, `abandon`, `progress`, `journal`, `leaderboard`, `chain` to `default`. |
| `preflight <quest> [--no-load] [--force]` (`pf`) | Loads and releases chunks | Dev loads by default; other tiers only with `--force` | `QuestPreflightSubCommand`. `--no-load` reports without loading. It never activates a world. |
| `party [player]` | No | — | live parties and member positions |
| `coords <quest>` | No | any tier | `QuestCoordsSubCommand`; reads only the definition |
| `drift <quest>` | No | any tier | `QuestDriftSubCommand`; diffs on-disk YAML against the live definition |
| `fire <quest> <component> <player>` | **Yes**: real state, can deliver real rewards | Dev: any online target. Other tiers: target must hold `rvnkcore.qa.subject`. Unknown tier: refused. | `QuestFireSubCommand`; INFO audit line per attempt |
| `trace <player\|off\|status>` | Attaches a sink in the write chain | Dev only | `QuestTraceSubCommand` |
| `session <start\|end\|status> [player]` | **Yes**: restores player quest state on `end`; raises the log level in memory | Dev only | `QuestSessionSubCommand` |
| `waypoint <player>` (`wp`) | No | — | tracked quest, resolved waypoint, distance, style |
| `flags <player> <quest> [set\|clear <flag>]` | `set`, `clear` | — | `QuestFlagsSubCommand`; dialogue flags (#2702), hidden `~` flags marked |

"Dev" is decided by `ServerTier.resolve()` from RVNKCore's server id (`dev` or `test`).

### Commands that look read-only but write

From the bot playbook list, checked against the code:

| Command | What it changes |
|---------|-----------------|
| `/quest debug setup` | LuckPerms group permissions on the server |
| `/quest export <id\|all>` | writes `<id>.yml` files under `plugins/RVNKQuests/quests/` |
| `/quest debug preflight <quest>` without `--no-load` | loads chunks on Dev (or with `--force`) and releases the ones it loaded. It writes no quest or player data. |
| `/quest debug loglevel <level>` | `config.yml` (`general.logLevel`) |

---

## Permission nodes

From `src/main/resources/plugin.yml`. No node has `children:`.

### Player (default true)

`rvnkquests.quest` (base), `rvnkquests.list`, `rvnkquests.menu`, `rvnkquests.start`,
`rvnkquests.abandon`, `rvnkquests.progress`, `rvnkquests.journal`, `rvnkquests.party`,
`rvnkquests.leaderboard`, `rvnkquests.chain`, `rvnkquests.prefs`, `rvnkquests.track`,
`rvnkquests.say`, `rvnkquests.player` (checked only by `/quest list`).

### Staff and admin (default op)

| Node | Checked by |
|------|------------|
| `rvnkquests.item` | `item` |
| `rvnkquests.state` | `state` |
| `rvnkquests.trigger` | **nothing**; `trigger` checks `rvnkquests.admin.trigger` |
| `rvnkquests.menu.other` | `menu <filter> <player>` |
| `rvnkquests.journal.other` | `journal ... <player>` |
| `rvnkquests.journal.remove` | `journal remove` |
| `rvnkquests.journal.staff` | `journal assign`, `journal unassign` |
| `rvnkquests.admin` | `debug`, `world`, `guide`, `chain reset`, `track`/`prefs`/`say --as` for others, the debug tools `coords`, `drift`, `fire`, `trace`, `session`, `flags`, `preflight` |
| `rvnkquests.admin.complete` | `complete` |
| `rvnkquests.admin.reset` | `reset` |
| `rvnkquests.admin.objective` | `objective` |
| `rvnkquests.admin.other` | `start`, `abandon`, `chain start` for another player |
| `rvnkquests.admin.reload` | `reload` |
| `rvnkquests.admin.mobs` | `mobs` |
| `rvnkquests.admin.config` | `config` |
| `rvnkquests.admin.validate` | `validate` |
| `rvnkquests.admin.create` | `create` |
| `rvnkquests.admin.delete` | `delete` |
| `rvnkquests.admin.edit` | `edit`, `component`, `def-objective`, `reward` |
| `rvnkquests.admin.export` | `export` |
| `rvnkquests.admin.import` | `import` |
| `rvnkquests.admin.debug` | `debug setstate` |
| `rvnkquests.admin.seed` | `debug seed` |

Other nodes the code checks: `rvnkquests.admin.trigger`, `rvnkquests.admin.probe` (not declared),
and `rvnkcore.qa.subject` (RVNKCore's QA group, checked on the target player by `QaFireGate`).

---

## plugin.yml and code mismatches

| Item | plugin.yml / usage text | Code |
|------|-------------------------|------|
| `/quest trigger` permission | declares `rvnkquests.trigger` | checks `rvnkquests.admin.trigger`, which is not declared. On a plain Bukkit server ops still pass; a LuckPerms grant of `rvnkquests.trigger` does nothing. |
| `/quest probe` permission | not declared | checks `rvnkquests.admin.probe` |
| `rvnkquests.admin` | "Catch-all admin access — grants all quest management commands" | has no `children:`. It does not grant `rvnkquests.admin.complete`, `.reset`, `.reload`, `.edit` and the rest. A non-op whose only node is `rvnkquests.admin` (what `/quest debug setup` gives the `admin` group) cannot run those verbs. |
| `/quest trigger` usage line | `/rvnkquests trigger ...` | there is no `/rvnkquests` command; the verb is `/quest trigger` |
| `/quest complete`, `/quest reset` usage lines | `<player>` required | `[player]`: a player sender acts on themselves |
| `/quest reload` usage line | `[reset\|reseed]` | also accepts a quest id for a one-quest hot reload |
| `/quest debug setstate` usage | `<player>` required | `[player]`, the same rule as above |
| `plugin.yml` `commands.quest.usage` | lists 10 player verbs | `chain`, `party` and every staff verb are missing; `/quest help` is the complete list |

No verb is registered without a class, and no command class is left unregistered:
`QuestCoordsSubCommand`, `QuestDriftSubCommand`, `QuestFireSubCommand`, `QuestFlagsSubCommand`,
`QuestPreflightSubCommand`, `QuestSessionSubCommand`, `QuestSetStateSubCommand`,
`QuestTraceSubCommand` and `SeedSubCommand` are reached through `/quest debug`.
