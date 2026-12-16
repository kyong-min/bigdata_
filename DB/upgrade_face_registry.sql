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
