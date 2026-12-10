-- Install into the selected application schema with a migration owner.
-- The connection used by the application is granted DML separately.
CREATE EXTENSION IF NOT EXISTS btree_gist WITH SCHEMA public;

CREATE TABLE clinics (
    id uuid PRIMARY KEY,
    slug text NOT NULL UNIQUE CHECK (slug ~ '^[a-z0-9][a-z0-9-]{0,62}$'),
    name text NOT NULL CHECK (btrim(name) <> ''),
    currency char(3) NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    created_at timestamptz NOT NULL DEFAULT now(),
    deleted_at timestamptz
);

CREATE TABLE branches (
    clinic_id uuid NOT NULL REFERENCES clinics(id),
    id uuid NOT NULL,
    name text NOT NULL,
    time_zone text NOT NULL,
    deleted_at timestamptz,
    PRIMARY KEY (clinic_id, id)
);

CREATE TABLE users (
    clinic_id uuid NOT NULL REFERENCES clinics(id),
    id text NOT NULL CHECK (id <> ''),
    display_name text NOT NULL,
    email text NOT NULL,
    phone text NOT NULL,
    global_role text CHECK (global_role = 'ADMIN'),
    deleted_at timestamptz,
    PRIMARY KEY (clinic_id, id)
);

CREATE TABLE branch_memberships (
    clinic_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    user_id text NOT NULL,
    role text NOT NULL CHECK (role IN ('ADMIN', 'MANAGER', 'DOCTOR', 'RECEPTIONIST', 'CASHIER', 'PATIENT')),
    deleted_at timestamptz,
    PRIMARY KEY (clinic_id, branch_id, user_id, role),
    FOREIGN KEY (clinic_id, branch_id) REFERENCES branches(clinic_id, id),
    FOREIGN KEY (clinic_id, user_id) REFERENCES users(clinic_id, id)
);

CREATE TABLE accounts (
    clinic_id uuid NOT NULL,
    user_id text NOT NULL,
    username text NOT NULL CHECK (btrim(username) <> ''),
    password_salt text NOT NULL,
    password_hash text NOT NULL,
    active boolean NOT NULL DEFAULT true,
    PRIMARY KEY (clinic_id, user_id),
    FOREIGN KEY (clinic_id, user_id) REFERENCES users(clinic_id, id)
);
CREATE UNIQUE INDEX accounts_username ON accounts (clinic_id, lower(username));

CREATE TABLE patient_profiles (
    clinic_id uuid NOT NULL,
    id text NOT NULL,
    birth_date date NOT NULL,
    medical_record_number text NOT NULL,
    deleted_at timestamptz,
    PRIMARY KEY (clinic_id, id),
    FOREIGN KEY (clinic_id, id) REFERENCES users(clinic_id, id)
);
CREATE UNIQUE INDEX patient_active_record_number
    ON patient_profiles (clinic_id, lower(medical_record_number)) WHERE deleted_at IS NULL;

CREATE TABLE doctor_profiles (
    clinic_id uuid NOT NULL,
    id text NOT NULL,
    specialization text NOT NULL,
    license_number text NOT NULL,
    default_slot_minutes smallint NOT NULL DEFAULT 30 CHECK (default_slot_minutes BETWEEN 5 AND 240),
    deleted_at timestamptz,
    PRIMARY KEY (clinic_id, id),
    FOREIGN KEY (clinic_id, id) REFERENCES users(clinic_id, id)
);

CREATE TABLE departments (
    clinic_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    id text NOT NULL,
    name text NOT NULL,
    specialty text NOT NULL,
    manager_id text NOT NULL,
    deleted_at timestamptz,
    PRIMARY KEY (clinic_id, branch_id, id),
    FOREIGN KEY (clinic_id, branch_id) REFERENCES branches(clinic_id, id),
    FOREIGN KEY (clinic_id, manager_id) REFERENCES users(clinic_id, id)
);

CREATE TABLE doctor_assignments (
    clinic_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    id text NOT NULL,
    doctor_id text NOT NULL,
    manager_id text NOT NULL,
    department_id text NOT NULL,
    deleted_at timestamptz,
    PRIMARY KEY (clinic_id, branch_id, id),
    FOREIGN KEY (clinic_id, doctor_id) REFERENCES doctor_profiles(clinic_id, id),
    FOREIGN KEY (clinic_id, manager_id) REFERENCES users(clinic_id, id),
    FOREIGN KEY (clinic_id, branch_id, department_id) REFERENCES departments(clinic_id, branch_id, id)
);

CREATE TABLE assets (
    clinic_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    id text NOT NULL,
    name text NOT NULL,
    asset_type text NOT NULL,
    department_id text NOT NULL,
    status text NOT NULL,
    deleted_at timestamptz,
    PRIMARY KEY (clinic_id, branch_id, id),
    FOREIGN KEY (clinic_id, branch_id, department_id) REFERENCES departments(clinic_id, branch_id, id)
);

