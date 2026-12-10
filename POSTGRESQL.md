# HMS PostgreSQL migration

This branch contains the relational schema and a persistence interface for the existing Java services. The existing Swing launcher still starts the desktop workflow with its local repository. Live use of the PostgreSQL path requires the authenticated service and Swing client integration.

## Schema and validation

Use PostgreSQL with the btree_gist extension installed by a migration owner. Install schema.sql into a dedicated schema using a trusted search path. The login used by the application server must be a distinct, non-owner role with NOBYPASSRLS and only the required table, sequence, and function grants. The server is responsible for establishing the authenticated actor and branch before it sets transaction-local SQL context. These settings are routing and policy context, not a substitute for authentication.

Run the schema checks against a disposable database as a test administrator capable of creating a test role and schema. The script creates uniquely named objects, checks policies under the non-owner role, and rolls back the test schema and role. It uses synthetic data.

```sh
psql -X -v ON_ERROR_STOP=1 -d hms_test -f test/postgresql/schema-integration.sql
```

The checks cover branch and tenant isolation, a cross-branch appointment conflict, medical change audit entries, denied audit updates, partial payment, refund limits, and overpayment limits.

## Legacy records

The relational tables include fields for older clinical records with missing appointment links. The migration tracking and archive tables are reserved for the importer. Import and reconcile a copy before replacing the legacy source of record. No real clinic data is bundled here.
