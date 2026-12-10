\set ON_ERROR_STOP on
BEGIN;
SELECT format('hms_it_%s',pg_backend_pid()) AS test_schema,
       format('hms_role_it_%s',pg_backend_pid()) AS test_role \gset
SELECT format('CREATE SCHEMA %I', :'test_schema') \gexec
SELECT format('CREATE ROLE %I NOLOGIN NOBYPASSRLS', :'test_role') \gexec
SELECT format('SET LOCAL search_path TO %I, public', :'test_schema') \gexec
\ir ../../schema.sql

INSERT INTO clinics(id,slug,name,currency) VALUES
 ('10000000-0000-0000-0000-000000000001','test-first','Test Clinic One','MYR'),
 ('10000000-0000-0000-0000-000000000002','test-second','Test Clinic Two','MYR');
INSERT INTO branches(clinic_id,id,name,time_zone) VALUES
 ('10000000-0000-0000-0000-000000000001','20000000-0000-0000-0000-000000000001','Branch One','Asia/Kuala_Lumpur'),
 ('10000000-0000-0000-0000-000000000001','20000000-0000-0000-0000-000000000002','Branch Two','Asia/Kuala_Lumpur'),
 ('10000000-0000-0000-0000-000000000002','20000000-0000-0000-0000-000000000003','Branch Three','Asia/Kuala_Lumpur');
INSERT INTO users(clinic_id,id,display_name,email,phone) VALUES
 ('10000000-0000-0000-0000-000000000001','ADMIN','Test Admin','admin@example.test','0123456789'),
 ('10000000-0000-0000-0000-000000000001','DOCTOR','Test Doctor','doctor@example.test','0123456789'),
 ('10000000-0000-0000-0000-000000000001','PATIENT','Test Patient','patient@example.test','0123456789'),
 ('10000000-0000-0000-0000-000000000002','PATIENT','Other Tenant','other@example.test','0123456789');
INSERT INTO patient_profiles(clinic_id,id,birth_date,medical_record_number) VALUES
 ('10000000-0000-0000-0000-000000000001','PATIENT','2000-01-01','MRN-1'),
 ('10000000-0000-0000-0000-000000000002','PATIENT','2000-01-01','MRN-1');
INSERT INTO doctor_profiles(clinic_id,id,specialization,license_number,default_slot_minutes)
 VALUES ('10000000-0000-0000-0000-000000000001','DOCTOR','Family medicine','L-1',20);
INSERT INTO branch_memberships(clinic_id,branch_id,user_id,role) VALUES
 ('10000000-0000-0000-0000-000000000001','20000000-0000-0000-0000-000000000001','ADMIN','ADMIN'),
 ('10000000-0000-0000-0000-000000000001','20000000-0000-0000-0000-000000000001','DOCTOR','DOCTOR'),
 ('10000000-0000-0000-0000-000000000001','20000000-0000-0000-0000-000000000001','PATIENT','PATIENT');
INSERT INTO invoices(clinic_id,branch_id,id,patient_id,doctor_id,issued_on,description,gross,insurance_label,discount,currency)
 VALUES ('10000000-0000-0000-0000-000000000001','20000000-0000-0000-0000-000000000001',
         'INV-1','PATIENT','DOCTOR',current_date,'Consultation',100,'None',0,'MYR'),
        ('10000000-0000-0000-0000-000000000001','20000000-0000-0000-0000-000000000002',
         'INV-2','PATIENT','DOCTOR',current_date,'Other branch',100,'None',0,'MYR');
INSERT INTO appointments(clinic_id,branch_id,id,patient_id,doctor_id,starts_at,duration_minutes,ends_at,status)
 VALUES ('10000000-0000-0000-0000-000000000001','20000000-0000-0000-0000-000000000002','OTHER',
         'PATIENT','DOCTOR',now()+interval '7 days',20,now()+interval '7 days 20 minutes','Booked');