CREATE TABLE shifts (
    clinic_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    id text NOT NULL,
    doctor_id text NOT NULL,
    department_id text NOT NULL,
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL CHECK (ends_at > starts_at),
    deleted_at timestamptz,
    PRIMARY KEY (clinic_id, branch_id, id),
    FOREIGN KEY (clinic_id, doctor_id) REFERENCES doctor_profiles(clinic_id, id),
    FOREIGN KEY (clinic_id, branch_id, department_id) REFERENCES departments(clinic_id, branch_id, id),
    EXCLUDE USING gist (clinic_id WITH =, doctor_id WITH =, tstzrange(starts_at, ends_at, '[)') WITH &&)
        WHERE (deleted_at IS NULL)
);

CREATE TABLE service_types (
    clinic_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    id text NOT NULL,
    name text NOT NULL,
    duration_minutes smallint NOT NULL CHECK (duration_minutes BETWEEN 5 AND 240),
    deleted_at timestamptz,
    PRIMARY KEY (clinic_id, branch_id, id),
    FOREIGN KEY (clinic_id, branch_id) REFERENCES branches(clinic_id, id)
);

CREATE TABLE appointments (
    clinic_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    id text NOT NULL,
    patient_id text NOT NULL,
    doctor_id text NOT NULL,
    service_type_id text,
    starts_at timestamptz NOT NULL,
    duration_minutes smallint NOT NULL CHECK (duration_minutes BETWEEN 5 AND 240),
    ends_at timestamptz NOT NULL,
    status text NOT NULL CHECK (status IN ('Booked', 'Completed', 'Cancelled')),
    deleted_at timestamptz,
    PRIMARY KEY (clinic_id, branch_id, id),
    UNIQUE (clinic_id, branch_id, id, patient_id, doctor_id),
    CHECK (extract(epoch from ends_at - starts_at) = duration_minutes * 60),
    FOREIGN KEY (clinic_id, branch_id) REFERENCES branches(clinic_id, id),
    FOREIGN KEY (clinic_id, patient_id) REFERENCES patient_profiles(clinic_id, id),
    FOREIGN KEY (clinic_id, doctor_id) REFERENCES doctor_profiles(clinic_id, id),
    FOREIGN KEY (clinic_id, branch_id, service_type_id) REFERENCES service_types(clinic_id, branch_id, id),
    EXCLUDE USING gist (clinic_id WITH =, doctor_id WITH =, tstzrange(starts_at, ends_at, '[)') WITH &&)
        WHERE (status = 'Booked' AND deleted_at IS NULL),
    EXCLUDE USING gist (clinic_id WITH =, patient_id WITH =, tstzrange(starts_at, ends_at, '[)') WITH &&)
        WHERE (status = 'Booked' AND deleted_at IS NULL)
);
CREATE INDEX appointments_daily_lookup ON appointments (clinic_id, branch_id, starts_at);

CREATE TABLE assessment_types (
    clinic_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    id text NOT NULL,
    name text NOT NULL,
    metric text NOT NULL,
    unit text NOT NULL,
    low_limit numeric NOT NULL,
    high_limit numeric NOT NULL CHECK (high_limit > low_limit),
    base_fee numeric(18, 2) NOT NULL CHECK (base_fee >= 0),
    deleted_at timestamptz,
    PRIMARY KEY (clinic_id, branch_id, id),
    FOREIGN KEY (clinic_id, branch_id) REFERENCES branches(clinic_id, id)
);

CREATE TABLE assessments (
    clinic_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    id text NOT NULL,
    patient_id text NOT NULL,
    doctor_id text NOT NULL,
    appointment_id text,
    assessment_type_id text NOT NULL,
    recorded_on date NOT NULL,
    result numeric NOT NULL,
    notes text NOT NULL DEFAULT '',
    grade text NOT NULL,
    charge numeric(18, 2) NOT NULL CHECK (charge >= 0),
    deleted_at timestamptz,
    PRIMARY KEY (clinic_id, branch_id, id),
    FOREIGN KEY (clinic_id, patient_id) REFERENCES patient_profiles(clinic_id, id),
    FOREIGN KEY (clinic_id, doctor_id) REFERENCES doctor_profiles(clinic_id, id),
    FOREIGN KEY (clinic_id, branch_id, assessment_type_id) REFERENCES assessment_types(clinic_id, branch_id, id),
    FOREIGN KEY (clinic_id, branch_id, appointment_id, patient_id, doctor_id)
        REFERENCES appointments(clinic_id, branch_id, id, patient_id, doctor_id)
);

CREATE TABLE prescriptions (
    clinic_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    id text NOT NULL,
    patient_id text NOT NULL,
    doctor_id text NOT NULL,
    appointment_id text,
    issued_on date NOT NULL,
    medication text NOT NULL,
    dosage text NOT NULL,
    instructions text NOT NULL,
    deleted_at timestamptz,
    PRIMARY KEY (clinic_id, branch_id, id),
    FOREIGN KEY (clinic_id, branch_id) REFERENCES branches(clinic_id, id),
    FOREIGN KEY (clinic_id, patient_id) REFERENCES patient_profiles(clinic_id, id),
    FOREIGN KEY (clinic_id, doctor_id) REFERENCES doctor_profiles(clinic_id, id),
    FOREIGN KEY (clinic_id, branch_id, appointment_id, patient_id, doctor_id)
        REFERENCES appointments(clinic_id, branch_id, id, patient_id, doctor_id)
);

