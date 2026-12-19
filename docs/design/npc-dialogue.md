# NPC_DIALOGUE: design for review (#2594, D1 of epic #2701)

Status: **approved (section 10) and built in RVNKQuests 1.1.94** (fourz/Ravenkaft-Dev#2702, D2). The
reference for authors is `docs/quest-engine.md` section 13. Section 11 lists where the build differs
from this text.

All code references are to RVNKQuests `origin/icarus/dev` at `ed6e7ca` (1.1.91). A path without a
prefix is under `src/main/java/org/fourz/RVNKQuests/`.

Decided before this design (not open here):

- A player chooses by clicking a line in chat. The click runs `/quest say <choice>`. The QA bot
  chooses by running the same command.
- The conversation is written inside the quest YAML, as an `NPC_DIALOGUE` component.
- A choice can: branch the quest, set or clear a per-player flag, show only when a condition holds
  (item, lore discovery, flag, finished quest), and give or take (rewards and costs).

---

## 1. Goals and non-goals

### Goals

1. An NPC can hold a short conversation with a player: NPC lines, then 1 to 6 clickable replies.
2. A reply can move the quest forward, record the player's path, set or clear flags, give
   rewards, and take items or currency.
3. A reply can be hidden until a condition holds.
4. One click on an NPC still gives one voice. The dialogue fits into the existing
   `NpcInteractionCoordinator` rule, it does not compete with it.
5. A wrong, old or forged `/quest say` does nothing and says why in one line.
6. The QA bot can play every branch with commands only, and read the result with
   `/quest progress`.
7. `quest validate` and `/quest debug preflight` catch every broken reference before a player
   finds it.

### Non-goals

- No free-text input. The player picks from the shown replies only.
- No NPC movement, animation or voice. Text only.
- No dialogue in RVNKLore. The `npc_<key>_<context>` lore lines (#2214) stay as they are, for
  NPCs with no conversation.
- No backwards state moves. The state machine stays linear and monotonic (see 3.2).
- No party fan-out of a choice. A choice is personal (see 5.4).
- No persistence of an open conversation across a restart. The player clicks the NPC again.
- No GUI (inventory menu) variant. Chat only.

---

## 2. What exists today (grounding)

### 2.1 NPC components and the coordinator

- `NPC_INTERACT` (trigger), `TALK_TO` and `DELIVER` (objectives) implement `NpcQuestComponent`
  (`npc/NpcQuestComponent.java:14-42`). Each one is a Bukkit listener on
  `RvnkNpcInteractEvent`, matched by RVNK NPC key and click type
  (`npc/NpcQuestComponent.java:37-41`, `npc/NpcClickFilter.java:34-41`).
- Components never speak. They report their advance to `NpcInteractionCoordinator` with
  `recordAdvance` (`npc/NpcInteractionCoordinator.java:139-144`). The coordinator runs at
  `MONITOR` priority, waits for the advances, and sends at most one line per click
  (`npc/NpcInteractionCoordinator.java:171-205`). Priority: `done` > `offer` > `active` >
  `locked` > `idle` (`npc/DialogueContext.java:13-31`).
- A line is formatted as `<NPC name>: <line>` with `&` colours
  (`npc/NpcInteractionCoordinator.java:390-394`).
- The coordinator finds components by walking the live quest list, so there is no registry to
  go stale on reload (`npc/NpcInteractionCoordinator.java:470-485`). It is built and registered in
  `RVNKQuests.java:411-431`.
- An NPC key that no NPC carries is a warning at load (`npc/NpcInteractionCoordinator.java:416-464`)
  and a preflight BLOCKER (`command/QuestPreflightSubCommand.java:495-526`).
- A component that is a `Listener` with no `@EventHandler` is an accepted pattern: `COMMAND` and
  `WORLD_EVENT` do this (`factory/QuestComponentFactory.java:277-283`).
- `/rvnk npc click <key> <player> [right|left]` fires the same event as a real click
  (rvnktools `NpcArgs.java:135`, `service/npc/NpcClickSimulator.java`). The bot can use it.

### 2.2 State machine

- States are linear: `NOT_STARTED` 0, `TRIGGER_FOUND` 1, `QUEST_ACTIVE` 2, `OBJECTIVE_FOUND` 3,
  `COMPLETED` 4 (`quest/AbstractQuest.java:554-563`). A component advance must go forward
  (`quest/AbstractQuest.java:479-489`, `:572-579`).
- The prerequisite and permission gates run only on the start edge: `NOT_STARTED` to
  `TRIGGER_FOUND` or `QUEST_ACTIVE` (`quest/AbstractQuest.java:496-497`). A jump from
  `NOT_STARTED` straight to `COMPLETED` skips both gates.
- `tryAdvanceStateForPlayer(uuid, state, ctx, onCommit)` returns true only when the write
  committed, and runs `onCommit` only then (`quest/AbstractQuest.java:271-293`). Every component
  advances through `ComponentAdvance.tryAdvance` (`quest/ComponentAdvance.java:35-42`).
- State changes for one player are serialised on a per-player chain (`quest/AbstractQuest.java:92-100`).
- `state_mapping` is the gate: the factory injects the bucket state as `required_state`
  (`factory/QuestComponentFactory.java:213-226`). A component is built once and cached by id
  (`factory/QuestComponentFactory.java:203-205`). A component listed under two states keeps the
  first bucket's `required_state`, so it fires in one state only.
- Branching today is `sets_path` / `requires_path` on a component, stored in
  `quest_progress.path_choice` (`objective/generic/GenericTalkToObjective.java:112`, `:121-123`;
  `quest/AbstractQuest.java:964-1027`; docs/quest-engine.md section 9).

### 2.3 Rewards and costs

- `on_advance` gives rewards when a component's advance commits (`reward/OnAdvanceRewards.java:16-54`;
  delivery `quest/DataDrivenQuest.java:307-344`). Run-once rewards go through
  `OnceRewards.claimAndFilter` (`service/OnceRewards.java:82`).
- `DELIVER` checks the item before the advance and takes it only after the advance commits
  (`objective/generic/GenericDeliverObjective.java:191-199`, `:210-213`, `:230-247`). Item
  matching is `DeliverItemMatch.from(config)` (`objective/generic/DeliverItemMatch.java:59`).
- Currency can only be paid today: `VaultPayments.deposit` exists, `withdraw` does not
  (`service/reward/VaultPayments.java:33-36`).

### 2.4 Progress storage

- `quest_progress` has `path_choice` and a `metadata JSON` column
  (`src/main/resources/schema/mysql.sql:5-21`). `QuestProgressDTO.metadata` exists
  (`data/dto/QuestProgressDTO.java:24`) but no code writes progress metadata today
  (`withMetadata`, `data/dto/QuestProgressDTO.java:114`, has no caller).
- The YAML fallback store does not save progress metadata. It writes `state`, `pathChoice`,
  `startedAt` and `completedAt` only (`data/QuestProgressYamlRepository.java:304-308`).
- `updateQuestState` and `setPathChoice` both read the cached row, copy it with one change, and
  write the whole row (`service/QuestProgressServiceImpl.java:201-217`, `:245-264`).
- Reset, abandon and repeat all go through `resetQuestProgress`, which deletes the row
  (`service/QuestProgressServiceImpl.java:267-282`; callers `command/QuestAbandonSubCommand.java:113`,
  `service/RepeatableQuestServiceImpl.java:336`, `quest/QuestManager.java:698`,
  `ui/QuestDetailMenu.java:287`).
- The run-once reward store is the model for a small per-key table with a YAML twin:
  `data/IOnceRewardStore.java:18-44`, `OnceRewardRepositoryImpl`, `OnceRewardYamlStore`, chosen
  in `RVNKQuests.java:155-160`, table in `schema/mysql.sql:57-64`, migration
  `src/main/resources/db/V3__add_once_rewards.sql`.

### 2.5 Clickable chat

- RVNKCore's `ChatService` has no click helper (rvnktools
  `rvnkcore/util/chat/ChatService.java`). `LinkMaker` makes URL links only and lives in the
  rvnktools plugin, not the API.
