--liquibase formatted sql

--changeset claude:20261223150000-1
-- Planner step 2 (KSFX issue #23): saved Gantt views per project. A plan is only a view on the
-- project's issues - filters (trackers, labels, assignees, statuses), row grouping and time scale
-- live as JSON in settings (PlannerPlan.Settings); moving an issue in one plan moves it everywhere.
CREATE TABLE planner_plan (
  id BIGINT(20) NOT NULL AUTO_INCREMENT,
  project_id BIGINT(20) NOT NULL,
  name VARCHAR(255) NOT NULL,
  settings LONGTEXT DEFAULT NULL,
  created_by VARCHAR(255) DEFAULT NULL,
  created_at DATETIME DEFAULT NULL,
  updated_at DATETIME DEFAULT NULL,
  PRIMARY KEY (id),
  CONSTRAINT fk_planner_plan_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