CREATE TABLE service_requests (
    clinic_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    id text NOT NULL,
    patient_id text NOT NULL,
    doctor_id text NOT NULL,
    appointment_id text,
    requested_on date NOT NULL,
    request_type text NOT NULL,
    description text NOT NULL,
    status text NOT NULL,
    deleted_at timestamptz,
    PRIMARY KEY (clinic_id, branch_id, id),
    FOREIGN KEY (clinic_id, branch_id) REFERENCES branches(clinic_id, id),
    FOREIGN KEY (clinic_id, patient_id) REFERENCES patient_profiles(clinic_id, id),
    FOREIGN KEY (clinic_id, doctor_id) REFERENCES doctor_profiles(clinic_id, id),
    FOREIGN KEY (clinic_id, branch_id, appointment_id, patient_id, doctor_id)
        REFERENCES appointments(clinic_id, branch_id, id, patient_id, doctor_id)
);

CREATE TABLE feedback (
    clinic_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    id text NOT NULL,
    patient_id text NOT NULL,
    doctor_id text NOT NULL,
    appointment_id text,
    recorded_on date NOT NULL,
    rating smallint NOT NULL CHECK (rating BETWEEN 1 AND 5),
    comment text NOT NULL,
    deleted_at timestamptz,
    PRIMARY KEY (clinic_id, branch_id, id),
    FOREIGN KEY (clinic_id, branch_id) REFERENCES branches(clinic_id, id),
    FOREIGN KEY (clinic_id, patient_id) REFERENCES patient_profiles(clinic_id, id),
    FOREIGN KEY (clinic_id, doctor_id) REFERENCES doctor_profiles(clinic_id, id),
    FOREIGN KEY (clinic_id, branch_id, appointment_id, patient_id, doctor_id)
        REFERENCES appointments(clinic_id, branch_id, id, patient_id, doctor_id)
);
CREATE UNIQUE INDEX one_feedback_per_visit ON feedback (clinic_id, branch_id, appointment_id) WHERE deleted_at IS NULL;

CREATE TABLE insurance_networks (
    clinic_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    id text NOT NULL,
    name text NOT NULL,
    discount_percent numeric(7, 4) NOT NULL CHECK (discount_percent BETWEEN 0 AND 100),
    deleted_at timestamptz,
    PRIMARY KEY (clinic_id, branch_id, id),
    FOREIGN KEY (clinic_id, branch_id) REFERENCES branches(clinic_id, id)
);

CREATE TABLE consultation_rates (
    clinic_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    department_id text NOT NULL,
    base_rate numeric(18, 2) NOT NULL CHECK (base_rate >= 0),
    deleted_at timestamptz,
    PRIMARY KEY (clinic_id, branch_id, department_id),
    FOREIGN KEY (clinic_id, branch_id, department_id) REFERENCES departments(clinic_id, branch_id, id)
);

CREATE TABLE invoices (
    clinic_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    id text NOT NULL,
    patient_id text NOT NULL,
    doctor_id text NOT NULL,
    issued_on date NOT NULL,
    description text NOT NULL,
    gross numeric(18, 2) NOT NULL CHECK (gross >= 0),
    insurance_id text,
    insurance_label text NOT NULL,
    discount numeric(18, 2) NOT NULL CHECK (discount >= 0 AND discount <= gross),
    currency char(3) NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    voided_at timestamptz,
    deleted_at timestamptz,
    PRIMARY KEY (clinic_id, branch_id, id),
    FOREIGN KEY (clinic_id, branch_id) REFERENCES branches(clinic_id, id),
    FOREIGN KEY (clinic_id, patient_id) REFERENCES patient_profiles(clinic_id, id),
    FOREIGN KEY (clinic_id, doctor_id) REFERENCES doctor_profiles(clinic_id, id),
    FOREIGN KEY (clinic_id, branch_id, insurance_id) REFERENCES insurance_networks(clinic_id, branch_id, id)
);

CREATE TABLE installment_plans (
    clinic_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    invoice_id text NOT NULL,
    sequence smallint NOT NULL CHECK (sequence > 0),
    due_on date NOT NULL,
    amount numeric(18, 2) NOT NULL CHECK (amount > 0),
    deleted_at timestamptz,
    PRIMARY KEY (clinic_id, branch_id, invoice_id, sequence),
    FOREIGN KEY (clinic_id, branch_id, invoice_id) REFERENCES invoices(clinic_id, branch_id, id)
);

