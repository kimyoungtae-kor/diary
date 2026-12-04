CREATE TABLE IF NOT EXISTS users (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    login_id VARCHAR(64) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    auth_version INT NOT NULL DEFAULT 1 CHECK (auth_version > 0),
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

-- Existing plans remain unassigned until their owner is explicitly verified.
ALTER TABLE plans
    ADD COLUMN IF NOT EXISTS owner_user_id BIGINT NULL,
    ADD INDEX IF NOT EXISTS plans_by_owner (owner_user_id, updated_at, id),
    ADD CONSTRAINT fk_plans_owner FOREIGN KEY IF NOT EXISTS (owner_user_id) REFERENCES users(id);
