# Authored Quest Definitions

Data-driven RVNKQuests definitions (one YAML per quest). These are **authored server content**,
not code and not jar resources — at runtime the plugin loads them from each server's
`plugins/RVNKQuests/quests/` directory. This folder is the version-controlled source of truth so
the authored content has history, review, and a Dev copy instead of living only on the live server.

## Source of truth & deploy flow

- **Edit here**, then deploy to a server by writing the file into `plugins/RVNKQuests/quests/` and
  running `/quest import <quest_id>` (reads the YAML, saves the definition to the DB, re-registers).
- **The database is the durable definition, not the file** (#2035). When the database is available,
  boot loads quest definitions from the database (`RVNKQuests.java`: `QuestRepositoryImpl` when
  `databaseManager.isAvailable()`). Boot does not read these YAML files.
  - A file edit **without** `/quest import` is never read on a server whose database is up. Always
    run `/quest import <quest_id>` after you change a file.
  - A `/quest import` **without** a file update survives restarts, because the definition is in the
    database. Still commit the file here, so the repo matches the server.
- `QuestDefinitionSeeder` seeds only an **empty** repository (`count() == 0`), and it seeds the
  built-in Java definitions, not these files. On any server that has quests it does nothing.
- The YAML files are the live repository only when the database is **unavailable** at boot: the
  plugin then falls back to `QuestYamlRepository`, which reads `plugins/RVNKQuests/quests/` directly.
- Pulled from **RVNK Event** on 2026-07-30 as the initial import.

## Layout

Each file is `<quest_id>.yml` with `metadata.components` (triggers/objectives) and
`metadata.state_mapping` (which components are active per state). See any `tfah_*` file for the
canonical shape.

| File | Quest | Chain |
|------|-------|-------|
| `tfah_zeal_arrival.yml` | The Breach Point | Tales From A Hat — Zeal |
| `tfah_zeal_tower.yml` | Cross the Dead City | Tales From A Hat — Zeal |
| `tfah_zeal_sanctum.yml` | The Ring Closes | Tales From A Hat — Zeal |
| `tfah_ch1_journey.yml` | The Quiet World | Tales From A Hat — Chapter 1 |
| `tfah_ch1_archea.yml` | The Knights of the Darkness | Tales From A Hat — Chapter 1 |
| `tfah_sky_ascent.yml` | The Kingdom Looked Up | Tales From A Hat — Skylands (scenario 3) |
| `tfah_forge_outpost.yml` | The Shipment That Did Not Arrive | Tales From A Hat — Ravenforge (scenario 4) |
| `tfah_worldforge_ruins.yml` | Filed as Collapsed | Tales From A Hat — Secrets of the Worlds |
| `tfah_worldforge_aether.yml` | The Marker Nobody Claimed | Tales From A Hat — Secrets of the Worlds |
| `tfah_worldforge_cavern.yml` | Born Already Old | Tales From A Hat — Secrets of the Worlds (fires the once-per-world `sotw_firstday` wake; never force COMPLETED in QA) |
| `tfah_worldforge_ledger.yml` | The Ledger Behind the Worlds | Tales From A Hat — Secrets of the Worlds |
| `welcome_alphac.yml` | Welcome to Alpha Centauri | — |
| `survey_trail.yml` | The Surveyor's Trail | Surveyor (Zeal 2013 dome) |
| `survey_choice.yml` | Wanderer or Historian | Surveyor |
| `survey_sanctum.yml` | The Sanctum Remembers | Surveyor |
| `qa_undercroft.yml` | The Undercroft | — (**Dev QA only**, #2440: waypoint height tag and actionbar beat lines; do not deploy to Event or production) |
| `qa2702_dialogue.yml` | The Lamps of Gloamwick | — (**Dev QA only**, #2702: NPC_DIALOGUE with two endings, a flag, a gated reply and a take; NPC `gloam_misprint`; do not deploy to Event or production) |
| `qa2004_encounter.yml` | QA Restart Encounter | — (**Dev QA only**, #2004: five zombies at world 110 68 472, no prerequisite; leave them alive across a restart, then kill one for credit; do not deploy to Event or production) |
| `frozen_one.yml` | The Frozen One | — (Dev, #2546: the sealed-boss template; take the book at world 0 64 476 to free the wither, kill it to re-seal; repeatable) |
| `wonderland_ch1..6.yml` | Wonderland (6 chapters) | chained by prerequisites (Dev, #2549): Ravenport bridge and well → The Rabbit Hole (wg_sky_b) → the tea party riddle (halloween_town, Invitation 259) → painting the roses (qa2236_ruins) → the Court of Hearts card guards (wonder2_ancient) → the Jabberwock on the #2546 lectern (Ledger: Wonderland). Needs the Dev-only stage builds |

## Authoring keys added in 1.1.69

Full rules: [docs/quest-engine.md](../docs/quest-engine.md) sections 3, 5 and 6. All three are
optional; a quest without them behaves exactly as before.

**`metadata.notify`** (#2266) mutes this quest's popups or its server-wide broadcast. Defaults are
all `true`. The player's `/quest prefs` still win for popups, and `quests.announce_completion` stays
the master switch for the broadcast.

```yaml
metadata:
  notify:
    broadcast: false
```

Since 1.1.87 (#2440) two more keys control the actionbar beat lines: `objective_reach`
(`✓ Reached: <label>`) and `advance_rewards` (the `on_advance` reward summary). Both default to
`true`. The Worldforge quests set both to `false`.

**`on_advance`** on any trigger or objective (#2267) gives rewards when that component's advance
commits, once per player. Entries use the reward types of `rewards:` and run in `reward_id` order.

```yaml
    obj_gold_door:
      objective_type: INTERACT
      block_type: GOLD_BLOCK
      advance_state: OBJECTIVE_FOUND
      on_advance:
      - reward_id: a_key
        type: COMMAND
        value: lore item give %player% Lodestone Key
```

**`once: server`** on a reward (#2268) fires it on the first completion on the server only. Clear
it with `/quest reward reset-once <quest_id> [reward_id]`.

```yaml
rewards:
  cavern_wake:
    type: COMMAND
    value: fill 10 60 10 12 62 10 minecraft:air
    once: server
```

## Authoring key added in 1.1.70

**`waypoint`** on any trigger or objective (#2264) points the player at the place while that
component is active: a bossbar with the label, the distance and an arrow, in any world. Full rules:
[docs/quest-engine.md](../docs/quest-engine.md) section 5. Optional; a quest without it behaves
exactly as before.

```yaml
    obj_lodestone_key:
      objective_type: INTERACT
      block_type: LODESTONE
      advance_state: OBJECTIVE_FOUND
      waypoint:
        world: sotw_sky_0
        x: -421
        y: 98
        z: 19
        label: The gold door   # optional; default = description
        style: bossbar         # bossbar (default) | compass | particles
```

`metadata.waypoints: auto` gives every `LOCATION_PROXIMITY` trigger and `REACH` objective without a
block a waypoint at its own coordinates. It is off by default. `waypoint: off` opts one component
out. Players use `/quest track <quest_id> [--trail]`, `/quest track off` and
`/quest prefs waypoints <on|off>`.

## Not yet captured here

Verified against `/quest validate` on RVNK Event, 2026-08-23: the server registers **14** quests, this
folder holds **11**. The three defined outside this folder (config/DB seed) and **not** version
controlled are:

- `twinkies_bridge` — "Where It Started"
- `koz_lost_sun` — "The Lost Sun"
- `twinkies_archea_mark` — "The Admin's Favourite"

Capturing those is the follow-up if the whole catalog should live here.

> This section previously listed `welcome_alphac` as uncaptured and the table above listed only
> eight files. Both were stale — `welcome_alphac`, `tfah_sky_ascent` and `tfah_forge_outpost` are all
> version controlled. Re-check against `/quest validate` rather than trusting this list.


## Known engine caveats (see board:rvnkquests)

- **Co-located triggers (#1853, fixed in 1.1.14):** if a quest's proximity trigger and its reach
  objective sit at nearly the same point, a player *arriving by teleport/portal* fires both in one
  tick. State changes are now serialized per player and may only move forward, so the outcome is
  deterministic — the higher state wins instead of last-write-wins. Co-locating them is still worth
  avoiding: both components run, and the intermediate state is skipped rather than observed.

  `tfah_zeal_tower` is no longer an example of the workaround. It was redesigned to a **single
  `tower_reach`** at the tower base (#1855) after the earlier point-radius trigger proved *missable*
  — a player who climbed rather than walked the path never crossed the sphere and the quest never
  armed. The lesson there is about missability, not the race: for a destination, use one `REACH` at
  the destination rather than a trigger plus a reach.
