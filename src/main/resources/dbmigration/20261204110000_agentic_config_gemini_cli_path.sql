--liquibase formatted sql

--changeset claude:20261204110000-1
-- Path of the gemini CLI on the host for agents of Gemini accesses (empty = "gemini" from the PATH).
ALTER TABLE agentic_config ADD COLUMN gemini_cli_path VARCHAR(1024) DEFAULT NULL;
