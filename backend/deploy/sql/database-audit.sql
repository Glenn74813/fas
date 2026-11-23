-- Database change logging (RMC 5-2021 Annex B item 11.s "database record modification is logged"; TOR 27.6.14).
-- SQL Server Audit records every INSERT, UPDATE and DELETE in the FAS database, by any login (the application included),
-- and every change to schemas, permissions, roles and users, in audit files outside the database. It complements the
-- application's own audit trail (aud.audit_event), which records who did what in business terms.
--
-- Run as a sysadmin in the FAS database, after the migrations and database-roles.sql. It can be run again safely.
-- The DBA sets @path to a folder the SQL Server service account can write to and that is backed up and kept for
-- ten years (RR 17-2013), and reads the files with sys.fn_get_audit_file (as in the operations manual).

DECLARE @path NVARCHAR(260) = N'/var/opt/mssql/data/';   -- the DBA's folder for the audit files
IF NOT EXISTS (SELECT 1 FROM sys.server_audits WHERE name = 'fas_change_audit')
    EXEC (N'CREATE SERVER AUDIT fas_change_audit TO FILE (FILEPATH = ''' + @path + N''', MAXSIZE = 256 MB, RESERVE_DISK_SPACE = OFF)
          WITH (QUEUE_DELAY = 1000, ON_FAILURE = CONTINUE)');
GO

IF EXISTS (SELECT 1 FROM sys.server_audits WHERE name = 'fas_change_audit' AND is_state_enabled = 0)
    ALTER SERVER AUDIT fas_change_audit WITH (STATE = ON);
GO

-- Failed and successful sign-ins to SQL Server itself (the application signs in with its own login).
IF NOT EXISTS (SELECT 1 FROM sys.server_audit_specifications WHERE name = 'fas_login_audit_spec')
    CREATE SERVER AUDIT SPECIFICATION fas_login_audit_spec FOR SERVER AUDIT fas_change_audit
        ADD (FAILED_LOGIN_GROUP), ADD (SUCCESSFUL_LOGIN_GROUP), ADD (SERVER_ROLE_MEMBER_CHANGE_GROUP)
        WITH (STATE = ON);
GO

-- Every record change in this database, and every change to its schema and security.
DECLARE @spec NVARCHAR(MAX) = N'CREATE DATABASE AUDIT SPECIFICATION fas_change_audit_spec FOR SERVER AUDIT fas_change_audit
              ADD (INSERT, UPDATE, DELETE ON DATABASE::' + QUOTENAME(DB_NAME()) + N' BY public),
              ADD (SCHEMA_OBJECT_CHANGE_GROUP), ADD (DATABASE_PERMISSION_CHANGE_GROUP), ADD (DATABASE_ROLE_MEMBER_CHANGE_GROUP),
              ADD (DATABASE_PRINCIPAL_CHANGE_GROUP), ADD (AUDIT_CHANGE_GROUP)
              WITH (STATE = ON)';
IF NOT EXISTS (SELECT 1 FROM sys.database_audit_specifications WHERE name = 'fas_change_audit_spec')
    EXEC (@spec);
GO

IF EXISTS (SELECT 1 FROM sys.database_audit_specifications WHERE name = 'fas_change_audit_spec' AND is_state_enabled = 0)
    ALTER DATABASE AUDIT SPECIFICATION fas_change_audit_spec WITH (STATE = ON);
GO
