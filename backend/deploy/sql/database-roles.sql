-- Database roles of the FAS (TOR 27.6.4; F-security-model §8). Run by the DBA under the deploy principal, in the FAS
-- database, after the Flyway migrations and again after any migration that adds a schema. Idempotent.
--
-- No logins, users or passwords are created here: the DBA maps the approved principals (Entra ID groups or
-- service accounts) to these roles, e.g.  ALTER ROLE fas_app ADD MEMBER [<application principal>];
--
--   fas_migrator  Flyway migrations (FAS_DB_MIGRATION_USERNAME): DDL and data in every FAS schema.
--   fas_app       The application at run time (FAS_DB_USERNAME): read and write business data, but the audit log and the
--                 transaction log are append-only and no DDL is possible.
--   fas_readonly  Reporting and BI tools: read business data; no sessions, no write.
--   fas_auditor   COA and internal audit: read the audit, error and transaction logs only.

IF DATABASE_PRINCIPAL_ID('fas_migrator') IS NULL CREATE ROLE fas_migrator;
IF DATABASE_PRINCIPAL_ID('fas_app') IS NULL CREATE ROLE fas_app;
IF DATABASE_PRINCIPAL_ID('fas_readonly') IS NULL CREATE ROLE fas_readonly;
IF DATABASE_PRINCIPAL_ID('fas_auditor') IS NULL CREATE ROLE fas_auditor;
GO

-- The migrator owns the schema changes.
ALTER ROLE db_ddladmin ADD MEMBER fas_migrator;
ALTER ROLE db_datareader ADD MEMBER fas_migrator;
ALTER ROLE db_datawriter ADD MEMBER fas_migrator;
GO

-- Every FAS schema (all user schemas but dbo): the application reads and writes, reporting reads.
DECLARE @schema SYSNAME, @sql NVARCHAR(MAX);
DECLARE schemas CURSOR LOCAL FAST_FORWARD FOR
    SELECT s.name FROM sys.schemas s
    WHERE s.schema_id BETWEEN 5 AND 16383 AND s.name NOT IN ('dbo', 'guest', 'sys', 'INFORMATION_SCHEMA');
OPEN schemas;
FETCH NEXT FROM schemas INTO @schema;
WHILE @@FETCH_STATUS = 0
BEGIN
    SET @sql = N'GRANT SELECT, INSERT, UPDATE, DELETE, EXECUTE ON SCHEMA::' + QUOTENAME(@schema) + N' TO fas_app;';
    EXEC sp_executesql @sql;
    IF @schema NOT IN ('aud', 'ops')
    BEGIN
        SET @sql = N'GRANT SELECT ON SCHEMA::' + QUOTENAME(@schema) + N' TO fas_readonly;';
        EXEC sp_executesql @sql;
    END
    FETCH NEXT FROM schemas INTO @schema;
END
CLOSE schemas;
DEALLOCATE schemas;
GO

-- dbo holds the HTTP sessions (Spring Session) and Flyway's history: the application uses the sessions and reads the
-- history; reporting sees neither.
IF OBJECT_ID('dbo.SPRING_SESSION') IS NOT NULL GRANT SELECT, INSERT, UPDATE, DELETE ON dbo.SPRING_SESSION TO fas_app;
IF OBJECT_ID('dbo.SPRING_SESSION_ATTRIBUTES') IS NOT NULL GRANT SELECT, INSERT, UPDATE, DELETE ON dbo.SPRING_SESSION_ATTRIBUTES TO fas_app;
IF OBJECT_ID('dbo.flyway_schema_history') IS NOT NULL GRANT SELECT ON dbo.flyway_schema_history TO fas_app;
GO

-- Append-only logs: besides their triggers, the application may not change or remove rows (F §7).
DENY UPDATE, DELETE ON aud.audit_event TO fas_app;
DENY UPDATE, DELETE ON ops.transaction_log TO fas_app;
DENY DELETE ON ops.error_log TO fas_app;
GO

-- Auditors read the three logs (TOR 27.4.2) and the users they name.
GRANT SELECT ON SCHEMA::aud TO fas_auditor;
GRANT SELECT ON SCHEMA::ops TO fas_auditor;
GRANT SELECT ON iam.fas_user TO fas_auditor;
GO
