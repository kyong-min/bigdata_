-- Template. Replace account, host and database for each NEW API-only principal.
-- Provision the new password via the DBA's secret manager first.
GRANT SELECT(emp_id,name,department) ON employee_access_db.employinfo TO 'api_east'@'127.0.0.1';
GRANT SELECT(emp_id,employment_status) ON employee_access_db.employee_access TO 'api_east'@'127.0.0.1';
GRANT SELECT(enrollment_id) ON employee_access_db.face_enrollment_history TO 'api_east'@'127.0.0.1';
GRANT SELECT(enrollment_id) ON employee_access_db.face_review_history TO 'api_east'@'127.0.0.1';
GRANT SELECT,INSERT ON employee_access_db.face_registry TO 'api_east'@'127.0.0.1';
GRANT SELECT ON employee_access_db.face_registrar TO 'api_east'@'127.0.0.1';
INSERT INTO employee_access_db.face_registrar VALUES ('api_east','EAST',1);
