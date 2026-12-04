--liquibase formatted sql

--changeset claude:20261204090000-1
-- Which agent CLI an access runs its agents on (concept "Codex and Gemini as additional CLI
-- providers"): CLAUDE, CODEX, GEMINI. Every existing access is a Claude account.
ALTER TABLE agentic_access ADD COLUMN provider VARCHAR(16) NOT NULL DEFAULT 'CLAUDE';
