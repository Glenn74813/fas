# Backup, recovery and records retention

**For:** the PCSO database administrator and the FAS system administrator. **Covers:** MP 19-01 to 19-06; TOR 27.4. The recovery point and recovery time objectives, and the high-availability set-up, wait for PCSO's approval (CL-038). The schedule below is a proposal to be adjusted to them.

## 1. Backups (MP 19-01)

The script is `backend/deploy/sql/backup/backup.sql`, run with sqlcmd variables. No secret is written in it.

| Kind | When (proposed) | Command |
|---|---|---|
| Full | Weekly, Sunday 01:00 | `sqlcmd -S <server> -d master -v DB="fas" KIND="FULL" DIR="<folder>" CERT="fas_backup_cert" -i backup.sql` |
| Differential | Daily, 01:00 (not Sunday) | the same, with `KIND="DIFF"` |
| Transaction log | Every 15 minutes | the same, with `KIND="LOG"` (the database must use the FULL recovery model) |

Every backup is:
- **checksummed:** `WITH CHECKSUM`;
- **verified at once:** `RESTORE VERIFYONLY`;
- **compressed:** where the edition allows it;
- **encrypted:** AES-256 with the server certificate named in `CERT`.

The file name carries the database, the kind and the UTC time. Schedule the three kinds as SQL Server Agent jobs, or with the platform's scheduler where Agent is not available.

**Off-site copy.** Copy the backup folder off site after each job, by storage replication or a copy job to another site. Alternatively, back up straight to cloud storage with `BACKUP … TO URL` and a credential the DBA creates on the server, never in a script. Keep at least:
- the last two full backups with their differentials and logs on site;
- the last 35 days off site.

## 2. Integrity checks and restoration tests (MP 19-02)

- **Weekly.** Run `DBCC CHECKDB (fas) WITH NO_INFOMSGS` on the live database, outside office hours.
- **Monthly, and after any change to the backup set-up.** Run `backend/deploy/sql/backup/restore-test.sql`:

  ```
  sqlcmd -S <server> -d master -v DB="fas" FILE="<latest full backup>" COPY="fas_restore_test" -i restore-test.sql
  ```

  The script:
  - verifies the backup;
  - restores it as a scratch copy;
  - runs `DBCC CHECKDB` on the copy;
  - lists every table whose row count differs from the live database, which is expected only for tables written since the backup;
  - drops the copy.

  Keep the output as evidence of the test.

These scripts are tested by `BackupRestoreIT` on SQL Server. It takes encrypted full, differential and log backups, then restores the full backup. The restored copy matches the source, and a row written afterwards is reported.

## 3. Restoring after a failure (MP 19-03)

1. Stop the FAS application nodes.
2. Restore, all `WITH NORECOVERY` except the last step:
   - the last full backup;
   - the last differential;
   - every log backup since, in order.
3. Finish with `WITH RECOVERY`. To stop at a point in time, use `STOPAT` on the last log.
4. Run `backend/deploy/sql/database-roles.sql`, then start one application node. Flyway checks the schema version at start.
5. Run the **recovery checks** (§4) before users are let back in.

## 4. After an interruption: recovery checks (MP 19-04)

Each change in the FAS commits completely or not at all. A posting, its ledger balances and its audit record share one database transaction. What a crash can leave behind is work that was *claimed but not finished*:
- an outbound message or e-mail held in sending;
- a retry-safe request left open.

**Operations › Recovery checks › Run the checks now** runs every module's consistency checks:
- every posted journal balances and matches its totals;
- the ledger balances equal the posted entries;
- stock balances equal their stock cards;
- no outbound message is stuck in sending, and none has failed for good;
- no e-mail or SMS is stuck in sending;
- no retry-safe request was left open.

Each failing check names examples and what to do. The checks also run every night at 01:30 Manila time, and anything they find goes to the error log, which alerts the administrators. Repairs are made only through the normal, audited functions, never by editing tables.

## 5. Configuration and key recovery (MP 19-05)

| What | Where it lives | How it is recovered |
|---|---|---|
| FAS settings, rates, rules, numbering, templates | In the database (approved, versioned configuration) | With the database backups; nothing to do separately |
| Backup encryption certificate and private key | `master` on the database server | Back up once, and again after any renewal:<br>`BACKUP CERTIFICATE fas_backup_cert TO FILE = '<path>.cer' WITH PRIVATE KEY (FILE = '<path>.pvk', ENCRYPTION BY PASSWORD = '<from the vault>')`.<br>Keep the files and the password apart from the backups, in PCSO's key vault. Without them, encrypted backups cannot be restored. |
| Database master key, TDE keys (if TDE is enabled) | `master` | As above, with `BACKUP MASTER KEY` and `BACKUP CERTIFICATE`, to the key vault |
| Application secrets (Entra client secret, database credentials, mail and SMS credentials, signing keys) | The deployment's secret store, never in the source code or images | Re-issued from their owners (Entra admin, DBA, providers) and placed back in the secret store; rotate any that may have leaked |
| Application images and deployment configuration | The image registry and the deployment repository | Redeploy the tagged release |

## 6. Records retention and legal holds (MP 19-06)

- **Retention period.** Records are kept at least 10 years. PCSO approves the period as the setting `ops.retention-years` (10 to 100). Until it is approved, the minimum of 10 applies.
- **Retention schedule.** **Operations › Retention and legal holds** shows journals, vouchers, bills and the audit trail counted by year. Each year shows the last year it must be kept through, and whether it may now be offloaded to archive storage.
- **No deletion.** The FAS never deletes a record, automatically or otherwise. Offloading an eligible year to archive storage is a DBA procedure approved by PCSO's records officer. The archive stays readable and indexed by year.
- **Legal holds.** A hold covers one record, or a whole kind of record, under a stated reason and authority (for example a COA notice or a court order). A held kind of record is never shown as eligible for offloading. A hold is released only by someone other than the person who placed it, with a reason. Placing and releasing holds are audited.
