--liquibase formatted sql

--changeset claude:20261223190000-1
-- UI preferences per account (UX redesign): the UI level (simple = left sidebar and start page,
-- pro = classic top bar) and the UI language. NULL = not chosen: existing accounts keep the classic
-- English UI; accounts created from now on start with ui_level 'simple' (set in User Management).
ALTER TABLE ksfxuser ADD COLUMN ui_level VARCHAR(10) DEFAULT NULL;
ALTER TABLE ksfxuser ADD COLUMN ui_language VARCHAR(5) DEFAULT NULL;