CREATE TABLE payment_transactions (
    clinic_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    id uuid NOT NULL,
    invoice_id text NOT NULL,
    recorded_by text,
    kind text NOT NULL CHECK (kind IN ('PAYMENT', 'REFUND', 'LEGACY_SETTLEMENT')),
    method text NOT NULL CHECK (method IN ('CASH', 'CARD', 'INSURANCE', 'BANK_TRANSFER', 'LEGACY')),
    amount numeric(18, 2) NOT NULL CHECK (amount > 0),
    related_payment_id uuid,
    reference text,
    idempotency_key uuid NOT NULL,
    recorded_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (clinic_id, branch_id, id),
    UNIQUE (clinic_id, branch_id, idempotency_key),
    UNIQUE (clinic_id, branch_id, id, invoice_id),
    CHECK ((kind = 'REFUND') = (related_payment_id IS NOT NULL)),
    CHECK ((kind = 'LEGACY_SETTLEMENT') = (method = 'LEGACY')),
    CHECK (kind = 'LEGACY_SETTLEMENT' OR recorded_by IS NOT NULL),
    FOREIGN KEY (clinic_id, branch_id, invoice_id) REFERENCES invoices(clinic_id, branch_id, id),
    FOREIGN KEY (clinic_id, recorded_by) REFERENCES users(clinic_id, id),
    FOREIGN KEY (clinic_id, branch_id, related_payment_id, invoice_id)
        REFERENCES payment_transactions(clinic_id, branch_id, id, invoice_id)
);
CREATE INDEX payment_transactions_reconciliation ON payment_transactions (clinic_id, branch_id, recorded_at, recorded_by);

CREATE TABLE cashier_reconciliations (
    clinic_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    cashier_id text NOT NULL,
    business_date date NOT NULL,
    currency char(3) NOT NULL,
    expected_cash numeric(18, 2) NOT NULL,
    counted_cash numeric(18, 2) NOT NULL CHECK (counted_cash >= 0),
    closed_by text NOT NULL,
    closed_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (clinic_id, branch_id, cashier_id, business_date),
    FOREIGN KEY (clinic_id, branch_id) REFERENCES branches(clinic_id, id),
    FOREIGN KEY (clinic_id, cashier_id) REFERENCES users(clinic_id, id),
    FOREIGN KEY (clinic_id, closed_by) REFERENCES users(clinic_id, id)
);

CREATE TABLE audit_logs (
    clinic_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    id bigint GENERATED ALWAYS AS IDENTITY,
    actor_id text NOT NULL,
    action text NOT NULL CHECK (action IN ('VIEW', 'CREATE', 'UPDATE', 'SOFT_DELETE')),
    entity_type text NOT NULL,
    entity_id text NOT NULL,
    patient_id text,
    request_id uuid NOT NULL,
    recorded_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (clinic_id, branch_id, id),
    FOREIGN KEY (clinic_id, branch_id) REFERENCES branches(clinic_id, id),
    FOREIGN KEY (clinic_id, actor_id) REFERENCES users(clinic_id, id),
    FOREIGN KEY (clinic_id, patient_id) REFERENCES patient_profiles(clinic_id, id)
);

CREATE TABLE legacy_imports (
    clinic_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    source_fingerprint text NOT NULL,
    imported_at timestamptz NOT NULL DEFAULT now(),
    record_counts jsonb NOT NULL,
    PRIMARY KEY (clinic_id, branch_id),
    FOREIGN KEY (clinic_id, branch_id) REFERENCES branches(clinic_id, id)
);
CREATE TABLE legacy_archive (
    clinic_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    file_name text NOT NULL,
    source_row bigint NOT NULL,
    raw_record text NOT NULL,
    reason text NOT NULL,
    PRIMARY KEY (clinic_id, branch_id, file_name, source_row),
    FOREIGN KEY (clinic_id, branch_id) REFERENCES branches(clinic_id, id)
);

CREATE FUNCTION reject_append_only_change() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Changes to append-only records are forbidden' USING ERRCODE = '42501';
END;
$$;
CREATE TRIGGER audit_immutable BEFORE UPDATE OR DELETE OR TRUNCATE ON audit_logs
    FOR EACH STATEMENT EXECUTE FUNCTION reject_append_only_change();
CREATE TRIGGER ledger_immutable BEFORE UPDATE OR DELETE OR TRUNCATE ON payment_transactions
    FOR EACH STATEMENT EXECUTE FUNCTION reject_append_only_change();

-- RLS consumes transaction-local context set by the trusted application server.
-- Provision a distinct non-owner, NOBYPASSRLS database login for that server.
CREATE FUNCTION hms_clinic_id() RETURNS uuid
LANGUAGE sql STABLE AS $$ SELECT nullif(current_setting('hms.clinic_id', true), '')::uuid $$;
CREATE FUNCTION hms_branch_id() RETURNS uuid
LANGUAGE sql STABLE AS $$ SELECT nullif(current_setting('hms.branch_id', true), '')::uuid $$;
CREATE FUNCTION hms_actor_id() RETURNS text
LANGUAGE sql STABLE AS $$ SELECT nullif(current_setting('hms.actor_id', true), '') $$;
CREATE FUNCTION hms_role() RETURNS text
LANGUAGE sql STABLE AS $$ SELECT current_setting('hms.role', true) $$;
CREATE FUNCTION hms_scope(clinic uuid, branch uuid) RETURNS boolean
LANGUAGE sql STABLE SET search_path FROM CURRENT AS $$
    SELECT clinic = hms_clinic_id() AND branch = hms_branch_id()
