--liquibase formatted sql

-- Second part of the clean-up: legacy lookup tables that hold nothing but the rows the first migrations
-- seeded (20111110151222_create_std_data.sql). Dropped only if the row count is exactly the seeded one
-- and nothing points at the table any more. activity.activity_approval_strategy stays as a plain number
-- column (the approval feature is gone, the strategy table with it); only its foreign key is removed.

--changeset claude:20261225091000-fk
--preconditions onFail:MARK_RAN onError:MARK_RAN
--precondition-sql-check expectedResult:1 SELECT COUNT(*) FROM information_schema.TABLE_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND TABLE_NAME = 'activity' AND CONSTRAINT_NAME = 'fk_approval_strategy' AND CONSTRAINT_TYPE = 'FOREIGN KEY'
ALTER TABLE activity DROP FOREIGN KEY fk_approval_strategy;

--changeset claude:20261225091000-activity_approval_strategy
--preconditions onFail:MARK_RAN onError:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT ABS((SELECT COUNT(*) FROM activity_approval_strategy) - 5) + (SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND REFERENCED_TABLE_NAME = 'activity_approval_strategy' AND TABLE_NAME <> 'activity_approval_strategy')
DROP TABLE activity_approval_strategy;

--changeset claude:20261225091000-asset_pricing_time_range
--preconditions onFail:MARK_RAN onError:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT ABS((SELECT COUNT(*) FROM asset_pricing_time_range) - 18) + (SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND REFERENCED_TABLE_NAME = 'asset_pricing_time_range' AND TABLE_NAME <> 'asset_pricing_time_range')
DROP TABLE asset_pricing_time_range;

--changeset claude:20261225091000-importable_field
--preconditions onFail:MARK_RAN onError:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT ABS((SELECT COUNT(*) FROM importable_field) - 5) + (SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND REFERENCED_TABLE_NAME = 'importable_field' AND TABLE_NAME <> 'importable_field')
DROP TABLE importable_field;

--changeset claude:20261225091000-result_unit_finder
--preconditions onFail:MARK_RAN onError:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT ABS((SELECT COUNT(*) FROM result_unit_finder) - 2) + (SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND REFERENCED_TABLE_NAME = 'result_unit_finder' AND TABLE_NAME <> 'result_unit_finder')
DROP TABLE result_unit_finder;

--changeset claude:20261225091000-result_unit_type
--preconditions onFail:MARK_RAN onError:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT ABS((SELECT COUNT(*) FROM result_unit_type) - 8) + (SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND REFERENCED_TABLE_NAME = 'result_unit_type' AND TABLE_NAME <> 'result_unit_type')
DROP TABLE result_unit_type;

--changeset claude:20261225091000-time_series_type
--preconditions onFail:MARK_RAN onError:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT ABS((SELECT COUNT(*) FROM time_series_type) - 3) + (SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND REFERENCED_TABLE_NAME = 'time_series_type' AND TABLE_NAME <> 'time_series_type')
DROP TABLE time_series_type;

--changeset claude:20261225091000-url_fragment_finder
--preconditions onFail:MARK_RAN onError:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT ABS((SELECT COUNT(*) FROM url_fragment_finder) - 3) + (SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND REFERENCED_TABLE_NAME = 'url_fragment_finder' AND TABLE_NAME <> 'url_fragment_finder')
DROP TABLE url_fragment_finder;
