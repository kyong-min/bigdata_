-- Run once on a database initialized from the original dump.
-- The new index also covers the existing foreign key on emp_id.
ALTER TABLE accesslog
    ADD INDEX idx_accesslog_employee_time (emp_id, access_time, log_id),
    DROP INDEX emp_id;