$$;

DO $policies$
DECLARE item record;
BEGIN
    FOR item IN SELECT * FROM (VALUES
        ('departments', 'ARRAY[''ADMIN'',''MANAGER'',''DOCTOR'',''RECEPTIONIST'']', 'ARRAY[''ADMIN'',''MANAGER'']', 'true', 'true'),
        ('doctor_assignments', 'ARRAY[''ADMIN'',''MANAGER'',''DOCTOR'',''RECEPTIONIST'']', 'ARRAY[''ADMIN'',''MANAGER'']', 'true', 'true'),
        ('assets', 'ARRAY[''ADMIN'',''MANAGER'']', 'ARRAY[''ADMIN'',''MANAGER'']', 'true', 'true'),
        ('shifts', 'ARRAY[''ADMIN'',''MANAGER'',''DOCTOR'',''RECEPTIONIST'',''PATIENT'']', 'ARRAY[''ADMIN'',''MANAGER'']', 'true', 'true'),
        ('service_types', 'ARRAY[''ADMIN'',''MANAGER'',''DOCTOR'',''RECEPTIONIST'',''PATIENT'']', 'ARRAY[''ADMIN'',''MANAGER'']', 'true', 'true'),
        ('appointments', 'ARRAY[''ADMIN'',''MANAGER'',''DOCTOR'',''RECEPTIONIST'',''PATIENT'']', 'ARRAY[''ADMIN'',''DOCTOR'',''RECEPTIONIST'',''PATIENT'']',
            '(hms_role() <> ''DOCTOR'' OR doctor_id = hms_actor_id()) AND (hms_role() <> ''PATIENT'' OR patient_id = hms_actor_id())',
            '(hms_role() <> ''DOCTOR'' OR doctor_id = hms_actor_id()) AND (hms_role() <> ''PATIENT'' OR patient_id = hms_actor_id())'),
        ('assessment_types', 'ARRAY[''ADMIN'',''DOCTOR'']', 'ARRAY[''ADMIN'']', 'true', 'true'),
        ('assessments', 'ARRAY[''ADMIN'',''DOCTOR'',''PATIENT'']', 'ARRAY[''DOCTOR'']',
            '(hms_role() <> ''DOCTOR'' OR doctor_id = hms_actor_id()) AND (hms_role() <> ''PATIENT'' OR patient_id = hms_actor_id())',
            'doctor_id = hms_actor_id()'),
        ('prescriptions', 'ARRAY[''ADMIN'',''DOCTOR'',''PATIENT'']', 'ARRAY[''DOCTOR'']',
            '(hms_role() <> ''DOCTOR'' OR doctor_id = hms_actor_id()) AND (hms_role() <> ''PATIENT'' OR patient_id = hms_actor_id())',
            'doctor_id = hms_actor_id()'),
        ('service_requests', 'ARRAY[''ADMIN'',''DOCTOR'',''PATIENT'']', 'ARRAY[''ADMIN'',''DOCTOR'']',
            '(hms_role() <> ''DOCTOR'' OR doctor_id = hms_actor_id()) AND (hms_role() <> ''PATIENT'' OR patient_id = hms_actor_id())',
            '(hms_role() <> ''DOCTOR'' OR doctor_id = hms_actor_id())'),
        ('feedback', 'ARRAY[''ADMIN'',''PATIENT'']', 'ARRAY[''PATIENT'']', '(hms_role() <> ''PATIENT'' OR patient_id = hms_actor_id())', 'patient_id = hms_actor_id()'),
        ('insurance_networks', 'ARRAY[''ADMIN'',''CASHIER'']', 'ARRAY[''ADMIN'']', 'true', 'true'),
        ('consultation_rates', 'ARRAY[''ADMIN'',''CASHIER'']', 'ARRAY[''ADMIN'']', 'true', 'true'),
        ('invoices', 'ARRAY[''ADMIN'',''CASHIER'',''PATIENT'']', 'ARRAY[''ADMIN'',''CASHIER'']', '(hms_role() <> ''PATIENT'' OR patient_id = hms_actor_id())', 'true'),
        ('installment_plans', 'ARRAY[''ADMIN'',''CASHIER'']', 'ARRAY[''ADMIN'',''CASHIER'']', 'true', 'true'),
        ('payment_transactions', 'ARRAY[''ADMIN'',''CASHIER'']', 'ARRAY[''ADMIN'',''CASHIER'']', 'true', 'recorded_by = hms_actor_id()'),
        ('cashier_reconciliations', 'ARRAY[''ADMIN'',''CASHIER'']', 'ARRAY[''ADMIN'',''CASHIER'']',
            '(hms_role() <> ''CASHIER'' OR cashier_id = hms_actor_id())',
            'closed_by = hms_actor_id() AND (hms_role() <> ''CASHIER'' OR cashier_id = hms_actor_id())'),
        ('audit_logs', 'ARRAY[''ADMIN'']', 'ARRAY[''ADMIN'',''MANAGER'',''DOCTOR'',''RECEPTIONIST'',''CASHIER'',''PATIENT'']', 'true', 'actor_id = hms_actor_id()'),
        ('legacy_imports', 'ARRAY[''ADMIN'']', 'ARRAY[]::text[]', 'true', 'false'),
        ('legacy_archive', 'ARRAY[]::text[]', 'ARRAY[]::text[]', 'false', 'false')
    ) AS p(table_name, read_roles, write_roles, read_check, write_check)
    LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', item.table_name);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', item.table_name);
        EXECUTE format('CREATE POLICY hms_read ON %I FOR SELECT USING (hms_scope(clinic_id, branch_id) AND hms_role() = ANY(%s) AND (%s))',
            item.table_name, item.read_roles, item.read_check);
        EXECUTE format('CREATE POLICY hms_insert ON %I FOR INSERT WITH CHECK (hms_scope(clinic_id, branch_id) AND hms_role() = ANY(%s) AND (%s))',
            item.table_name, item.write_roles, item.write_check);
        IF item.table_name NOT IN ('payment_transactions', 'audit_logs', 'legacy_imports', 'legacy_archive') THEN
            EXECUTE format('CREATE POLICY hms_update ON %I FOR UPDATE USING (hms_scope(clinic_id, branch_id) AND hms_role() = ANY(%s) AND (%s)) WITH CHECK (hms_scope(clinic_id, branch_id) AND hms_role() = ANY(%s) AND (%s))',
                item.table_name, item.write_roles, item.write_check, item.write_roles, item.write_check);
        END IF;
    END LOOP;
