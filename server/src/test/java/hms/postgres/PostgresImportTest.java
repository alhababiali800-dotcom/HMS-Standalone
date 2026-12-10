package hms.postgres;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import models.Appointment;
import models.Doctor;
import models.Patient;
import utils.HospitalFeatureService.Module;
import utils.TextFileRepository;

public final class PostgresImportTest {
    public static void main(String[] args) throws Exception {
        String schema = "hms_import_" + UUID.randomUUID().toString().replace("-", "");
        String url = System.getenv("HMS_MIGRATION_JDBC_URL");
        if (url == null) throw new IllegalArgumentException("Set HMS_MIGRATION_JDBC_URL to the isolated test database.");
        Path legacy = Files.createTempDirectory("hms-import-test");
        UUID clinic = UUID.randomUUID();
        UUID branch = UUID.randomUUID();
        try (var db = DriverManager.getConnection(url, System.getenv("HMS_MIGRATION_DB_USER"),
                System.getenv("HMS_MIGRATION_DB_PASSWORD")); var sql = db.createStatement()) {
            sql.execute("CREATE SCHEMA " + schema);
            try {
                sql.execute("SET search_path TO " + schema + ", public");
                sql.execute(Files.readString(Path.of("schema.sql")));
                seedBranch(db, clinic, branch);
                var repository = new TextFileRepository(legacy);
                repository.saveIdentity(List.of(
                        new Doctor("D1", "طبيب", "doctor@example.test", "0123456789", "General", "LIC1"),
                        new Patient("P1", "مريض", "patient@example.test", "0123456790", "2000-01-01", "MRN1")),
                        List.of());
                repository.saveAppointments(List.of(new Appointment("AP1", "p1", "d1", "2020-01-01", "09:00", "Completed")));
                repository.saveModule(Module.PRESCRIPTIONS, List.<String[]>of(
                        new String[]{"RX1", "P1", "D1", "2020-01-01", "علاج بالعربية", "جرعة", "تعليمات", "ap1"}));
                repository.saveModule(Module.INVOICES, List.<String[]>of(
                        new String[]{"I1", "P1", "D1", "2020-01-01", "استشارة", "100.00", "", "20.00", "Paid"}));
                check(LegacyImport.run(db, legacy, clinic, branch, schema) == 5, "Initial import row count");
                check(LegacyImport.run(db, legacy, clinic, branch, schema) == 0, "Import resumes without duplication");
                try (var row = sql.executeQuery("SELECT medication, appointment_id FROM prescriptions")) {
                    check(row.next() && "علاج بالعربية".equals(row.getString(1)) && "AP1".equals(row.getString(2))
                            && !row.next(), "Arabic prescription and visit link preserved");
                }
                try (var row = sql.executeQuery("SELECT kind, amount FROM payment_transactions")) {
                    check(row.next() && "LEGACY_SETTLEMENT".equals(row.getString(1))
                            && row.getBigDecimal(2).compareTo(new java.math.BigDecimal("80.00")) == 0
                            && !row.next(), "Historical settlement preserved");
                }
                UUID failedBranch = UUID.randomUUID();
                UUID failedClinic = UUID.randomUUID();
                seedBranch(db, failedClinic, failedBranch);
                repository.saveModule(Module.PRESCRIPTIONS, List.<String[]>of(
                        new String[]{"RX1", "P1", "D1", "2020-01-01", "وصفة", "جرعة", "تعليمات", "UNKNOWN"}));
                try {
                    LegacyImport.run(db, legacy, failedClinic, failedBranch, schema);
                    throw new AssertionError("A missing linked visit must reject the import");
                } catch (SQLException expected) {
                    check("23503".equals(expected.getSQLState()), "Import rejected for the invalid reference");
                }
                try (var row = sql.executeQuery("SELECT count(*) FROM legacy_imports")) {
                    check(row.next() && row.getInt(1) == 1, "Failed import left no completion marker");
                }
                System.out.println("PostgresImportTest passed.");
            } finally {
                sql.execute("DROP SCHEMA " + schema + " CASCADE");
            }
        } finally {
            try (var paths = Files.walk(legacy)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static void seedBranch(Connection db, UUID clinic, UUID branch) throws SQLException {
        try (var insert = db.prepareStatement("INSERT INTO clinics(id,slug,name,currency) VALUES (?,?,'Legacy test','MYR')")) {
            insert.setObject(1, clinic);
            insert.setString(2, "legacy-" + clinic);
            insert.executeUpdate();
        }
        try (var insert = db.prepareStatement("INSERT INTO branches(clinic_id,id,name,time_zone) VALUES (?,?,'Test','Asia/Kuala_Lumpur')")) {
            insert.setObject(1, clinic);
            insert.setObject(2, branch);
            insert.executeUpdate();
        }
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
