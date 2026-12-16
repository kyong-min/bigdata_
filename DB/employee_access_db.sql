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

-- Missing policy means no access. Do not infer employment from the employee directory.
CREATE TABLE IF NOT EXISTS employee_access (
    emp_id VARCHAR(20) NOT NULL PRIMARY KEY,
    employment_status ENUM('ACTIVE','LEAVE','RESIGNED') NOT NULL,
    access_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT chk_employee_access CHECK (access_enabled = 0 OR
        (access_enabled = 1 AND employment_status = 'ACTIVE')),
    CONSTRAINT fk_employee_access FOREIGN KEY (emp_id) REFERENCES employinfo(emp_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS employee_access_history (
    change_id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    emp_id VARCHAR(20) NOT NULL,
    changed_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    changed_by VARCHAR(288) NOT NULL,
    previous_status VARCHAR(10),
    previous_enabled BOOLEAN,
    new_status VARCHAR(10) NOT NULL,
    new_enabled BOOLEAN NOT NULL,
    reason VARCHAR(200) NOT NULL,
    KEY employee_changes (emp_id, change_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Use a dedicated, least-privileged routine owner. Invoke on a standalone connection.
DELIMITER //
CREATE PROCEDURE IF NOT EXISTS manage_employee_access(
    IN p_id VARCHAR(100), IN p_action VARCHAR(32), IN p_reason VARCHAR(500))
SQL SECURITY DEFINER
BEGIN
    DECLARE employee VARCHAR(20);
    DECLARE old_status VARCHAR(10);
    DECLARE old_enabled BOOLEAN;
    DECLARE next_status VARCHAR(10);
    DECLARE next_enabled BOOLEAN DEFAULT FALSE;
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
        ROLLBACK;
        RESIGNAL;
    END;

    START TRANSACTION;
    IF p_reason IS NULL OR CHAR_LENGTH(TRIM(p_reason)) NOT BETWEEN 1 AND 200 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'A reason (1-200 characters) is required';
    END IF;
    SELECT emp_id INTO employee FROM employinfo WHERE emp_id=p_id FOR UPDATE;
    IF employee IS NULL OR CAST(employee AS BINARY) <> CAST(p_id AS BINARY) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Unknown or noncanonical employee ID';
    END IF;
    SELECT employment_status, access_enabled INTO old_status, old_enabled
        FROM employee_access WHERE emp_id=employee FOR UPDATE;
    CASE p_action
        WHEN 'ACTIVE' THEN
            SET next_status='ACTIVE';
            SET next_enabled=IF(old_status='ACTIVE', old_enabled, FALSE);
        WHEN 'LEAVE' THEN SET next_status='LEAVE';
        WHEN 'RESIGNED' THEN SET next_status='RESIGNED';
        WHEN 'ALLOW' THEN
            IF old_status IS NULL OR old_status <> 'ACTIVE' THEN
                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Only active employees can be granted access';
            END IF;
            SET next_status=old_status;
            SET next_enabled=TRUE;
        WHEN 'DENY' THEN
            IF old_status IS NULL THEN
                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'No policy; already denied';
            END IF;
            SET next_status=old_status;
        ELSE SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Unknown action';
    END CASE;
    IF old_status='RESIGNED' AND next_status <> 'RESIGNED' THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Retired identity; use a new employee ID and enrollment';
    END IF;
    IF old_status IS NULL THEN
        INSERT INTO employee_access(emp_id,employment_status,access_enabled)
        VALUES(employee,next_status,next_enabled);
    ELSE
        UPDATE employee_access SET employment_status=next_status,access_enabled=next_enabled
        WHERE emp_id=employee;
    END IF;
    INSERT INTO employee_access_history
        (emp_id,changed_by,previous_status,previous_enabled,new_status,new_enabled,reason)
    VALUES(employee,USER(),old_status,old_enabled,next_status,next_enabled,TRIM(p_reason));
    COMMIT;
END//
DELIMITER ;

-- Apply after upgrade_employee_access.sql on the single writable MySQL 8.0.29+ primary.
CREATE TABLE IF NOT EXISTS face_registrar (
    login_name VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin PRIMARY KEY,
    branch VARCHAR(32) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    CHECK (branch REGEXP '^[A-Za-z0-9_-]{1,20}$')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS face_registry (
    emp_id VARCHAR(20) PRIMARY KEY,
    enrollment_id CHAR(36) NOT NULL UNIQUE,
    branch VARCHAR(32) NOT NULL,
    encrypted_vector VARBINARY(540) NOT NULL,
    encrypted_photo MEDIUMBLOB NOT NULL,
    approvals JSON NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT fk_registry_employee FOREIGN KEY(emp_id) REFERENCES employinfo(emp_id),
    CHECK (OCTET_LENGTH(encrypted_vector)=540 AND JSON_TYPE(approvals)='ARRAY')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS face_review_history (
    review_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    enrollment_id CHAR(36) NOT NULL,
    emp_id VARCHAR(20) NOT NULL,
    branch VARCHAR(32) NOT NULL,
    candidate_id VARCHAR(20) NOT NULL,
    candidate_branch VARCHAR(32) NOT NULL,
    score DOUBLE NOT NULL,
    approved_by VARCHAR(288) NOT NULL,
    approved_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    decision VARCHAR(40) NOT NULL DEFAULT 'VERIFIED_DIFFERENT_PERSON',
    KEY reviewed_new (emp_id,review_id),
    KEY reviewed_existing (candidate_id,review_id),
    UNIQUE KEY reviewed_pair (enrollment_id,candidate_id),
    CHECK (score >= 0.40 AND score < 0.50 AND emp_id <> candidate_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

DELIMITER //
CREATE TRIGGER IF NOT EXISTS validate_face_registrar BEFORE INSERT ON face_registry FOR EACH ROW
BEGIN
    DECLARE site VARCHAR(32);
    DECLARE active_id VARCHAR(20);
    SELECT branch INTO site FROM face_registrar
      WHERE login_name=SUBSTRING_INDEX(USER(),'@',1) AND enabled=1 FOR SHARE;
    IF site IS NULL OR BINARY site <> BINARY NEW.branch THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Registrar not authorized';
    END IF;
    SELECT emp_id INTO active_id FROM employee_access
      WHERE emp_id=NEW.emp_id AND employment_status='ACTIVE' FOR SHARE;
    IF active_id IS NULL OR BINARY active_id <> BINARY NEW.emp_id THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Active canonical employee required';
    END IF;
END//
CREATE TRIGGER IF NOT EXISTS log_face_approvals AFTER INSERT ON face_registry FOR EACH ROW
BEGIN
    INSERT INTO face_review_history(enrollment_id,emp_id,branch,candidate_id,candidate_branch,score,approved_by)
    SELECT NEW.enrollment_id,NEW.emp_id,NEW.branch,j.candidate,j.site,j.similarity,USER()
    FROM JSON_TABLE(NEW.approvals, '$[*]' COLUMNS(
        candidate VARCHAR(20) PATH '$.candidate' ERROR ON EMPTY,
        site VARCHAR(32) PATH '$.site' ERROR ON EMPTY,
        similarity DOUBLE PATH '$.score' ERROR ON EMPTY)) AS j;
END//
CREATE TRIGGER IF NOT EXISTS purge_retired_registry AFTER UPDATE ON employee_access FOR EACH ROW
BEGIN
    IF NEW.employment_status='RESIGNED' THEN
        DELETE FROM face_registry WHERE emp_id=NEW.emp_id;
    END IF;
END//
DELIMITER ;