- The working pattern is the Bungee chat API with `ClickEvent.Action.RUN_COMMAND`, as in
  rvnktools `command/manager/commands/TpaCommand.java:68-77`. RVNKQuests already uses the Bungee
  chat API (`RVNKQuests.java:559-560`).

### 2.6 YAML import and validation

- `quest import` reads `metadata` as plain nested maps and lists
  (`data/QuestYamlRepository.java:77-85`, `:183-194`). The whole component config is stored in
  `quest_definitions.metadata` JSON, so a nested `nodes` block needs no schema change. `on_advance`
  already rides this path (`reward/OnAdvanceRewards.java:44-45`).
- `quest validate` fails a quest on bad state names and on component constructor errors, and warns
  on engine-key problems (`command/QuestValidateSubCommand.java:106-123`).
- Preflight checks NPC components (`command/QuestPreflightSubCommand.java:182-194`) and state
  mapping (`:305-340`).
- `ConditionEvaluator` already checks `QUEST_STATE` and `ITEM_IN_INVENTORY` for the DB objective
  model (`service/ConditionEvaluator.java:111-120`).
- `ILoreIntegration.hasDiscovered(playerId, loreId)` is async and returns false without RVNKLore
  (`integration/ILoreIntegration.java:158-169`).

---

## 3. The component

