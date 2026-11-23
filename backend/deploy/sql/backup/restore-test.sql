-- Periodic restoration test (MP 19-02): restores the latest full backup of the FAS database as a scratch copy, checks
-- its integrity and compares the row count of every table with the live database, then drops the copy. Run monthly,
-- and after every change to the backup set-up, on a server with room for one more copy:
--
--   sqlcmd -S <server> -d master -v DB="fas" FILE="/var/opt/mssql/backup/fas-full-20261027-020000.bak" COPY="fas_restore_test" -i restore-test.sql
--
-- Encrypted backups restore only where the backup certificate (and its private key) has been restored to master.
-- The result lists every table whose count differs (expected only for tables written since the backup was taken).
SET NOCOUNT ON;
DECLARE @db SYSNAME = N'$(DB)', @file NVARCHAR(600) = N'$(FILE)', @copy SYSNAME = N'$(COPY)', @sql NVARCHAR(MAX) = N'';

IF @copy = @db OR @copy IN (N'master', N'model', N'msdb', N'tempdb') THROW 50010, 'COPY must be a scratch database name', 1;
IF DB_ID(@copy) IS NOT NULL THROW 50011, 'COPY already exists; drop it or choose another name', 1;
RESTORE VERIFYONLY FROM DISK = @file WITH CHECKSUM;

-- new file names beside the server's default data and log folders; the backup is of DB, so its files are DB's
DECLARE @data NVARCHAR(260) = CAST(SERVERPROPERTY('InstanceDefaultDataPath') AS NVARCHAR(260)),
        @log NVARCHAR(260) = CAST(SERVERPROPERTY('InstanceDefaultLogPath') AS NVARCHAR(260));
SELECT @sql = @sql + N', MOVE N''' + REPLACE(name, N'''', N'''''') + N''' TO N''' + CASE type WHEN 1 THEN @log ELSE @data END
    + @copy + N'_' + CAST(file_id AS NVARCHAR(10)) + CASE type WHEN 1 THEN N'.ldf' ELSE N'.mdf' END + N''''
FROM sys.master_files WHERE database_id = DB_ID(@db);
SET @sql = N'RESTORE DATABASE ' + QUOTENAME(@copy) + N' FROM DISK = @file WITH CHECKSUM, RECOVERY' + @sql;
EXEC sp_executesql @sql, N'@file NVARCHAR(600)', @file = @file;

SET @sql = N'DBCC CHECKDB (' + QUOTENAME(@copy) + N') WITH NO_INFOMSGS, ALL_ERRORMSGS';
EXEC (@sql);

-- row counts of every user table, live against restored
DECLARE @counts NVARCHAR(MAX) = N'
    SELECT s.name + ''.'' + t.name AS table_name, SUM(p.rows) AS row_count
    FROM {db}.sys.tables t JOIN {db}.sys.schemas s ON s.schema_id = t.schema_id
    JOIN {db}.sys.partitions p ON p.object_id = t.object_id AND p.index_id IN (0, 1)
    WHERE t.is_ms_shipped = 0 GROUP BY s.name, t.name';
SET @sql = N'WITH live AS (' + REPLACE(@counts, N'{db}', QUOTENAME(@db)) + N'), copy AS (' + REPLACE(@counts, N'{db}', QUOTENAME(@copy)) + N')
    SELECT COALESCE(l.table_name, c.table_name) AS table_name, l.row_count AS live_rows, c.row_count AS restored_rows
    FROM live l FULL JOIN copy c ON c.table_name = l.table_name
    WHERE l.row_count IS NULL OR c.row_count IS NULL OR l.row_count <> c.row_count ORDER BY 1';
EXEC (@sql);

SET @sql = N'ALTER DATABASE ' + QUOTENAME(@copy) + N' SET SINGLE_USER WITH ROLLBACK IMMEDIATE; DROP DATABASE ' + QUOTENAME(@copy) + N';';
EXEC (@sql);
