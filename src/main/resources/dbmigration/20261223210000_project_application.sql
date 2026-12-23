--liquibase formatted sql

--changeset claude:20261223210000-1
-- Applications of a project (UX redesign, decision E6): what the project's team runs - a website, a
-- tool, a test version - with a name instead of a port number. container_port is one of the
-- project's published ports (ProjectPortsService); agent_id is the teammate that looks after it.
CREATE TABLE project_application (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    project_id BIGINT NOT NULL,
    name VARCHAR(128) NOT NULL,
    description VARCHAR(512) DEFAULT NULL,
    container_port INT DEFAULT NULL,
    version VARCHAR(64) DEFAULT NULL,
    agent_id BIGINT DEFAULT NULL,
    created_by VARCHAR(255) DEFAULT NULL,
    created_at DATETIME DEFAULT NULL,
    CONSTRAINT fk_project_application_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE,
    CONSTRAINT fk_project_application_agent FOREIGN KEY (agent_id) REFERENCES agent (id) ON DELETE SET NULL
);