### 3.1 Shape

`NPC_DIALOGUE` is a new `ObjectiveType`. Like the other NPC components it implements
`NpcQuestComponent`, so key validation, preflight and the `locked` / `active` fallback all see it.
It has **no** `@EventHandler`. The coordinator opens it (section 4.1). This is the
`COMMAND` / `WORLD_EVENT` pattern.

Component keys:

| Key | Required | Meaning |
|---|---|---|
| `objective_type` | yes | `NPC_DIALOGUE` |
| `npc_key` | yes | RVNK NPC key, `[a-z0-9_-]{1,48}`, as on `TALK_TO` |
| `click` | no | `right` (default), `left`, `any` |
| `requires_path` | no | open only for players on this path |
| `start` | yes | id of the first node |
| `timeout_seconds` | no | idle time before the conversation closes; default 120, 10 to 600 |
| `max_distance` | no | blocks from the NPC at `/quest say` time; default 8; 0 = no check |
| `description` | no | text for `%rvnkquests_active_objective%` |
| `nodes` | yes | map of node id to node |

Node keys:

| Key | Required | Meaning |
|---|---|---|
| `npc` | yes | list of NPC lines (or one string); `&` colours allowed; max 4 lines |
| `options` | no | list of options, max 6; a node with no options ends the conversation after its lines |

Option keys:

| Key | Required | Meaning |
|---|---|---|
| `id` | yes | `[a-z0-9_-]{1,24}`, unique in the component; this is what `/quest say` takes |
| `text` | yes | the clickable line; max 100 characters |
| `if` | no | list of conditions; all must hold (section 5.1) |
| `locked_text` | no | when set, a failed `if` shows this grey, unclickable line instead of hiding the option |
| `goto` | no | next node id |
| `end` | no | `true` closes the conversation; the default when there is no `goto` |
| `sets_path` | no | writes `path_choice`, as `sets_path` on other components |
| `advance_state` | no | moves the quest forward (section 5.2) |
| `set_flag` / `clear_flag` | no | list of flag names (section 5.2) |
| `give` | no | list of rewards, same entry shape as `on_advance` |
| `take` | no | `items:` list (`DeliverItemMatch` keys plus `amount`) and/or `currency: <n>` |

One component sits under **one** `state_mapping` state. Use a second component for a second
state (section 2.2 explains why).

### 3.2 Full example

Demo quest for D2. Dev only, Shadowrealm, Gloamwick (`world` -628 79 744). The NPC text is a
placeholder; calyx-story-weaver writes the final lines in D2. The voice follows the 2026-12-10
Shadowrealm NPC workshop (Archivist understudies who slip out of character).

```yaml
quest_id: qa2701_dialogue
name: The Lamps of Gloamwick
description: (Dev only, QA demo for #2702) The lamplighter of Gloamwick has a problem with the lamps.
repeatable: false
cooldown_minutes: 0
metadata:
  components:
    trig_lamplighter:
      type: NPC_INTERACT              # first click: offers the quest (existing component)
      npc_key: gloam_misprint
      advance_state: QUEST_ACTIVE
    talk_lamplighter:
      objective_type: NPC_DIALOGUE    # later clicks: the conversation
      npc_key: gloam_misprint
      start: greet
      timeout_seconds: 20             # short, so the bot can test the timeout
      description: Talk to the lamplighter about the lamps
      nodes:
        greet:
          npc:
          - "&7*squints at a page* &fI am... no. Wrong line. Again."
          - "You are here about the lamps?"
          options:
          - id: lamps
            text: "Yes. Why are the lamps dark?"
            goto: lamps
          - id: name                  # shown once: hidden after the flag is set
            text: "You said a different name just now."
            if:
            - lacks_flag: heard_name
            set_flag: [heard_name]
            goto: misprint
          - id: bye
            text: "Never mind."
            end: true
        misprint:
          npc:
          - "I am Misprint. Forget that. The real lamplighter is... away."
          options:
          - id: back
            text: "About the lamps..."
            goto: lamps
        lamps:
          npc:
          - "The wicks are dry. Four measures of glowdust would wake them."
          options:
          - id: relight               # ending A; gated option; give + take
            text: "Here is the glowdust. Light them."
            if:
            - has_item: {item_type: GLOWSTONE_DUST, amount: 4}
            locked_text: "(You need 4 glowstone dust.)"
            take:
              items:
              - {item_type: GLOWSTONE_DUST, amount: 4}
            sets_path: KEEPER
            advance_state: COMPLETED
            give:
            - {reward_id: keeper_xp, type: EXPERIENCE, value: points, amount: 100}
            goto: end_keeper
          - id: snuff                 # ending B
            text: "Leave them dark. The dark suits this town."
            sets_path: SNUFFER
            advance_state: COMPLETED
            give:
            - {reward_id: snuffer_xp, type: EXPERIENCE, value: points, amount: 25}
            goto: end_snuff
          - id: who                   # gated on the flag
            text: "Who writes your lines, Misprint?"
            if:
            - has_flag: heard_name
            goto: author
        author:
          npc:
          - "&7*whispers* &fThe Archivist. Do not tell them I said so."
          options:
          - id: back2
            text: "About the lamps..."
            goto: lamps
        end_keeper:
          npc:
          - "The lamps wake, one by one. Gloamwick remembers its streets."
        end_snuff:
          npc:
          - "Dark it stays. Somewhere, a page turns by itself."
  state_mapping:
    NOT_STARTED:
    - trig_lamplighter
    QUEST_ACTIVE:
    - talk_lamplighter
rewards:
  qa2701_dialogue_xp:
    type: EXPERIENCE
    value: points
    amount: 10
```

