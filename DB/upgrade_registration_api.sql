-- One-time cutover. Stop registration and disconnect old sessions first.
-- Run BEFORE provisioning new, server-only api_* or maintenance identities.
UPDATE face_registrar SET enabled=0;
DELETE FROM face_importer;
-- Explicit re-authorization is required. Only server-side principals can be registrars.
DELIMITER //
CREATE TRIGGER IF NOT EXISTS require_api_identity BEFORE INSERT ON face_registry FOR EACH ROW
BEGIN
    IF NOT REGEXP_LIKE(SUBSTRING_INDEX(USER(),'@',1),'^api_[A-Za-z0-9_]{1,28}$','c') THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='API account required';
    END IF;
END//
DELIMITER ;
