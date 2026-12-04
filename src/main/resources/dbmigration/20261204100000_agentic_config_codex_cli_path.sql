--liquibase formatted sql

--changeset claude:20261204100000-1
-- Path of the codex CLI on the host for agents of Codex accesses (empty = "codex" from the PATH).
ALTER TABLE agentic_config ADD COLUMN codex_cli_path VARCHAR(1024) DEFAULT NULL;