What the player sees after the second click (option lines are clickable; hover says
`Click to say this`):

```
Misprint: *squints at a page* I am... no. Wrong line. Again.
Misprint: You are here about the lamps?
  [1] Yes. Why are the lamps dark?
  [2] You said a different name just now.
  [3] Never mind.
```

Each option line runs `/quest say <id> <step>`, for example `/quest say lamps 1`. `<step>` is the
conversation's step counter (section 4.3).

---

## 4. `/quest say` and the session

### 4.1 Opening a conversation

1. The player clicks the NPC. Components on that key run as today.
2. At `MONITOR`, the coordinator first waits for the click's advances (as today).
3. If an advance **committed**, the coordinator speaks its lore line (`offer`, `active`, `done`)
   as today, and no conversation opens on this click. The player clicks again to talk. This keeps
   "one click, one voice".
4. If no advance committed, the coordinator looks for an `NPC_DIALOGUE` component on this key and
   click whose state is the player's current state and whose `requires_path` matches.
5. If one is found, it opens a session and shows the start node. The fallback, `locked`, `idle`
   and `wrong_item_message` lines are not sent for this click.
6. If two quests have an open dialogue on the same NPC for this player, the coordinator picks one:
   the quest in the higher state, then the lower quest id. Preflight warns about shared keys
   (section 6.2). See open question 3.

New coordinator code: a dialogue lookup in the no-commit branches of `onNpcInteract`
(`npc/NpcInteractionCoordinator.java:184-204`), before `speakResolved`.

### 4.2 Session

- A session belongs to one player and one NPC. A player has at most one session. Opening a
  conversation with another NPC closes the old one.
- In memory only: `Map<UUID, DialogueSession>`. A session holds quest id, component id, NPC key,
  NPC location, current node id, step counter, the option ids shown at this step, open time and
  last-activity time. It holds ids, not objects, so a `/quest reload` cannot leave it pointing at
  an old definition.
- The session closes when:
  - a node with no options is shown (an end node), or an option with `end: true` is chosen;
  - `timeout_seconds` pass with no `/quest say` (checked lazily on the next say, and by a sweep
    every 30 seconds to free memory);
  - the player quits, dies, or changes world;
  - the quest state is no longer the component's state at the next say (the quest moved on
    another way);
  - the quest or the component is gone after a reload.

### 4.3 The command

```
/quest say                        show the current node again (chat scrolled away)
/quest say <id> [step]            choose an option
/quest say <id> <step> --as <p>   console and staff: choose for player <p> (QA)
```

- `<id>` is the option id. A number `1..6` also works and means the option at that place in the
  current list (for players who type). The bot uses ids, because numbers shift when a gated option
  is hidden.
- `<step>` is set by the click line. Typed commands leave it out, and then the current node is
  meant. When `<step>` is given and is not the current step, the choice is refused: the player
  clicked an old line.

Order of checks. The first one that fails gives its line and nothing changes:

| Check | Line to player |
|---|---|
| sender is a player, or `--as` with permission | usage line |
| session exists and is not timed out | `You are not in a conversation.` |
| quest and component still exist; state still matches | `The conversation has ended.` (session closes) |
| player within `max_distance` of the NPC, same world | `You are too far from <NPC>.` (session stays open) |
| no choice from this player is still being applied | `One moment...` |
| `<step>` matches, `<id>` was shown at this step, its `if` holds now | `That choice is no longer open.` |
| `take` can be paid now | `You do not have what that needs.` |

