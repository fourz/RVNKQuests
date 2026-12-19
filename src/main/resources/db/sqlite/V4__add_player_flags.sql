-- Migration V4: Add per-player quest flags (#2702, NPC_DIALOGUE) (SQLite)
-- A dialogue choice can set or clear a flag; a later reply can be shown only when a flag is set.
-- Target: SQLite 3+
-- Date: 2026-12-19
--
-- The same CREATE TABLE IF NOT EXISTS is in schema/sqlite.sql, which runs on every start.

CREATE TABLE IF NOT EXISTS quest_player_flags (
    player_uuid TEXT NOT NULL,
    quest_id TEXT NOT NULL,
    flag TEXT NOT NULL,
    set_at INTEGER NOT NULL,

    PRIMARY KEY (player_uuid, quest_id, flag)
);

-- Verify table creation
SELECT name, type, sql
FROM sqlite_master
WHERE type = 'table'
  AND name = 'quest_player_flags';
