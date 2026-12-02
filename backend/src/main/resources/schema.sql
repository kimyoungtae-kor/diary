CREATE TABLE IF NOT EXISTS plans (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    title VARCHAR(120) NOT NULL,
    start_date DATE NOT NULL,
    end_date DATE NOT NULL,
    priority VARCHAR(6) NOT NULL CHECK (priority IN ('HIGH', 'MEDIUM', 'LOW')),
    success_criteria VARCHAR(1000) NOT NULL,
    estimated_minutes INT NOT NULL CHECK (estimated_minutes >= 0),
    version INT NOT NULL CHECK (version > 0),
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    CHECK (end_date >= start_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE IF NOT EXISTS plan_revisions (
    plan_id BIGINT NOT NULL,
    version INT NOT NULL CHECK (version > 0),
    title VARCHAR(120) NOT NULL,
    start_date DATE NOT NULL,
    end_date DATE NOT NULL,
    priority VARCHAR(6) NOT NULL,
    success_criteria VARCHAR(1000) NOT NULL,
    estimated_minutes INT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (plan_id, version),
    CONSTRAINT fk_plan_revisions_plan FOREIGN KEY (plan_id) REFERENCES plans(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE IF NOT EXISTS tasks (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    plan_id BIGINT NOT NULL,
    title VARCHAR(120) NOT NULL,
    notes VARCHAR(3000) NOT NULL,
    due_date DATE NOT NULL,
    priority VARCHAR(6) NOT NULL CHECK (priority IN ('HIGH', 'MEDIUM', 'LOW')),
    estimated_minutes INT NOT NULL CHECK (estimated_minutes >= 0),
    status VARCHAR(12) NOT NULL CHECK (status IN ('IN_PROGRESS', 'COMPLETED')),
    completion_cycle INT NOT NULL CHECK (completion_cycle > 0),
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    deleted_at DATETIME(6),
    INDEX tasks_by_plan (plan_id, deleted_at, due_date, id),
    CONSTRAINT fk_tasks_plan FOREIGN KEY (plan_id) REFERENCES plans(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE IF NOT EXISTS task_tags (
    task_id BIGINT NOT NULL,
    tag VARCHAR(32) NOT NULL,
    position_index INT NOT NULL,
    PRIMARY KEY (task_id, tag),
    UNIQUE (task_id, position_index),
    CONSTRAINT fk_task_tags_task FOREIGN KEY (task_id) REFERENCES tasks(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE IF NOT EXISTS execution_logs (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    task_id BIGINT NOT NULL,
    started_at DATETIME(6) NOT NULL,
    ended_at DATETIME(6) NOT NULL,
    actual_minutes INT NOT NULL CHECK (actual_minutes >= 0),
    blocker VARCHAR(1500) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    CHECK (ended_at >= started_at),
    INDEX execution_logs_by_task (task_id, started_at, id),
    CONSTRAINT fk_execution_logs_task FOREIGN KEY (task_id) REFERENCES tasks(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE IF NOT EXISTS task_completions (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    task_id BIGINT NOT NULL,
    completion_cycle INT NOT NULL,
    request_key VARCHAR(80) NOT NULL,
    completed_at DATETIME(6) NOT NULL,
    UNIQUE (task_id, completion_cycle),
    UNIQUE (task_id, request_key),
    CONSTRAINT fk_task_completions_task FOREIGN KEY (task_id) REFERENCES tasks(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE IF NOT EXISTS reviews (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    plan_id BIGINT NOT NULL,
    from_date DATE,
    to_date DATE,
    reflection VARCHAR(3000) NOT NULL,
    improvement VARCHAR(500) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    CHECK (from_date IS NULL OR to_date IS NULL OR from_date <= to_date),
    INDEX reviews_by_plan (plan_id, id),
    CONSTRAINT fk_reviews_plan FOREIGN KEY (plan_id) REFERENCES plans(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE IF NOT EXISTS review_followups (
    review_id BIGINT PRIMARY KEY,
    plan_id BIGINT NOT NULL UNIQUE,
    improvement VARCHAR(500) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_review_followups_review FOREIGN KEY (review_id) REFERENCES reviews(id),
    CONSTRAINT fk_review_followups_plan FOREIGN KEY (plan_id) REFERENCES plans(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;