A forged id, an id from another node, an id hidden by a condition and an old click all get the
same line. The server never trusts the click: it checks the id against the options it showed and
checks the conditions again.

`/quest say` with an option is limited to one call per 500 ms per player. A faster call is
ignored with no line.

### 4.4 Permissions

- `rvnkquests.say`, default `true`, in the player block of `plugin.yml` (`src/main/resources/plugin.yml:30-69`).
  The click runs the command as the player, so the player needs it.
- `--as <player>` needs `rvnkquests.admin` and passes `QaFireGate` (`util/QaFireGate.java`), the
  same tier rule as `/quest debug fire`: any target on Dev, only targets with
  `rvnkcore.qa.subject` elsewhere. This gives console support for QA.

---

## 5. Conditions and effects

### 5.1 Conditions (`if:`)

All conditions in the list must hold. They are checked when a node is shown (to pick which
options show) and again at `/quest say`.

| Condition | Holds when | Source |
|---|---|---|
| `has_item: {item_type, custom_name / item_name, lore_item_id, amount}` | the inventory holds `amount` (default 1) matching items, any slot | `DeliverItemMatch` |
| `lacks_item: {...}` | the opposite | same |
| `has_discovery: <lore id>` | the player discovered that lore entry; false without RVNKLore | `ILoreIntegration.hasDiscovered` |
| `has_flag: <flag>` | the flag is set | flag store (section 7) |
| `lacks_flag: <flag>` | the flag is not set | flag store |
| `quest_done: <quest id>` | that quest is `COMPLETED` for the player | progress service |
| `path: <PATH>` | this quest's `path_choice` equals the value | `getPathChoiceCached` |

`<flag>` alone means a flag of this quest. `<quest_id>:<flag>` reads a flag of another quest.

`has_discovery` and `quest_done` are async. The node is shown after all its conditions resolve,
on the main thread. A condition that fails to resolve counts as false (the option hides).

An option with `take` also needs the player to be able to pay. If they cannot, the option is
treated as a failed condition (hidden, or `locked_text`). So an author does not need to repeat the
item in `if`. The example above repeats it only to make the gate visible.

### 5.2 Effects

Applied in this order, only after every check in 4.3 passed:

1. **No `advance_state`:** on the main thread, at once: `take`, `sets_path`, flags, `give`, then
   show the `goto` node or close.
2. **With `advance_state`:**
   1. `sets_path` is written first, as `TALK_TO` does (`GenericTalkToObjective.java:121-123`), so
      the next state's components see it.
   2. The advance runs through `tryAdvanceStateForPlayer(uuid, state, null, onCommit)`
      (`quest/AbstractQuest.java:289-293`). Solo: no party context (section 5.4).
   3. Only if it **commits**: `take`, flags, `give` (in `onCommit`, hopped to the main thread), then
      the `goto` node. This is the `DELIVER` rule: check before, take after commit.
   4. If it is **refused**: nothing is taken or given, no flag changes, the session closes with
      `Nothing happens.` and a debug log line with the refusal reason.

Rules for each effect:

- `advance_state` must be a later state than the component's state. Under `NOT_STARTED` it may
  only be `TRIGGER_FOUND` or `QUEST_ACTIVE`, so the prerequisite and permission gates still run
  (`quest/AbstractQuest.java:496-497`). The two endings of a quest are two options that both
  advance to the same state with different `sets_path`.
- `set_flag` / `clear_flag` write only this quest's flags.
- `give` uses the `on_advance` entry shape and the same parser (`OnAdvanceRewards.parse`), and is
  delivered with `IRewardService.deliverRewards`, like `deliverOnAdvance`
  (`quest/DataDrivenQuest.java:307-344`). `once: server` works as on `on_advance`.
- **No farming.** An option with `give` and no `advance_state` gives only once per player per
  quest run. The engine records this as a hidden flag `~gave.<component>.<option>` in the flag
  store and skips the rewards when the flag is set. The option still shows and its other effects
  still run.
- `take.items` takes from the main hand first, then the inventory (`DELIVER`'s `takeItems`,
  `GenericDeliverObjective.java:256`).
- `take.currency` needs a new `VaultPayments.withdraw` (Vault `has` then `withdrawPlayer`). With no
  economy the option is treated as not payable (hidden).
- After an advance to `COMPLETED`, the quest's own `rewards:` fire as for any completion. The
  option's `give` fires in addition, so endings can differ in reward.

### 5.3 Logging and journal

- Each choice: one debug line `DIALOGUE <player> <quest>/<component> node=<n> say=<id> -> <effects>`.
- `sets_path` records a journal entry as today (`service/QuestProgressServiceImpl.java:255-259`).
- `give` records `rewardClaimed` as `on_advance` does.

