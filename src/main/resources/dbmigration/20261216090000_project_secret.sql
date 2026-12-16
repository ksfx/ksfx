--liquibase formatted sql

--changeset claude:20261216090000-1
-- Secret store per project (Kejo, 2026-12-16): humans and agents keep tokens, passwords and keys
-- here instead of in chats and workspaces. Agents with access get them as environment variables
-- (name = variable name). Values in plain text on purpose - no encryption (Kejo's decision).
-- agent_access: ALL (every agent of the project), SELECTED (project_secret_agent), NONE (humans only).
CREATE TABLE project_secret (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    project_id BIGINT NOT NULL,
    name VARCHAR(64) NOT NULL,
    secret_value LONGTEXT NOT NULL,
    description TEXT DEFAULT NULL,
    service VARCHAR(512) DEFAULT NULL,
    expires_at DATE DEFAULT NULL,
    agent_access VARCHAR(16) NOT NULL DEFAULT 'ALL',
    created_by_agent_id BIGINT DEFAULT NULL,
    created_by VARCHAR(255) DEFAULT NULL,
    created_at DATETIME DEFAULT NULL,
    updated_by VARCHAR(255) DEFAULT NULL,
    updated_at DATETIME DEFAULT NULL,
    CONSTRAINT uq_project_secret_name UNIQUE (project_id, name),
    CONSTRAINT fk_project_secret_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE,
    CONSTRAINT fk_project_secret_created_by_agent FOREIGN KEY (created_by_agent_id) REFERENCES agent (id) ON DELETE SET NULL
);

--changeset claude:20261216090000-2
CREATE TABLE project_secret_agent (
    project_secret_id BIGINT NOT NULL,
    agent_id BIGINT NOT NULL,
    PRIMARY KEY (project_secret_id, agent_id),
    CONSTRAINT fk_project_secret_agent_secret FOREIGN KEY (project_secret_id) REFERENCES project_secret (id) ON DELETE CASCADE,
    CONSTRAINT fk_project_secret_agent_agent FOREIGN KEY (agent_id) REFERENCES agent (id) ON DELETE CASCADE
);
