--liquibase formatted sql

--changeset claude:20261223230000-1
-- Whether a run of an activity ended with an error, and the error's first line. Until now a run
-- only knew "started" and "finished" - a crashed run looked exactly like a successful one.
-- Existing rows: failed = 0 (unknown counts as "ran").
ALTER TABLE activity_instance ADD COLUMN failed TINYINT(1) NOT NULL DEFAULT 0;
ALTER TABLE activity_instance ADD COLUMN error_message VARCHAR(1000) DEFAULT NULL;
