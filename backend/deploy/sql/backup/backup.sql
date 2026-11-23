-- FAS database backup (MP 19-01; TOR 27.4). Run by the DBA or a SQL Server Agent job under the backup principal, with
-- sqlcmd variables (nothing secret is stored here):
--
--   sqlcmd -S <server> -d master -v DB="fas" KIND="FULL" DIR="/var/opt/mssql/backup" CERT="fas_backup_cert" -i backup.sql
--
--   DB    the FAS database
--   KIND  FULL (weekly), DIFF (daily) or LOG (every 15 minutes); the schedule follows PCSO's approved RPO (CL-038)
--   DIR   a local or mounted backup folder; the off-site or cloud copy of that folder is made by the storage or a
--         BACKUP ... TO URL job (see docs/ops/backup-and-recovery.md)
--   CERT  the server certificate that encrypts backups (AES-256). It and its private key are backed up separately and
--         kept apart from the backups (key recovery, MP 19-05). Leave empty only on a test server.
--
-- Every backup is checksummed and verified at once; the file name carries the kind and the UTC time.
SET NOCOUNT ON;
DECLARE @db SYSNAME = N'$(DB)', @kind NVARCHAR(4) = N'$(KIND)', @dir NVARCHAR(400) = N'$(DIR)', @cert SYSNAME = N'$(CERT)';
DECLARE @stamp NVARCHAR(20) = REPLACE(REPLACE(REPLACE(CONVERT(NVARCHAR(19), SYSUTCDATETIME(), 126), '-', ''), ':', ''), 'T', '-');
DECLARE @file NVARCHAR(600) = @dir + N'/' + @db + N'-' + LOWER(@kind) + N'-' + @stamp + CASE WHEN @kind = N'LOG' THEN N'.trn' ELSE N'.bak' END;
DECLARE @sql NVARCHAR(MAX);

IF DB_ID(@db) IS NULL THROW 50001, 'No such database', 1;
IF @kind NOT IN (N'FULL', N'DIFF', N'LOG') THROW 50002, 'KIND is FULL, DIFF or LOG', 1;
IF @kind = N'LOG' AND (SELECT recovery_model_desc FROM sys.databases WHERE name = @db) = N'SIMPLE'
    THROW 50003, 'Log backups need the FULL recovery model', 1;

SET @sql = CASE @kind WHEN N'LOG' THEN N'BACKUP LOG ' ELSE N'BACKUP DATABASE ' END + QUOTENAME(@db) + N' TO DISK = @file WITH '
    + CASE @kind WHEN N'DIFF' THEN N'DIFFERENTIAL, ' ELSE N'' END
    + N'CHECKSUM, INIT, FORMAT, NAME = @name'
    + CASE WHEN SERVERPROPERTY('EngineEdition') IN (2, 3, 5, 8) THEN N', COMPRESSION' ELSE N'' END
    + CASE WHEN @cert <> N'' THEN N', ENCRYPTION (ALGORITHM = AES_256, SERVER CERTIFICATE = ' + QUOTENAME(@cert) + N')' ELSE N'' END;
DECLARE @name NVARCHAR(128) = @db + N' ' + @kind + N' ' + @stamp;
EXEC sp_executesql @sql, N'@file NVARCHAR(600), @name NVARCHAR(128)', @file = @file, @name = @name;

-- the backup must read back with valid checksums before it counts
RESTORE VERIFYONLY FROM DISK = @file WITH CHECKSUM;
SELECT @file AS backup_file, @kind AS kind;
