package hms.postgres;

import hms.postgres.BillingRepository.Installment;
import hms.postgres.BillingRepository.Method;
import hms.postgres.ClinicDatabase.Actor;
import hms.postgres.ClinicDatabase.Role;
import hms.postgres.ClinicalRepository.Section;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public final class PostgresBackendTest {
    public static void main(String[] args) throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "");
        String schema = "hms_api_" + suffix;
        String login = "hms_runtime_" + suffix;
        String password = UUID.randomUUID().toString();
        String url = System.getenv("HMS_MIGRATION_JDBC_URL");
        if (url == null) throw new IllegalArgumentException("Set HMS_MIGRATION_JDBC_URL to the isolated test database.");
        String clinic = UUID.randomUUID().toString();
        String branch = UUID.randomUUID().toString();

        try (var db = DriverManager.getConnection(url, System.getenv("HMS_MIGRATION_DB_USER"),
                System.getenv("HMS_MIGRATION_DB_PASSWORD")); var sql = db.createStatement()) {
            sql.execute("CREATE SCHEMA " + schema);
            try {
                sql.execute("CREATE ROLE " + login + " LOGIN NOBYPASSRLS PASSWORD '" + password + "'");
                sql.execute("SET search_path TO " + schema + ", public");
                sql.execute(Files.readString(Path.of("schema.sql")));
                sql.execute(Files.readString(Path.of("server/sql/runtime-grants.sql"))
                        .replace(":\"hms_schema\"", schema).replace(":\"runtime_role\"", login));
                sql.execute("""
                        INSERT INTO clinics(id,slug,name,currency) VALUES ('%1$s','api-test','Fixture','MYR');
                        INSERT INTO branches(clinic_id,id,name,time_zone) VALUES ('%1$s','%2$s','Fixture','Asia/Kuala_Lumpur');
                        INSERT INTO users(clinic_id,id,display_name,email,phone) VALUES
                            ('%1$s','A','Admin','',''),('%1$s','P','Patient','',''),('%1$s','D','Doctor','','');
                        INSERT INTO branch_memberships(clinic_id,branch_id,user_id,role) VALUES
                            ('%1$s','%2$s','A','ADMIN'),('%1$s','%2$s','P','PATIENT'),('%1$s','%2$s','D','DOCTOR');
                        INSERT INTO accounts(clinic_id,user_id,username,password_salt,password_hash) VALUES
                            ('%1$s','A','admin','fixture','fixture'),('%1$s','P','patient','fixture','fixture');
                        INSERT INTO patient_profiles(clinic_id,id,birth_date,medical_record_number)
                            VALUES ('%1$s','P','2000-01-01','MRN1');
                        INSERT INTO doctor_profiles(clinic_id,id,specialization,license_number,default_slot_minutes)
                            VALUES ('%1$s','D','General','LIC1',20);
                        INSERT INTO departments(clinic_id,branch_id,id,name,specialty,manager_id)
                            VALUES ('%1$s','%2$s','DEP','General','General','A');
                        INSERT INTO shifts(clinic_id,branch_id,id,doctor_id,department_id,starts_at,ends_at)
                            VALUES ('%1$s','%2$s','S','D','DEP', '2099-06-01T09:00:00+08','2099-06-01T17:00:00+08');
                        INSERT INTO service_types(clinic_id,branch_id,id,name,duration_minutes)
                            VALUES ('%1$s','%2$s','CONS','Consultation',45);
                        INSERT INTO invoices(clinic_id,branch_id,id,patient_id,doctor_id,issued_on,description,gross,insurance_label,discount,currency)
                            VALUES ('%1$s','%2$s','I','P','D',current_date,'Consultation',100,'',0,'MYR');
                        """.formatted(clinic, branch));
                char[] passphrase = "synthetic-test-password".toCharArray();
                var hash = utils.PasswordSecurity.hash(passphrase);
                try (var update = db.prepareStatement("UPDATE accounts SET password_salt=?,password_hash=? WHERE user_id='A'")) {
                    update.setString(1, hash.salt());
                    update.setString(2, hash.value());
                    update.executeUpdate();
                }
                var admin = new Actor(UUID.fromString(clinic), UUID.fromString(branch), "A", Role.ADMIN);
                var patient = new Actor(admin.clinicId(), admin.branchId(), "P", Role.PATIENT);
                try (var pool = new PostgresPool(url, login, password, schema, 4)) {
                    check(pool.authentication().signIn("api-test", admin.branchId(), "ADMIN", passphrase, Role.ADMIN)
                            .orElseThrow().equals(admin), "Authentication resolved a branch actor from a legacy-compatible hash");
                    check(pool.authentication().signIn("api-test", admin.branchId(), "admin", passphrase, Role.DOCTOR)
                            .isEmpty(), "Authentication rejected an unassigned role");
                    check(pool.authentication().signIn("api-test", admin.branchId(), "admin", "wrong".toCharArray(), Role.ADMIN)
                            .isEmpty(), "Authentication rejected an incorrect password");
                    var scheduling = new SchedulingRepository(pool.database());
                    var when = OffsetDateTime.parse("2099-06-01T09:30:00+08:00");
                    try (var workers = Executors.newFixedThreadPool(2)) {
                        var one = workers.submit(() -> tryBooking(scheduling, admin, "AP1", when));
                        var two = workers.submit(() -> tryBooking(scheduling, patient, "AP2", when));
                        check(one.get(20, TimeUnit.SECONDS) + two.get(20, TimeUnit.SECONDS) == 45,
                                "Exactly one concurrent booking used the configured 45 minutes");
                    }
                    var defaultBooking = scheduling.book(admin, "AP3", "P", "D", null, when.plusHours(2));
                    check(defaultBooking.durationMinutes() == 20, "Doctor default duration used");
                    var records = new ClinicalRepository(pool.database());
                    check(records.read(patient, Section.APPOINTMENTS, "P").size() == 2, "Patient can read own visits");
                    expectSql("42501", () -> records.read(patient, Section.APPOINTMENTS, "OTHER"));
                    expectSql("42501", () -> records.read(new Actor(admin.clinicId(), admin.branchId(), "P", Role.ADMIN),
                            Section.PATIENT, "P"));
                    try (var rows = sql.executeQuery("SELECT count(*) FROM audit_logs WHERE action='VIEW' AND actor_id='P'")) {
                        check(rows.next() && rows.getInt(1) == 2, "One audit event per disclosed record");
                    }
                    check(records.archive(admin, Section.APPOINTMENTS, "AP3"), "Appointment archived");
                    check(records.read(patient, Section.APPOINTMENTS, "P").size() == 1, "Archived appointment hidden");
                    try (var rows = sql.executeQuery("SELECT count(*) FROM audit_logs WHERE action='SOFT_DELETE' AND entity_id='AP3'")) {
                        check(rows.next() && rows.getInt(1) == 1, "Soft delete retained the audit trail");
                    }
                    var billing = new BillingRepository(pool.database());
                    UUID retryKey = UUID.randomUUID();
                    var payment = billing.record(admin, retryKey, "I", Method.CASH, new BigDecimal("40"), null, null);
                    check(billing.record(admin, retryKey, "I", Method.CASH, new BigDecimal("40.00"), null, null)
                            .id().equals(payment.id()), "Retry yielded the original payment");
                    expectSql("23505", () -> billing.record(admin, retryKey, "I", Method.CASH, new BigDecimal("30"), null, null));
                    expectSql("23514", () -> billing.record(admin, UUID.randomUUID(), "I", Method.CASH,
                            new BigDecimal("45"), payment.id(), null));
                    billing.record(admin, UUID.randomUUID(), "I", Method.CASH, new BigDecimal("10"), payment.id(), null);
                    var localDay = LocalDate.now(ZoneId.of("Asia/Kuala_Lumpur"));
                    billing.createPlan(admin, "I", List.of(new Installment(localDay.plusDays(10), new BigDecimal("30")),
                                                          new Installment(localDay.plusDays(20), new BigDecimal("40"))));
                    var totals = billing.dailyTotals(admin, "A", localDay);
                    check(totals.size() == 1 && totals.getFirst().net().compareTo(new BigDecimal("30")) == 0,
                            "Daily totals include partial payments and deduct refunds");
                    check(new StaffAccessRepository(pool.database()).deactivate(admin, "D"), "Doctor branch access deactivated");
                    expectSql("23514", () -> scheduling.book(admin, "AP4", "P", "D", null, when.plusHours(3)));
                }
                System.out.println("PostgresBackendTest passed.");
            } finally {
                sql.execute("DROP SCHEMA " + schema + " CASCADE");
                sql.execute("DROP ROLE IF EXISTS " + login);
            }
        }
    }

    private static int tryBooking(SchedulingRepository scheduling, Actor actor, String id, OffsetDateTime when) throws SQLException {
        try {
            return scheduling.book(actor, id, "P", "D", "CONS", when).durationMinutes();
        } catch (SQLException conflict) {
            if ("23P01".equals(conflict.getSQLState())) return 0;
            throw conflict;
        }
    }

    @FunctionalInterface
    private interface DatabaseAction {
        void run() throws SQLException;
    }

    private static void expectSql(String sqlState, DatabaseAction action) throws SQLException {
        try {
            action.run();
        } catch (SQLException failure) {
            if (sqlState.equals(failure.getSQLState())) return;
            throw failure;
        }
        throw new AssertionError("Expected PostgreSQL SQLSTATE " + sqlState);
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
