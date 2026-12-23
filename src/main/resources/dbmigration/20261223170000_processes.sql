--liquibase formatted sql

--changeset claude:20261223170000-1
-- Processes: responsibilities (roles), process templates, running cases with their steps,
-- approvals and an append-only protocol. Case steps are copied from the template at start and
-- carry their own predecessor list, so a case is a self-contained step graph (room for BPMN later)
-- and later template edits never change running cases. Each step is backed by a normal issue.
CREATE TABLE process_role (
  id BIGINT(20) NOT NULL AUTO_INCREMENT,
  project_id BIGINT(20) NOT NULL,
  name VARCHAR(255) NOT NULL,
  description TEXT DEFAULT NULL,
  created_at DATETIME DEFAULT NULL,
  PRIMARY KEY (id),
  CONSTRAINT fk_process_role_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE process_role_member (
  id BIGINT(20) NOT NULL AUTO_INCREMENT,
  role_id BIGINT(20) NOT NULL,
  user_id BIGINT(20) DEFAULT NULL,
  agent_id BIGINT(20) DEFAULT NULL,
  absent TINYINT(1) NOT NULL DEFAULT 0,
  position INT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  CONSTRAINT fk_process_role_member_role FOREIGN KEY (role_id) REFERENCES process_role (id) ON DELETE CASCADE,
  CONSTRAINT fk_process_role_member_user FOREIGN KEY (user_id) REFERENCES ksfxuser (id) ON DELETE CASCADE,
  CONSTRAINT fk_process_role_member_agent FOREIGN KEY (agent_id) REFERENCES agent (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE process_template (
  id BIGINT(20) NOT NULL AUTO_INCREMENT,
  project_id BIGINT(20) NOT NULL,
  name VARCHAR(255) NOT NULL,
  description TEXT DEFAULT NULL,
  tracker_id BIGINT(20) DEFAULT NULL,
  fields LONGTEXT DEFAULT NULL,
  created_by VARCHAR(255) DEFAULT NULL,
  created_at DATETIME DEFAULT NULL,
  updated_at DATETIME DEFAULT NULL,
  PRIMARY KEY (id),
  CONSTRAINT fk_process_template_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT fk_process_template_tracker FOREIGN KEY (tracker_id) REFERENCES issue_tracker (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE process_template_step (
  id BIGINT(20) NOT NULL AUTO_INCREMENT,
  template_id BIGINT(20) NOT NULL,
  position INT NOT NULL,
  name VARCHAR(255) NOT NULL,
  step_type VARCHAR(20) NOT NULL,
  role_id BIGINT(20) DEFAULT NULL,
  duration_days INT NOT NULL DEFAULT 1,
  parallel TINYINT(1) NOT NULL DEFAULT 0,
  approvals_required VARCHAR(10) NOT NULL DEFAULT 'ONE',
  four_eyes TINYINT(1) NOT NULL DEFAULT 1,
  reject_to_position INT DEFAULT NULL,
  agents_may_approve TINYINT(1) NOT NULL DEFAULT 0,
  instructions LONGTEXT DEFAULT NULL,
  PRIMARY KEY (id),
  CONSTRAINT fk_process_template_step_template FOREIGN KEY (template_id) REFERENCES process_template (id) ON DELETE CASCADE,
  CONSTRAINT fk_process_template_step_role FOREIGN KEY (role_id) REFERENCES process_role (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE process_case (
  id BIGINT(20) NOT NULL AUTO_INCREMENT,
  project_id BIGINT(20) NOT NULL,
  template_id BIGINT(20) DEFAULT NULL,
  template_name VARCHAR(255) DEFAULT NULL,
  tracker_id BIGINT(20) DEFAULT NULL,
  title VARCHAR(255) NOT NULL,
  status VARCHAR(20) NOT NULL,
  field_values LONGTEXT DEFAULT NULL,
  started_by_user_id BIGINT(20) DEFAULT NULL,
  started_by_agent_id BIGINT(20) DEFAULT NULL,
  started_at DATETIME DEFAULT NULL,
  completed_at DATETIME DEFAULT NULL,
  PRIMARY KEY (id),
  CONSTRAINT fk_process_case_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT fk_process_case_template FOREIGN KEY (template_id) REFERENCES process_template (id) ON DELETE SET NULL,
  CONSTRAINT fk_process_case_tracker FOREIGN KEY (tracker_id) REFERENCES issue_tracker (id) ON DELETE SET NULL,
  CONSTRAINT fk_process_case_user FOREIGN KEY (started_by_user_id) REFERENCES ksfxuser (id) ON DELETE SET NULL,
  CONSTRAINT fk_process_case_agent FOREIGN KEY (started_by_agent_id) REFERENCES agent (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE process_case_step (
  id BIGINT(20) NOT NULL AUTO_INCREMENT,
  case_id BIGINT(20) NOT NULL,
  position INT NOT NULL,
  name VARCHAR(255) NOT NULL,
  step_type VARCHAR(20) NOT NULL,
  role_id BIGINT(20) DEFAULT NULL,
  role_name VARCHAR(255) DEFAULT NULL,
  predecessors VARCHAR(1000) DEFAULT NULL,
  approvals_required VARCHAR(10) NOT NULL DEFAULT 'ONE',
  four_eyes TINYINT(1) NOT NULL DEFAULT 1,
  reject_to_position INT DEFAULT NULL,
  agents_may_approve TINYINT(1) NOT NULL DEFAULT 0,
  instructions LONGTEXT DEFAULT NULL,
  issue_id BIGINT(20) DEFAULT NULL,
  status VARCHAR(20) NOT NULL,
  round INT NOT NULL DEFAULT 0,
  activated_at DATETIME DEFAULT NULL,
  completed_at DATETIME DEFAULT NULL,
  completed_by_user_id BIGINT(20) DEFAULT NULL,
  completed_by_agent_id BIGINT(20) DEFAULT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uq_process_case_step_issue (issue_id),
  CONSTRAINT fk_process_case_step_case FOREIGN KEY (case_id) REFERENCES process_case (id) ON DELETE CASCADE,
  CONSTRAINT fk_process_case_step_role FOREIGN KEY (role_id) REFERENCES process_role (id) ON DELETE SET NULL,
  CONSTRAINT fk_process_case_step_issue FOREIGN KEY (issue_id) REFERENCES issue (id) ON DELETE SET NULL,
  CONSTRAINT fk_process_case_step_user FOREIGN KEY (completed_by_user_id) REFERENCES ksfxuser (id) ON DELETE SET NULL,
  CONSTRAINT fk_process_case_step_agent FOREIGN KEY (completed_by_agent_id) REFERENCES agent (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE process_approval (
  id BIGINT(20) NOT NULL AUTO_INCREMENT,
  case_step_id BIGINT(20) NOT NULL,
  round INT NOT NULL,
  user_id BIGINT(20) DEFAULT NULL,
  agent_id BIGINT(20) DEFAULT NULL,
  user_name VARCHAR(255) DEFAULT NULL,
  decision VARCHAR(20) NOT NULL,
  comment TEXT DEFAULT NULL,
  created_at DATETIME DEFAULT NULL,
  PRIMARY KEY (id),
  CONSTRAINT fk_process_approval_step FOREIGN KEY (case_step_id) REFERENCES process_case_step (id) ON DELETE CASCADE,
  CONSTRAINT fk_process_approval_user FOREIGN KEY (user_id) REFERENCES ksfxuser (id) ON DELETE SET NULL,
  CONSTRAINT fk_process_approval_agent FOREIGN KEY (agent_id) REFERENCES agent (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE process_event (
  id BIGINT(20) NOT NULL AUTO_INCREMENT,
  case_id BIGINT(20) NOT NULL,
  case_step_id BIGINT(20) DEFAULT NULL,
  actor_name VARCHAR(255) DEFAULT NULL,
  actor_is_agent TINYINT(1) NOT NULL DEFAULT 0,
  event_type VARCHAR(40) NOT NULL,
  message TEXT DEFAULT NULL,
  created_at DATETIME DEFAULT NULL,
  PRIMARY KEY (id),
  KEY ix_process_event_case (case_id),
  CONSTRAINT fk_process_event_case FOREIGN KEY (case_id) REFERENCES process_case (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
