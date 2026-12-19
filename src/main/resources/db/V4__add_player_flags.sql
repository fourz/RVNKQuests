-- Migration V4: Add per-player quest flags (#2702, NPC_DIALOGUE)
-- A dialogue choice can set or clear a flag; a later reply can be shown only when a flag is set.
-- Target: MySQL 8+
-- Date: 2026-12-19
--
-- The same CREATE TABLE IF NOT EXISTS is in schema/mysql.sql, which runs on every start, so a
-- server picks the table up on its first boot of 1.1.94. Run this file by hand only to create the
-- table before that boot. With a table prefix, prefix the table name here yourself.

CREATE TABLE IF NOT EXISTS quest_player_flags (
    player_uuid VARCHAR(36) NOT NULL,
    quest_id VARCHAR(100) NOT NULL,
    flag VARCHAR(64) NOT NULL,
    set_at BIGINT NOT NULL,

    PRIMARY KEY (player_uuid, quest_id, flag)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Verify table creation
SELECT TABLE_NAME, ENGINE, CREATE_TIME
FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'quest_player_flags';
