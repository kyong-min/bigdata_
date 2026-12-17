-- Apply after upgrade_face_registry.sql. No import privileges by default.
CREATE TABLE IF NOT EXISTS face_importer (
    login_name VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin PRIMARY KEY
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS face_enrollment_history (
    enrollment_id CHAR(36) PRIMARY KEY,
    emp_id VARCHAR(20) NOT NULL,
    branch VARCHAR(32) NOT NULL,
    registered_by VARCHAR(288) NOT NULL,
    method ENUM('LIVE_9_BADGE','LEGACY_IMPORT') NOT NULL,
    recorded_at TIMESTAMP(6) DEFAULT CURRENT_TIMESTAMP(6),
    KEY employee_time(emp_id,recorded_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

DELIMITER //
CREATE TRIGGER IF NOT EXISTS audit_face_registration AFTER INSERT ON face_registry FOR EACH ROW
BEGIN
    DECLARE mode_name VARCHAR(20) DEFAULT 'LEGACY_IMPORT';
    IF BINARY @fracs_verified_id = BINARY NEW.enrollment_id THEN
        SET mode_name='LIVE_9_BADGE';
    ELSEIF NOT EXISTS (SELECT 1 FROM face_importer
        WHERE login_name=SUBSTRING_INDEX(USER(),'@',1)) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Legacy import disabled';
    END IF;
    INSERT INTO face_enrollment_history(enrollment_id,emp_id,branch,registered_by,method)
    VALUES(NEW.enrollment_id,NEW.emp_id,NEW.branch,USER(),mode_name);
END//
DELIMITER ;
