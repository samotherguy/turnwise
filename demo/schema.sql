-- Turnwise demo server (Cloudflare D1). Only what a visitor makes is stored, and only for a week.
CREATE TABLE IF NOT EXISTS usage (day TEXT NOT NULL, who TEXT NOT NULL, neurons REAL NOT NULL DEFAULT 0, PRIMARY KEY (day, who));
CREATE TABLE IF NOT EXISTS notes (id TEXT PRIMARY KEY, device TEXT NOT NULL, created INTEGER NOT NULL, body TEXT NOT NULL);
CREATE INDEX IF NOT EXISTS notes_device ON notes (device);
CREATE TABLE IF NOT EXISTS chats (id TEXT PRIMARY KEY, device TEXT NOT NULL, updated INTEGER NOT NULL, body TEXT NOT NULL);
CREATE INDEX IF NOT EXISTS chats_device ON chats (device);
