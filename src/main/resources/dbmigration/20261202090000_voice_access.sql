--liquibase formatted sql

--changeset claude:20261202090000-1
-- Platform-wide voice access (Kejo, 2026-12-02): voice-input cleanup no longer runs on the
-- dictated-to agent's access but on one instance-wide Claude credential, so it works for agents
-- of any provider and any project. Admin -> Agentic. Off by default.
ALTER TABLE agentic_config ADD COLUMN voice_enabled BIT(1) NOT NULL DEFAULT b'0';
ALTER TABLE agentic_config ADD COLUMN voice_auth_mode VARCHAR(32) NOT NULL DEFAULT 'API_KEY';
ALTER TABLE agentic_config ADD COLUMN voice_api_key LONGTEXT DEFAULT NULL;
ALTER TABLE agentic_config ADD COLUMN voice_model VARCHAR(128) DEFAULT NULL;

--changeset claude:20261202090000-2
-- One row per voice cleanup attempt while the voice access is enabled - the statistics of the
-- voice access (Admin -> Agentic). Agent and user are kept for "who dictated where"; deleting
-- either keeps the row.
CREATE TABLE voice_cleanup_log (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    created_at DATETIME NOT NULL,
    agent_id BIGINT DEFAULT NULL,
    user_id BIGINT DEFAULT NULL,
    outcome VARCHAR(16) NOT NULL,
    error VARCHAR(512) DEFAULT NULL,
    model VARCHAR(128) DEFAULT NULL,
    input_tokens INT DEFAULT NULL,
    output_tokens INT DEFAULT NULL,
    duration_ms INT DEFAULT NULL,
    text_length INT DEFAULT NULL,
    CONSTRAINT fk_voice_cleanup_log_agent FOREIGN KEY (agent_id) REFERENCES agent (id) ON DELETE SET NULL,
    CONSTRAINT fk_voice_cleanup_log_user FOREIGN KEY (user_id) REFERENCES ksfxuser (id) ON DELETE SET NULL
);
CREATE INDEX idx_voice_cleanup_log_created ON voice_cleanup_log (created_at);

--changeset claude:20261202090000-3
-- The old per-project voice statistics were hidden ASSISTANT rows in the agents' chat history
-- (internal = 1) - nothing else is ever written as internal. Kejo: no value, delete.
DELETE FROM agent_message WHERE internal = b'1';
