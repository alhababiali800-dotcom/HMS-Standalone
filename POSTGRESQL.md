# HMS PostgreSQL migration

This branch contains the relational schema and a persistence interface for the existing Java services. The existing Swing launcher still starts the desktop workflow with its local repository. Live use of the PostgreSQL path requires the authenticated service and Swing client integration.

## Schema and validation

Use PostgreSQL with the btree_gist extension installed by a migration owner. Install schema.sql into a dedicated schema using a trusted search path. The login used by the application server must be a distinct, non-owner role with NOBYPASSRLS. Apply the scoped grants with `psql -X -v ON_ERROR_STOP=1 -v hms_schema=hms -v runtime_role=hms_server -f server/sql/runtime-grants.sql`, using the actual schema and server role. The server is responsible for establishing the authenticated actor and branch before it sets transaction-local SQL context. These settings are routing and policy context, not a substitute for authentication.

Run the schema checks against a disposable database as a test administrator capable of creating a test role and schema. The script creates uniquely named objects, checks policies under the non-owner role, and rolls back the test schema and role. It uses synthetic data.

```sh
psql -X -v ON_ERROR_STOP=1 -d hms_test -f test/postgresql/schema-integration.sql
```

The checks cover branch and tenant isolation, a cross-branch appointment conflict, medical change audit entries, denied audit updates, partial payment, refund limits, and overpayment limits.

## Legacy records

The relational tables include fields for older clinical records with missing appointment links. The Java 21 importer is available as `hms.postgres.LegacyImport`. Build with Maven and run the class with the application's runtime dependencies on its classpath. Give it the source directory, target clinic UUID, branch UUID and schema name in that order. Set `HMS_MIGRATION_JDBC_URL`, `HMS_MIGRATION_DB_USER` and `HMS_MIGRATION_DB_PASSWORD` for a dedicated migration connection. Provision the destination clinic and branch first, including the branch's IANA time zone and clinic's three-letter currency.

The importer reads the text files without modifying them. It preserves clinical links, archives the original non-identity lines, and represents previously paid balances as historical settlements. Each branch import commits as a unit. Repeating an identical import is a no-op. A changed source, invalid link or ambiguous legacy local time requires review before import can complete. Import and reconcile a copy before replacing the legacy source of record.

The test workflow runs both existing desktop integration suites and a PostgreSQL import fixture in a separate generated schema that the test drops. It uses synthetic data.

## JDBC operations

The service code under `server/src/main/java` uses a HikariCP connection pool. It verifies active account and branch membership when opening a transaction. Use `SchedulingRepository` for valid shift bookings, `ClinicalRepository` for audited record disclosure, and `BillingRepository` for ledger writes, installment schedules and per-cashier daily totals. Use `PostgresPool.authentication()` to verify legacy-compatible password hashes and resolve an actor with an active branch membership. Connect authenticated sessions over a rate-limited HTTPS service before exposing these operations outside the server process. `StaffAccessRepository` archives the operational staff memberships for the active branch. Clinical archival preserves the original records and creates audit events. The Swing launcher runs startup reads, login and registration in SwingWorker. Its business screens still use the local workflow.

## Encrypted server backup

Install age and PostgreSQL client tools compatible with both the backup source and recovery database versions. Configure a dedicated libpq service with read access for backups, using an appropriately protected password file or a managed credential. Run `hms.postgres.EncryptedPostgresBackup` with the libpq service name, the public X25519 age recipient, and a new output path ending in `.age`. The dump is piped directly to the encryption process. Keep the recovery identity separately from the archives.

For recovery, decrypt with age using the recovery identity into a restricted temporary directory on an encrypted volume. Proceed only after age reports success. Restore the recovered custom dump with `pg_restore --single-transaction --exit-on-error` into an empty isolated recovery database and verify it before replacing any deployment. PostgreSQL roles are provisioned separately.