### 5.4 Party play

A choice does not fan out to party members. `TALK_TO` passes a `PartyBeatContext`
(`GenericTalkToObjective.java:125-128`), but a dialogue choice writes a path and flags that belong
to one player. If it moved party members' state, they would reach an ending without its path or
flags. Each member talks to the NPC.

---

## 6. Validation

### 6.1 At load (constructor) and `quest validate`

Structural errors throw `IllegalArgumentException` in the constructor, as `DELIVER` does
(`GenericDeliverObjective.java:113-125`). The factory records them
(`factory/QuestComponentFactory.java:112-119`), `quest validate` marks the quest INVALID
(`command/QuestValidateSubCommand.java:113-117`), and `quest component add` refuses them.

Errors (throw):

- `nodes` missing or empty; `start` missing or not a node id.
- A `goto` that names no node.
- An option with both `goto` and `end: true`.
- An option id that is not `[a-z0-9_-]{1,24}`, or is not unique in the component.
- An option id that reads `true` or `false`. YAML turns bare `yes`, `no`, `on`, `off` into
  booleans, so such an id arrives as `true` / `false`. The message says to quote it.
- `advance_state` that is not a `QuestState`, is not later than the component's state, or (under
  `NOT_STARTED`) is not `TRIGGER_FOUND` or `QUEST_ACTIVE`.
- An unknown condition key, or a condition with a bad value (bad `item_type`, amount below 1, a
  flag name that is not `[a-z0-9_]{1,32}`).
- `set_flag` / `clear_flag` naming another quest's flag.
- A bad `take` item (via `DeliverItemMatch.from`), or `currency` below 1.

Warnings (engine-key problems, the quest still loads):

- An invalid `npc_key` (the component goes inert, as on `TALK_TO`).
- Unknown keys at component, node or option level (the `KNOWN_KEYS` pattern,
  `GenericTalkToObjective.java:47-50`, `:95-100`).
- `give` entries that `OnAdvanceRewards.parse` skips.
- More than 4 NPC lines in a node, more than 6 options, option text over 100 characters.

### 6.2 `/quest debug preflight`

Add `NPC_DIALOGUE` to the NPC kinds (`command/QuestPreflightSubCommand.java:186-187`) so the NPC
check runs. Then:

| Finding | Severity |
|---|---|
| NPC key not tagged / no NPC provider | BLOCKER (existing check) |
| the component is under more than one `state_mapping` state | BLOCKER |
| a node cannot be reached from `start` | WARNING |
| a loop with no way out (no `end`, no end node, no `advance_state` reachable) | WARNING |
| `quest_done` or `<quest>:<flag>` names a quest that is not loaded | WARNING |
| `has_discovery` names a lore id that RVNKLore does not have | WARNING; UNVERIFIED without RVNKLore |
| `take.currency` or a CURRENCY `give` with no Vault economy | BLOCKER |
| another loaded quest has an `NPC_DIALOGUE` on the same NPC key | WARNING (only one opens per click) |
| every option of a node has an `if` (the player can be left with no reply) | WARNING |

---

## 7. Flag storage: decision

### 7.1 Options

**A. Progress metadata** (`quest_progress.metadata` JSON, key `flags`).

- For: the column and DTO field exist; the row is already cached per player; reset deletes the
  row, so flags clear with it.
- Against:
  - The YAML fallback does not save metadata (`QuestProgressYamlRepository.java:304-308`). In
    fallback mode flags would be lost with no error.
  - It adds a third read-copy-write of the whole row, beside `updateQuestState` and
    `setPathChoice` (`QuestProgressServiceImpl.java:201-217`, `:245-264`). These writes are not on
    the per-player state chain (`AbstractQuest.java:92-100`). A flag set in the same moment as an
    advance (the normal case for a choice) can be lost: last write wins. #1853 and #2094 were
    bugs of this kind.
  - JSON in a column is hard to read for QA and for an admin with SQL.

**B. New table `quest_player_flags`** (recommended).

```sql
CREATE TABLE IF NOT EXISTS quest_player_flags (
    player_uuid VARCHAR(36) NOT NULL,
    quest_id VARCHAR(100) NOT NULL,
    flag VARCHAR(64) NOT NULL,
    set_at BIGINT NOT NULL,
    PRIMARY KEY (player_uuid, quest_id, flag)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
```

- For: a set is one insert and a clear is one delete, so there is no lost update. Easy to read
  with SQL. Cross-quest reads are a key lookup. It follows a pattern that works already: the
  run-once reward store (section 2.4).
