--liquibase formatted sql

--changeset claude:20261223090000-1
-- Planner step 1 (KSFX issue #23, Kejo 2026-12-23): issues get dates, so they can be planned.
-- Day precision only (no times). A milestone has only a due date (start stays NULL).
-- estimate_days is the planned effort; the Gantt shows start..due, the estimate is informative.
ALTER TABLE issue ADD COLUMN start_date DATE DEFAULT NULL;
ALTER TABLE issue ADD COLUMN due_date DATE DEFAULT NULL;
ALTER TABLE issue ADD COLUMN estimate_days INT DEFAULT NULL;
ALTER TABLE issue ADD COLUMN milestone TINYINT(1) NOT NULL DEFAULT 0;

--changeset claude:20261223090000-2
-- "successor starts after predecessor ends" - the only dependency type. Both issues belong to the
-- same project (may be different trackers); cycles are rejected in IssuePlanningService.
CREATE TABLE issue_dependency (
  id BIGINT(20) NOT NULL AUTO_INCREMENT,
  predecessor_id BIGINT(20) NOT NULL,
  successor_id BIGINT(20) NOT NULL,
  created_at DATETIME DEFAULT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uq_issue_dependency UNIQUE (predecessor_id, successor_id),
  CONSTRAINT fk_issue_dependency_predecessor FOREIGN KEY (predecessor_id) REFERENCES issue (id) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT fk_issue_dependency_successor FOREIGN KEY (successor_id) REFERENCES issue (id) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
