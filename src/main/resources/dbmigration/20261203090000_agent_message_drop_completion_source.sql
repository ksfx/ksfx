--liquibase formatted sql

--changeset claude:20261203090000-1
-- Voice cleanup has its own log since 20261202090000 (voice_cleanup_log); completion_source only
-- told the old hidden voice rows apart ("cli"/"api"), and those rows were deleted there. The
-- entity no longer maps the column. Kejo, 2026-12-03: drop it with the next deploy.
ALTER TABLE agent_message DROP COLUMN completion_source;