- Against: a new table, a migration file, a YAML twin, a small per-player cache, and one line in
  the reset path.

### 7.2 Decision

**B.** Details:

- `IPlayerFlagStore` with `PlayerFlagRepositoryImpl` (SQL) and `PlayerFlagYamlStore` (fallback),
  chosen like the once-reward store (`RVNKQuests.java:155-160`).
- The table goes in `schema/mysql.sql` and `schema/sqlite.sql` (`CREATE TABLE IF NOT EXISTS` runs on
  every start, so existing servers get it on first boot), in `DatabaseManager.BASE_TABLE_NAMES`
  (`data/DatabaseManager.java:43-58`) for the table prefix, and in
  `db/V4__add_player_flags.sql` (+ `db/sqlite/`) for a manual run.
- A flag is present or absent. There are no values: `path_choice` already holds the one-of-many
  answer.
- Cache: per player, loaded on the first dialogue open (that path is async already), updated on the
  main thread at write time, evicted on quit.
- `resetQuestProgress` (`service/QuestProgressServiceImpl.java:267-282`) also deletes the player's
  flags for that quest. Abandon, repeat and admin reset all go through it. See open question 1.
- Flags are per tier, like quest progress (the quests DB is per tier).
- Read: `/quest progress <quest>` gets two new lines after `Status:`
  (`command/ProgressSubCommand.java:148-151`): `Path: <path or ->` and `Flags: <a, b or ->`.
  Hidden `~gave.*` flags are not listed. Admin: `/quest debug flags <player> <quest>
  [set|clear <flag>]` (`rvnkquests.admin`).

---

## 8. How the bot proves it