END;
$policies$;

-- A different database role owns the objects. The application role cannot
-- administer the schema or bypass the policies below.
CREATE FUNCTION hms_is_migration_owner() RETURNS boolean
LANGUAGE sql STABLE SET search_path FROM CURRENT AS $$
    SELECT current_user = pg_get_userbyid(relowner)
    FROM pg_class WHERE oid = 'clinics'::regclass
$$;

ALTER TABLE clinics ENABLE ROW LEVEL SECURITY;
ALTER TABLE clinics FORCE ROW LEVEL SECURITY;
CREATE POLICY hms_login_clinic ON clinics FOR SELECT USING (
    deleted_at IS NULL AND (
        id = hms_clinic_id() OR
        (hms_role() = 'LOGIN' AND slug = current_setting('hms.login_clinic', true))
    )
);

ALTER TABLE branches ENABLE ROW LEVEL SECURITY;
ALTER TABLE branches FORCE ROW LEVEL SECURITY;
CREATE POLICY hms_read ON branches FOR SELECT USING (
    clinic_id = hms_clinic_id() AND deleted_at IS NULL
    AND (id = hms_branch_id() OR hms_role() = 'LOGIN')
);

ALTER TABLE branch_memberships ENABLE ROW LEVEL SECURITY;
ALTER TABLE branch_memberships FORCE ROW LEVEL SECURITY;
CREATE POLICY hms_read ON branch_memberships FOR SELECT USING (
    clinic_id = hms_clinic_id() AND (
        (hms_role() = 'LOGIN' AND user_id = hms_actor_id() AND deleted_at IS NULL)
        OR (branch_id = hms_branch_id() AND hms_role() IN ('ADMIN', 'MANAGER', 'DOCTOR', 'RECEPTIONIST', 'CASHIER', 'PATIENT'))
    )
);
CREATE POLICY hms_insert ON branch_memberships FOR INSERT WITH CHECK (
    hms_scope(clinic_id, branch_id) AND hms_role() = 'ADMIN'
);
CREATE POLICY hms_update ON branch_memberships FOR UPDATE USING (
    hms_scope(clinic_id, branch_id) AND hms_role() = 'ADMIN'
) WITH CHECK (hms_scope(clinic_id, branch_id) AND hms_role() = 'ADMIN');

ALTER TABLE users ENABLE ROW LEVEL SECURITY;
ALTER TABLE users FORCE ROW LEVEL SECURITY;
CREATE POLICY hms_read ON users FOR SELECT USING (
    clinic_id = hms_clinic_id() AND (
        (hms_role() = 'LOGIN' AND id = hms_actor_id() AND deleted_at IS NULL)
        OR (hms_role() <> 'LOGIN' AND (id = hms_actor_id() OR EXISTS (
            SELECT 1 FROM branch_memberships m WHERE m.clinic_id = users.clinic_id
                AND m.branch_id = hms_branch_id() AND m.user_id = users.id
                AND (hms_role() <> 'PATIENT' OR m.role = 'DOCTOR')
        )))
    )
);
CREATE POLICY hms_insert ON users FOR INSERT WITH CHECK (clinic_id = hms_clinic_id() AND hms_role() = 'ADMIN');
CREATE POLICY hms_update ON users FOR UPDATE USING (clinic_id = hms_clinic_id() AND hms_role() = 'ADMIN')
    WITH CHECK (clinic_id = hms_clinic_id() AND hms_role() = 'ADMIN');

