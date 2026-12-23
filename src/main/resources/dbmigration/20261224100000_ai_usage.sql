--liquibase formatted sql

--changeset claude:20261224100000-1
-- The usage journal: one row per turn. Deliberately without foreign keys and with the names
-- copied in - it must still say who used what after an agent, workspace or account was deleted.
CREATE TABLE ai_usage (
  id BIGINT NOT NULL AUTO_INCREMENT,
  created_at DATETIME NOT NULL,
  billing_user_id BIGINT DEFAULT NULL,
  billing_user_name VARCHAR(255) DEFAULT NULL,
  project_id BIGINT DEFAULT NULL,
  project_name VARCHAR(255) DEFAULT NULL,
  agent_id BIGINT DEFAULT NULL,
  agent_name VARCHAR(255) DEFAULT NULL,
  access_id BIGINT DEFAULT NULL,
  access_name VARCHAR(255) DEFAULT NULL,
  ksfx_access TINYINT(1) NOT NULL DEFAULT 0,
  provider VARCHAR(32) DEFAULT NULL,
  model VARCHAR(128) DEFAULT NULL,
  input_tokens BIGINT NOT NULL DEFAULT 0,
  output_tokens BIGINT NOT NULL DEFAULT 0,
  cache_creation_tokens BIGINT NOT NULL DEFAULT 0,
  cache_read_tokens BIGINT NOT NULL DEFAULT 0,
  duration_ms BIGINT DEFAULT NULL,
  units DECIMAL(16,4) DEFAULT NULL,
  failed TINYINT(1) NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  KEY ix_ai_usage_created (created_at),
  KEY ix_ai_usage_billing (billing_user_id, created_at),
  KEY ix_ai_usage_project (project_id, created_at)
) DEFAULT CHARSET=utf8mb4;

--changeset claude:20261224100000-2
-- What is known from before the journal existed: the usage figures kept on the chat messages.
INSERT INTO ai_usage (created_at, project_id, project_name, agent_id, agent_name, access_id, access_name, provider, model,
                      input_tokens, output_tokens, cache_creation_tokens, cache_read_tokens, duration_ms)
SELECT m.created_at, p.id, p.name, a.id, a.name, x.id, x.name, x.provider, m.model,
       COALESCE(m.input_tokens, 0), COALESCE(m.output_tokens, 0), COALESCE(m.cache_creation_input_tokens, 0), COALESCE(m.cache_read_input_tokens, 0), m.duration_ms
FROM agent_message m
JOIN agent a ON a.id = m.agent_id
LEFT JOIN project p ON p.id = a.project_id
LEFT JOIN agentic_access x ON x.id = m.agentic_access_id
WHERE m.role = 'ASSISTANT' AND (m.input_tokens IS NOT NULL OR m.output_tokens IS NOT NULL);