The rule (#2701): the component closes only with a `qa_run.py` scenario passing on Dev.

### 8.1 What the bot needs

- `/quest say *` and `/quest say * *` in `qa_run.py` `ALLOWED` (today `quest` allows `""`, `help`,
  `list`, `progress *`, `debug diagnostics`, `prefs`; `scripts/minecraft/client-cli/qa_run.py:103`).
- A way to click the NPC. Two choices:
  - add `npc click * wizardofire right` to the `rvnk` forms (`qa_run.py:99`; today only
    `kit list`), so the bot clicks as itself through `/rvnk npc click`; or
  - the deploy+qa session runs `rvnk npc click gloam_misprint wizardofire right` from the console
    between bot steps.
  The first is better (the whole run is one scenario). See open question 5.
- `/quest progress *` is already allowed and will show `Path:` and `Flags:`.
- `inv` is a bot verb, so the bot can check that the glowstone was taken.

### 8.2 Console setup (deploy+qa session, Dev only)

```
rvnk npc tag gloam_misprint <npcId>          # an NPC near Gloamwick, world -628 79 744
quest import qa2701_dialogue
quest reload reset
quest reset qa2701_dialogue wizardofire
give wizardofire minecraft:glowstone_dust 4
```

Between run A and run B: `quest reset qa2701_dialogue wizardofire` (flags must clear).

### 8.3 Scenario A: ending KEEPER, flag, gate, take, stale choice, timeout

```yaml
# scenarios/2702-a.yaml - NPC_DIALOGUE ending A (#2702)
issue: 2702
title: NPC_DIALOGUE ending KEEPER - flag, gated option, take, stale choice
tier: dev
steps:
  - cmd: /world tp world
  - wait: 3
  - cmd: /tp wizardofire -628 79 746
  - wait: 2
  - cmd: /rvnk npc click gloam_misprint wizardofire right     # offer (NPC_INTERACT)
  - wait: 2
  - cmd: /quest progress qa2701_dialogue
    expect: "Status: QUEST_ACTIVE"
  - cmd: /rvnk npc click gloam_misprint wizardofire right     # opens the dialogue
    expect: "here about the lamps"
  - cmd: /quest say name
    expect: "I am Misprint"
  - cmd: /quest say name                                       # old node: refused
    expect: "no longer open"
  - cmd: /quest progress qa2701_dialogue
    expect: "Flags: heard_name"
  - cmd: /quest say back
    expect: "Who writes your lines"                            # flag-gated option now shows
  - cmd: /quest say who
    expect: "The Archivist"
  - cmd: /quest say back2
  - cmd: /quest say relight
    expect: "lamps wake"
  - wait: 2
  - cmd: /quest progress qa2701_dialogue
    expect: "Status: COMPLETED"
  - cmd: /quest progress qa2701_dialogue
    expect: "Path: KEEPER"
  - inv:
    expect_not: "glowstone_dust"
  - cmd: /quest say relight                                    # session closed at the end node
    expect: "not in a conversation"
```

### 8.4 Scenario B: ending SNUFFER, reset clears flags, timeout, hidden option

```yaml
# scenarios/2702-b.yaml - run after: quest reset qa2701_dialogue wizardofire
issue: 2702
title: NPC_DIALOGUE ending SNUFFER - flags cleared by reset, timeout, hidden option
tier: dev
steps:
  - cmd: /quest progress qa2701_dialogue
    expect_not: "heard_name"
  - cmd: /rvnk npc click gloam_misprint wizardofire right     # offer
  - wait: 2
  - cmd: /rvnk npc click gloam_misprint wizardofire right     # dialogue
    expect: "here about the lamps"
  - wait: 25                                                   # timeout_seconds is 20
  - cmd: /quest say lamps
    expect: "not in a conversation"
  - cmd: /rvnk npc click gloam_misprint wizardofire right
    expect: "here about the lamps"
  - cmd: /quest say lamps
    expect: "You need 4 glowstone dust"                        # gated option shows its locked_text
  - cmd: /quest say relight                                    # gate fails: refused, nothing taken
    expect: "no longer open"
  - cmd: /quest say snuff
    expect: "Dark it stays"
  - wait: 2
  - cmd: /quest progress qa2701_dialogue
    expect: "Path: SNUFFER"
```

Run B after A. The bot then has no glowstone, so `relight` shows its `locked_text` and a typed
`relight` is refused. To test the hidden form instead, remove `locked_text` from the demo and
expect `expect_not: "Here is the glowdust"`.

What stays human: one click-through of one ending by a person, to judge how the lines and buttons
look and read.

---

## 9. Build outline for D2 (#2702)

New package `dialogue/`: `DialogueDefinition` (parsed, immutable), `DialogueParser` (errors and
warnings), `DialogueSession`, `DialogueSessionManager`, `DialogueConditions`, `DialogueEffects`,
`DialogueRenderer` (Bungee components), `GenericNpcDialogueObjective` (the component). Plus
`QuestSaySubCommand`, the flag store (section 7.2), `VaultPayments.withdraw`, the coordinator hook
(section 4.1), and the preflight and progress additions.

Unit tests: parser (every error in 6.1), conditions (each kind, async false-on-failure), session
(stale step, forged id, timeout, distance, in-flight), effects order (refused advance takes nothing;
`give` without advance gives once), and the coordinator rule (commit wins; dialogue replaces the
fallback line).

---

## 10. Decisions (Derek, 2026-12-19)

All five open questions were decided as recommended:

1. **Flags clear** when their quest is reset, abandoned or repeated, the same as `path_choice`. Later
   quests read an earlier quest's flags; that quest is not reset in normal play.
2. **A reply whose condition fails is hidden** by default. The author adds `locked_text` to show a
   grey hint line instead.
3. **Two quests on one NPC: pick one** (higher state, then quest id), with a preflight warning. A
   topic list can come later on the same `/quest say`.
4. **Distance is checked only at `/quest say`** (default 8 blocks, `max_distance: 0` turns it off).
   No move listener.
5. **The bot allowlist widens** for `/quest say` and `/rvnk npc click <key> wizardofire right`
   (both act only on the bot). The `qa_run.py` change is in the parent repo.

---

## 11. Build notes (1.1.94, #2702)

Where the build had to choose something this design did not say, or said differently:

- **A node whose replies are all hidden closes the conversation** after its lines, like an end node.
  The design closed only on a node with no options; a session with nothing to say would otherwise
  sit open until the timeout. Preflight still warns about such nodes.
- **Numbers count open replies only.** Locked (`locked_text`) lines show without a number, so
  `/quest say 2` is the second clickable line.
- **The component id reaches the component.** The factory now passes it to `NPC_DIALOGUE` (no other
  component needed it); sessions and the hidden `~gave.<component>.<option>` flag use it.
- **An advancing reply whose `goto` node has replies** is a load warning: once the quest has moved on,
  the next say ends the conversation, so those replies can never be chosen. Use an end node.
- **`sets_path` stays written after a refused advance**, as on `TALK_TO` (5.2.1 writes it before the
  advance). Only take, flags and give wait for the commit.
- **Currency at commit:** if the money is gone between the check and the commit, the advance stands
  and a warning is logged (the `DELIVER` rule for items moved before the commit).
- **The 500 ms rate limit is checked first**, before the session, so a burst never reaches the other
  checks.
- **Any `/quest say` on a live conversation resets the idle timer**, refused or not (after the session
  and state checks). The timeout is for a player who left, not for one who clicked an old line.
- **Admin flags command:** `/quest debug flags <player> <quest> [set|clear <flag>]` (online players).

