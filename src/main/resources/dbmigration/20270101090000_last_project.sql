--liquibase formatted sql

--changeset claude:20270101090000-user-last-project
-- No workspace is the "default" any more: a sign-in starts in the workspace the user was in last.
-- project.is_default stays in the table, unread, so that an older release still runs on this database.
ALTER TABLE ksfxuser ADD COLUMN last_project_id BIGINT NULL;
