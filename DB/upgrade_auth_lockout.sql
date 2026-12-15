-- UTC epoch microseconds. Zero denotes an unused slot. Newest failure first.
CREATE TABLE IF NOT EXISTS auth_lockout (
    emp_id VARCHAR(20) NOT NULL,
    locked_until BIGINT NOT NULL DEFAULT 0,
    failure_1 BIGINT NOT NULL DEFAULT 0,
    failure_2 BIGINT NOT NULL DEFAULT 0,
    failure_3 BIGINT NOT NULL DEFAULT 0,
    failure_4 BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (emp_id),
    CONSTRAINT fk_lockout_employee FOREIGN KEY (emp_id) REFERENCES employinfo (emp_id)
        ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
