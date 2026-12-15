-- Bootstrap a new schema. Safe to run again against an existing database.
CREATE TABLE IF NOT EXISTS employinfo (
    emp_id VARCHAR(20) NOT NULL,
    name VARCHAR(100) NOT NULL,
    department VARCHAR(100) DEFAULT NULL,
    registered_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (emp_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS accesslog (
    log_id BIGINT NOT NULL AUTO_INCREMENT,
    emp_id VARCHAR(20) NOT NULL,
    access_time DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    access_result ENUM('success', 'fail') NOT NULL,
    PRIMARY KEY (log_id),
    KEY idx_accesslog_employee_time (emp_id, access_time, log_id),
    CONSTRAINT accesslog_ibfk_1 FOREIGN KEY (emp_id) REFERENCES employinfo (emp_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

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
