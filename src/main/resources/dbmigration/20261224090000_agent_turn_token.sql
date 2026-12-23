--liquibase formatted sql

--changeset claude:20261224090000-1
CREATE TABLE agent_turn_token (
  id BIGINT NOT NULL AUTO_INCREMENT,
  agent_id BIGINT NOT NULL,
  token_hash CHAR(64) NOT NULL,
  created_at DATETIME NOT NULL,
  expires_at DATETIME NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uq_agent_turn_token_hash (token_hash),
  KEY ix_agent_turn_token_expires (expires_at),
  CONSTRAINT fk_agent_turn_token_agent FOREIGN KEY (agent_id) REFERENCES agent (id) ON DELETE CASCADE
);
