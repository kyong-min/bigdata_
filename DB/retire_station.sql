-- Template for a dedicated former station login. Substitute exact user and host.
-- Lock first and terminate remaining sessions as part of the maintenance window.
ALTER USER 'east'@'127.0.0.1' ACCOUNT LOCK;
REVOKE ALL PRIVILEGES, GRANT OPTION FROM 'east'@'127.0.0.1';
