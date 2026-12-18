--liquibase formatted sql

--changeset claude:20261218100000-1
-- Project logos (Kejo, 2026-12-18): shown instead of the initial badge in the project switcher,
-- the project list and the project pages. The image lives in its own table so that the project
-- row - loaded on nearly every page - never carries the blob; project.logo_updated_at says
-- whether there is one (NULL = none) and versions the cached logo URL.
ALTER TABLE project ADD COLUMN logo_updated_at DATETIME DEFAULT NULL;

--changeset claude:20261218100000-2
-- Always a PNG of at most 256x256, re-encoded on upload (ProjectLogoService).
CREATE TABLE project_logo (
    project_id BIGINT NOT NULL PRIMARY KEY,
    content_type VARCHAR(64) NOT NULL,
    image_data MEDIUMBLOB NOT NULL,
    CONSTRAINT fk_project_logo_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE
);
