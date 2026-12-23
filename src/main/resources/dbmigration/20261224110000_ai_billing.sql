--liquibase formatted sql

--changeset claude:20261224110000-1
-- An access KSFX itself offers (and bills) to entitled accounts, as opposed to one a workspace brought along.
ALTER TABLE agentic_access ADD COLUMN ksfx_provided TINYINT(1) NOT NULL DEFAULT 0;
-- The account a workspace is billed to. Several workspaces can share one account and so one budget.
ALTER TABLE project ADD COLUMN billing_user_id BIGINT(20) DEFAULT NULL;

--changeset claude:20261224110000-2
CREATE TABLE ai_billing_account (
  user_id BIGINT(20) NOT NULL,
  entitled TINYINT(1) NOT NULL DEFAULT 0,
  monthly_quota DECIMAL(16,4) NOT NULL DEFAULT 0,
  updated_at DATETIME DEFAULT NULL,
  PRIMARY KEY (user_id)
) DEFAULT CHARSET=utf8mb4;

CREATE TABLE ai_topup (
  id BIGINT NOT NULL AUTO_INCREMENT,
  user_id BIGINT(20) NOT NULL,
  month CHAR(7) NOT NULL,
  units DECIMAL(16,4) NOT NULL,
  created_at DATETIME NOT NULL,
  created_by VARCHAR(255) DEFAULT NULL,
  PRIMARY KEY (id),
  KEY ix_ai_topup_user_month (user_id, month)
) DEFAULT CHARSET=utf8mb4;

-- KSFX's own price list: units per million tokens. The row with the longest matching model
-- prefix counts (a row of the model's provider before one for every provider).
CREATE TABLE ai_price (
  id BIGINT NOT NULL AUTO_INCREMENT,
  provider VARCHAR(32) DEFAULT NULL,
  model_prefix VARCHAR(128) NOT NULL DEFAULT '',
  input_per_million DECIMAL(12,4) NOT NULL DEFAULT 0,
  output_per_million DECIMAL(12,4) NOT NULL DEFAULT 0,
  cache_write_per_million DECIMAL(12,4) NOT NULL DEFAULT 0,
  cache_read_per_million DECIMAL(12,4) NOT NULL DEFAULT 0,
  PRIMARY KEY (id)
) DEFAULT CHARSET=utf8mb4;

--changeset claude:20261224110000-3
-- A starting value so that usage never counts as free; the platform administrator sets the real prices.
INSERT INTO ai_price (provider, model_prefix, input_per_million, output_per_million, cache_write_per_million, cache_read_per_million)
VALUES (NULL, '', 1.0000, 5.0000, 1.2500, 0.1000);