ALTER TABLE accounts ENABLE ROW LEVEL SECURITY;
ALTER TABLE accounts FORCE ROW LEVEL SECURITY;
CREATE POLICY hms_read ON accounts FOR SELECT USING (
    clinic_id = hms_clinic_id() AND (
        (hms_role() = 'LOGIN' AND lower(username) = current_setting('hms.login_username', true))
        OR (hms_role() <> 'LOGIN' AND user_id = hms_actor_id())
        OR (hms_role() = 'ADMIN' AND EXISTS (SELECT 1 FROM users u WHERE u.clinic_id = accounts.clinic_id AND u.id = accounts.user_id))
    )
);
CREATE POLICY hms_insert ON accounts FOR INSERT WITH CHECK (
    clinic_id = hms_clinic_id() AND hms_role() = 'ADMIN'
    AND EXISTS (SELECT 1 FROM users u WHERE u.clinic_id = accounts.clinic_id AND u.id = accounts.user_id)
);
CREATE POLICY hms_update ON accounts FOR UPDATE USING (
    clinic_id = hms_clinic_id() AND hms_role() = 'ADMIN'
    AND EXISTS (SELECT 1 FROM users u WHERE u.clinic_id = accounts.clinic_id AND u.id = accounts.user_id)
) WITH CHECK (
    clinic_id = hms_clinic_id() AND hms_role() = 'ADMIN'
    AND EXISTS (SELECT 1 FROM users u WHERE u.clinic_id = accounts.clinic_id AND u.id = accounts.user_id)
);

ALTER TABLE patient_profiles ENABLE ROW LEVEL SECURITY;
ALTER TABLE patient_profiles FORCE ROW LEVEL SECURITY;
CREATE POLICY hms_read ON patient_profiles FOR SELECT USING (
    clinic_id = hms_clinic_id() AND (
        (hms_role() = 'PATIENT' AND id = hms_actor_id())
        OR (hms_role() IN ('ADMIN', 'RECEPTIONIST') AND EXISTS (
            SELECT 1 FROM branch_memberships m WHERE m.clinic_id = patient_profiles.clinic_id
                AND m.branch_id = hms_branch_id() AND m.user_id = patient_profiles.id AND m.role = 'PATIENT' AND m.deleted_at IS NULL
        ))
        OR (hms_role() = 'DOCTOR' AND EXISTS (
            SELECT 1 FROM appointments a WHERE a.clinic_id = patient_profiles.clinic_id AND a.branch_id = hms_branch_id()
                AND a.patient_id = patient_profiles.id AND a.doctor_id = hms_actor_id() AND a.deleted_at IS NULL
        ))
    )
);
CREATE POLICY hms_insert ON patient_profiles FOR INSERT WITH CHECK (
    clinic_id = hms_clinic_id() AND hms_role() = 'ADMIN'
);
CREATE POLICY hms_update ON patient_profiles FOR UPDATE USING (clinic_id = hms_clinic_id() AND hms_role() = 'ADMIN')
    WITH CHECK (clinic_id = hms_clinic_id() AND hms_role() = 'ADMIN');

ALTER TABLE doctor_profiles ENABLE ROW LEVEL SECURITY;
ALTER TABLE doctor_profiles FORCE ROW LEVEL SECURITY;
CREATE POLICY hms_read ON doctor_profiles FOR SELECT USING (
    clinic_id = hms_clinic_id() AND EXISTS (
        SELECT 1 FROM branch_memberships m WHERE m.clinic_id = doctor_profiles.clinic_id
            AND m.branch_id = hms_branch_id() AND m.user_id = doctor_profiles.id AND m.role = 'DOCTOR' AND m.deleted_at IS NULL
    )
);
CREATE POLICY hms_insert ON doctor_profiles FOR INSERT WITH CHECK (
    clinic_id = hms_clinic_id() AND hms_role() = 'ADMIN'
);
CREATE POLICY hms_update ON doctor_profiles FOR UPDATE USING (clinic_id = hms_clinic_id() AND hms_role() = 'ADMIN')
    WITH CHECK (clinic_id = hms_clinic_id() AND hms_role() = 'ADMIN');

DO $owner$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY[
        'clinics', 'branches', 'users', 'branch_memberships', 'accounts', 'patient_profiles', 'doctor_profiles',
        'departments', 'doctor_assignments', 'assets', 'shifts', 'service_types', 'appointments',
        'assessment_types', 'assessments', 'prescriptions', 'service_requests', 'feedback',
        'insurance_networks', 'consultation_rates', 'invoices', 'installment_plans',
        'payment_transactions', 'cashier_reconciliations', 'audit_logs', 'legacy_imports', 'legacy_archive'
    ]
    LOOP
        EXECUTE format('CREATE POLICY hms_migration ON %I USING (hms_is_migration_owner()) WITH CHECK (hms_is_migration_owner())', name);
    END LOOP;
