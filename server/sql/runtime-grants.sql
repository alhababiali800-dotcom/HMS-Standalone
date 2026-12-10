-- Run as the schema owner with psql -v hms_schema=... -v runtime_role=...
-- runtime_role is a dedicated, existing NOBYPASSRLS login that does not own the schema.
BEGIN;
SET LOCAL search_path TO :"hms_schema", pg_catalog;

GRANT USAGE ON SCHEMA :"hms_schema" TO :"runtime_role";
GRANT SELECT ON clinics, branches, users, branch_memberships, patient_profiles, doctor_profiles,
    shifts, service_types, appointments, assessments, prescriptions, service_requests, feedback,
    invoices, payment_transactions TO :"runtime_role";
GRANT SELECT (clinic_id, user_id, username, password_salt, password_hash, active)
    ON accounts TO :"runtime_role";

GRANT INSERT ON appointments, audit_logs, payment_transactions, installment_plans TO :"runtime_role";
GRANT UPDATE (deleted_at) ON appointments, assessments, prescriptions, service_requests, feedback,
    branch_memberships TO :"runtime_role";
-- PostgreSQL checks a column-level UPDATE privilege for SELECT FOR UPDATE.
GRANT UPDATE (id) ON invoices TO :"runtime_role";
GRANT USAGE ON SEQUENCE audit_logs_id_seq TO :"runtime_role";
COMMIT;
