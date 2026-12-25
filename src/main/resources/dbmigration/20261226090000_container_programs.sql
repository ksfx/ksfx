--liquibase formatted sql

--changeset claude:20261226090000-activity-kind
ALTER TABLE activity
    ADD COLUMN kind VARCHAR(20) NOT NULL DEFAULT 'GROOVY',
    ADD COLUMN program_slug VARCHAR(100) NULL,
    ADD COLUMN program_spec LONGTEXT NULL;

--changeset claude:20261226090000-publishing-configuration-kind
ALTER TABLE publishing_configuration
    ADD COLUMN kind VARCHAR(20) NOT NULL DEFAULT 'GROOVY',
    ADD COLUMN program_slug VARCHAR(100) NULL,
    ADD COLUMN program_spec LONGTEXT NULL;