END;
$owner$;

CREATE FUNCTION hms_audit_medical_change() RETURNS trigger
LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
DECLARE patient text;
DECLARE branch uuid;
DECLARE action_name text;
BEGIN
    IF hms_is_migration_owner() AND hms_actor_id() IS NULL THEN
        RETURN NEW;
    END IF;
    IF TG_TABLE_NAME = 'patient_profiles' THEN
        patient := NEW.id;
        branch := hms_branch_id();
    ELSE
        patient := NEW.patient_id;
        branch := NEW.branch_id;
    END IF;
    action_name := CASE WHEN TG_OP = 'INSERT' THEN 'CREATE'
        WHEN OLD.deleted_at IS NULL AND NEW.deleted_at IS NOT NULL THEN 'SOFT_DELETE' ELSE 'UPDATE' END;
    INSERT INTO audit_logs(clinic_id, branch_id, actor_id, action, entity_type, entity_id, patient_id, request_id)
    VALUES (NEW.clinic_id, branch, hms_actor_id(), action_name, TG_TABLE_NAME, NEW.id, patient,
        nullif(current_setting('hms.request_id', true), '')::uuid);
    RETURN NEW;
END;
$$;

CREATE TRIGGER audit_patients AFTER INSERT OR UPDATE ON patient_profiles
    FOR EACH ROW EXECUTE FUNCTION hms_audit_medical_change();
CREATE TRIGGER audit_appointments AFTER INSERT OR UPDATE ON appointments
    FOR EACH ROW EXECUTE FUNCTION hms_audit_medical_change();
CREATE TRIGGER audit_assessments AFTER INSERT OR UPDATE ON assessments
    FOR EACH ROW EXECUTE FUNCTION hms_audit_medical_change();
CREATE TRIGGER audit_prescriptions AFTER INSERT OR UPDATE ON prescriptions
    FOR EACH ROW EXECUTE FUNCTION hms_audit_medical_change();
CREATE TRIGGER audit_requests AFTER INSERT OR UPDATE ON service_requests
    FOR EACH ROW EXECUTE FUNCTION hms_audit_medical_change();
CREATE TRIGGER audit_feedback AFTER INSERT OR UPDATE ON feedback
    FOR EACH ROW EXECUTE FUNCTION hms_audit_medical_change();

CREATE FUNCTION hms_check_payment() RETURNS trigger
LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
DECLARE bill record;
DECLARE original record;
DECLARE settled numeric;
DECLARE refunded numeric;
BEGIN
    SELECT gross - discount AS total, voided_at, deleted_at INTO bill FROM invoices
    WHERE clinic_id = NEW.clinic_id AND branch_id = NEW.branch_id AND id = NEW.invoice_id FOR UPDATE;
    IF NOT FOUND OR bill.voided_at IS NOT NULL OR bill.deleted_at IS NOT NULL THEN
        RAISE EXCEPTION 'Invoice is unavailable' USING ERRCODE = '23514';
    END IF;

    IF NEW.kind = 'LEGACY_SETTLEMENT' AND NOT hms_is_migration_owner() THEN
        RAISE EXCEPTION 'Legacy settlements are restricted to the importer' USING ERRCODE = '42501';
    END IF;

    SELECT coalesce(sum(CASE WHEN kind = 'REFUND' THEN -amount ELSE amount END), 0) INTO settled
    FROM payment_transactions
    WHERE clinic_id = NEW.clinic_id AND branch_id = NEW.branch_id AND invoice_id = NEW.invoice_id;

    IF NEW.kind = 'REFUND' THEN
        SELECT amount, method, kind INTO original FROM payment_transactions
        WHERE clinic_id = NEW.clinic_id AND branch_id = NEW.branch_id AND id = NEW.related_payment_id AND invoice_id = NEW.invoice_id;
        IF NOT FOUND OR original.kind <> 'PAYMENT' OR original.method <> NEW.method THEN
            RAISE EXCEPTION 'Refund must refer to a payment of the same method' USING ERRCODE = '23514';
        END IF;
        SELECT coalesce(sum(amount), 0) INTO refunded FROM payment_transactions
        WHERE clinic_id = NEW.clinic_id AND branch_id = NEW.branch_id AND related_payment_id = NEW.related_payment_id;
        IF refunded + NEW.amount > original.amount OR NEW.amount > settled THEN
            RAISE EXCEPTION 'Refund exceeds the amount collected' USING ERRCODE = '23514';
        END IF;
    ELSIF settled + NEW.amount > bill.total THEN
        RAISE EXCEPTION 'Payment exceeds the invoice balance' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER enforce_payment_balance BEFORE INSERT ON payment_transactions
    FOR EACH ROW EXECUTE FUNCTION hms_check_payment();