SELECT format('GRANT USAGE ON SCHEMA %I TO %I', :'test_schema', :'test_role') \gexec
SELECT format('GRANT SELECT,INSERT,UPDATE ON ALL TABLES IN SCHEMA %I TO %I', :'test_schema', :'test_role') \gexec
SELECT format('GRANT USAGE ON ALL SEQUENCES IN SCHEMA %I TO %I', :'test_schema', :'test_role') \gexec
SELECT format('SET LOCAL ROLE %I', :'test_role') \gexec
SELECT set_config('hms.clinic_id','10000000-0000-0000-0000-000000000001',true),
       set_config('hms.branch_id','20000000-0000-0000-0000-000000000001',true),
       set_config('hms.actor_id','ADMIN',true),
       set_config('hms.role','ADMIN',true),
       set_config('hms.request_id','30000000-0000-0000-0000-000000000001',true);

DO $checks$
BEGIN
    IF (SELECT count(*) FROM invoices) <> 1 THEN
        RAISE EXCEPTION 'Runtime must see one branch invoice';
    END IF;
    IF (SELECT count(*) FROM patient_profiles) <> 1 THEN
        RAISE EXCEPTION 'Runtime must see one clinic patient';
    END IF;
    BEGIN
        INSERT INTO appointments(clinic_id,branch_id,id,patient_id,doctor_id,starts_at,duration_minutes,ends_at,status)
        VALUES(hms_clinic_id(),hms_branch_id(),'CONFLICT','PATIENT','DOCTOR',
               now()+interval '7 days 10 minutes',20,now()+interval '7 days 30 minutes','Booked');
        RAISE EXCEPTION 'Cross-branch double booking was accepted';
    EXCEPTION WHEN exclusion_violation THEN NULL;
    END;

    INSERT INTO appointments(clinic_id,branch_id,id,patient_id,doctor_id,starts_at,duration_minutes,ends_at,status)
    VALUES(hms_clinic_id(),hms_branch_id(),'VISIT','PATIENT','DOCTOR',
           now()+interval '8 days',45,now()+interval '8 days 45 minutes','Booked');
    UPDATE appointments SET deleted_at=now() WHERE id='VISIT';
    IF (SELECT count(*) FROM audit_logs WHERE entity_id='VISIT' AND action IN ('CREATE','SOFT_DELETE')) <> 2 THEN
        RAISE EXCEPTION 'Appointment audit entries were not recorded';
    END IF;
    BEGIN
        UPDATE audit_logs SET entity_id='changed' WHERE entity_id='VISIT';
        RAISE EXCEPTION 'Audit log could be modified';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;

    INSERT INTO payment_transactions(clinic_id,branch_id,id,invoice_id,recorded_by,kind,method,amount,idempotency_key)
    VALUES(hms_clinic_id(),hms_branch_id(),'40000000-0000-0000-0000-000000000001','INV-1',
           hms_actor_id(),'PAYMENT','CASH',40,'50000000-0000-0000-0000-000000000001');
    INSERT INTO payment_transactions(clinic_id,branch_id,id,invoice_id,recorded_by,kind,method,amount,related_payment_id,idempotency_key)
    VALUES(hms_clinic_id(),hms_branch_id(),'40000000-0000-0000-0000-000000000002','INV-1',
           hms_actor_id(),'REFUND','CASH',10,'40000000-0000-0000-0000-000000000001','50000000-0000-0000-0000-000000000002');
    BEGIN
        INSERT INTO payment_transactions(clinic_id,branch_id,id,invoice_id,recorded_by,kind,method,amount,idempotency_key)
        VALUES(hms_clinic_id(),hms_branch_id(),'40000000-0000-0000-0000-000000000003','INV-1',
               hms_actor_id(),'PAYMENT','CARD',71,'50000000-0000-0000-0000-000000000003');
        RAISE EXCEPTION 'An overpayment was accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO payment_transactions(clinic_id,branch_id,id,invoice_id,recorded_by,kind,method,amount,related_payment_id,idempotency_key)
        VALUES(hms_clinic_id(),hms_branch_id(),'40000000-0000-0000-0000-000000000004','INV-1',
               hms_actor_id(),'REFUND','CASH',31,'40000000-0000-0000-0000-000000000001','50000000-0000-0000-0000-000000000004');
        RAISE EXCEPTION 'An excessive refund was accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
END;
$checks$;

RESET ROLE;
ROLLBACK;
\echo PostgreSQL schema checks passed.
