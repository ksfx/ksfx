--liquibase formatted sql

-- Clean-up after the legacy removal of 2026-12-23 (information retrieval / spidering, time series, data
-- structure): the tables nothing in the code reads or writes any more. One changeset per table, children
-- before parents. A table is dropped only if it is EMPTY and no other table still points at it; otherwise
-- (or if it does not exist in this installation) the changeset is marked as ran and the table stays.

--changeset claude:20261225090000-category
--preconditions onFail:MARK_RAN onError:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT (SELECT COUNT(*) FROM category) + (SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND REFERENCED_TABLE_NAME = 'category' AND TABLE_NAME <> 'category')
DROP TABLE category;

--changeset claude:20261225090000-name_value_pair
--preconditions onFail:MARK_RAN onError:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT (SELECT COUNT(*) FROM name_value_pair) + (SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND REFERENCED_TABLE_NAME = 'name_value_pair' AND TABLE_NAME <> 'name_value_pair')
DROP TABLE name_value_pair;

--changeset claude:20261225090000-note_resource_loader_plugin_configuration
--preconditions onFail:MARK_RAN onError:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT (SELECT COUNT(*) FROM note_resource_loader_plugin_configuration) + (SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND REFERENCED_TABLE_NAME = 'note_resource_loader_plugin_configuration' AND TABLE_NAME <> 'note_resource_loader_plugin_configuration')
DROP TABLE note_resource_loader_plugin_configuration;

--changeset claude:20261225090000-note_spidering_configuration
--preconditions onFail:MARK_RAN onError:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT (SELECT COUNT(*) FROM note_spidering_configuration) + (SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND REFERENCED_TABLE_NAME = 'note_spidering_configuration' AND TABLE_NAME <> 'note_spidering_configuration')
DROP TABLE note_spidering_configuration;

--changeset claude:20261225090000-note_time_series
--preconditions onFail:MARK_RAN onError:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT (SELECT COUNT(*) FROM note_time_series) + (SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND REFERENCED_TABLE_NAME = 'note_time_series' AND TABLE_NAME <> 'note_time_series')
DROP TABLE note_time_series;

--changeset claude:20261225090000-paging_url_fragment
--preconditions onFail:MARK_RAN onError:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT (SELECT COUNT(*) FROM paging_url_fragment) + (SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND REFERENCED_TABLE_NAME = 'paging_url_fragment' AND TABLE_NAME <> 'paging_url_fragment')
DROP TABLE paging_url_fragment;

--changeset claude:20261225090000-response_header
--preconditions onFail:MARK_RAN onError:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT (SELECT COUNT(*) FROM response_header) + (SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND REFERENCED_TABLE_NAME = 'response_header' AND TABLE_NAME <> 'response_header')
DROP TABLE response_header;

--changeset claude:20261225090000-result_unit
--preconditions onFail:MARK_RAN onError:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT (SELECT COUNT(*) FROM result_unit) + (SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND REFERENCED_TABLE_NAME = 'result_unit' AND TABLE_NAME <> 'result_unit')
DROP TABLE result_unit;

--changeset claude:20261225090000-result
--preconditions onFail:MARK_RAN onError:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT (SELECT COUNT(*) FROM result) + (SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND REFERENCED_TABLE_NAME = 'result' AND TABLE_NAME <> 'result')
DROP TABLE result;

--changeset claude:20261225090000-resource
--preconditions onFail:MARK_RAN onError:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT (SELECT COUNT(*) FROM resource) + (SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND REFERENCED_TABLE_NAME = 'resource' AND TABLE_NAME <> 'resource')
DROP TABLE resource;

--changeset claude:20261225090000-result_unit_configuration_modifiers
--preconditions onFail:MARK_RAN onError:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT (SELECT COUNT(*) FROM result_unit_configuration_modifiers) + (SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND REFERENCED_TABLE_NAME = 'result_unit_configuration_modifiers' AND TABLE_NAME <> 'result_unit_configuration_modifiers')
DROP TABLE result_unit_configuration_modifiers;

--changeset claude:20261225090000-result_unit_configuration
--preconditions onFail:MARK_RAN onError:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT (SELECT COUNT(*) FROM result_unit_configuration) + (SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND REFERENCED_TABLE_NAME = 'result_unit_configuration' AND TABLE_NAME <> 'result_unit_configuration')
DROP TABLE result_unit_configuration;

--changeset claude:20261225090000-url_fragment
--preconditions onFail:MARK_RAN onError:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT (SELECT COUNT(*) FROM url_fragment) + (SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND REFERENCED_TABLE_NAME = 'url_fragment' AND TABLE_NAME <> 'url_fragment')
DROP TABLE url_fragment;

--changeset claude:20261225090000-resource_configuration
--preconditions onFail:MARK_RAN onError:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT (SELECT COUNT(*) FROM resource_configuration) + (SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND REFERENCED_TABLE_NAME = 'resource_configuration' AND TABLE_NAME <> 'resource_configuration')
DROP TABLE resource_configuration;

--changeset claude:20261225090000-resource_loader_plugin_configuration
--preconditions onFail:MARK_RAN onError:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT (SELECT COUNT(*) FROM resource_loader_plugin_configuration) + (SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND REFERENCED_TABLE_NAME = 'resource_loader_plugin_configuration' AND TABLE_NAME <> 'resource_loader_plugin_configuration')
DROP TABLE resource_loader_plugin_configuration;

--changeset claude:20261225090000-result_unit_modifier_configuration
--preconditions onFail:MARK_RAN onError:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT (SELECT COUNT(*) FROM result_unit_modifier_configuration) + (SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND REFERENCED_TABLE_NAME = 'result_unit_modifier_configuration' AND TABLE_NAME <> 'result_unit_modifier_configuration')
DROP TABLE result_unit_modifier_configuration;

--changeset claude:20261225090000-spidering
--preconditions onFail:MARK_RAN onError:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT (SELECT COUNT(*) FROM spidering) + (SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND REFERENCED_TABLE_NAME = 'spidering' AND TABLE_NAME <> 'spidering')
DROP TABLE spidering;

--changeset claude:20261225090000-spidering_post_activity
--preconditions onFail:MARK_RAN onError:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT (SELECT COUNT(*) FROM spidering_post_activity) + (SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND REFERENCED_TABLE_NAME = 'spidering_post_activity' AND TABLE_NAME <> 'spidering_post_activity')
DROP TABLE spidering_post_activity;

--changeset claude:20261225090000-spidering_configuration
--preconditions onFail:MARK_RAN onError:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT (SELECT COUNT(*) FROM spidering_configuration) + (SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND REFERENCED_TABLE_NAME = 'spidering_configuration' AND TABLE_NAME <> 'spidering_configuration')
DROP TABLE spidering_configuration;

--changeset claude:20261225090000-result_verifier_configuration
--preconditions onFail:MARK_RAN onError:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT (SELECT COUNT(*) FROM result_verifier_configuration) + (SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND REFERENCED_TABLE_NAME = 'result_verifier_configuration' AND TABLE_NAME <> 'result_verifier_configuration')
DROP TABLE result_verifier_configuration;

--changeset claude:20261225090000-time_series
--preconditions onFail:MARK_RAN onError:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT (SELECT COUNT(*) FROM time_series) + (SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND REFERENCED_TABLE_NAME = 'time_series' AND TABLE_NAME <> 'time_series')
DROP TABLE time_series;
