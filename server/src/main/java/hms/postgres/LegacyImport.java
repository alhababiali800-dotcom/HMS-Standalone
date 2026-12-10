package hms.postgres;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import models.Appointment;
import models.User;
import utils.HospitalFeatureService.Module;
import utils.HospitalService;
import utils.TextFileRepository;

/** One transaction per legacy branch import. Existing files are read only. */
public final class LegacyImport {
    private static final List<String> FILES = List.of("identity.txt", "users.txt", "accounts.txt", "appointments.txt",
            "departments.txt", "doctor_assignments.txt", "assets.txt", "shifts.txt", "assessment_types.txt",
            "assessments.txt", "prescriptions.txt", "service_requests.txt", "feedback.txt",
            "insurance_networks.txt", "consultation_rates.txt", "invoices.txt", "audit.txt");

    private final UUID clinic;
    private final UUID branch;
    private final Connection db;
    private ZoneId zone;
    private String currency;
    private int imported;

    private LegacyImport(Connection db, UUID clinic, UUID branch) {
        this.db = db; this.clinic = clinic; this.branch = branch;
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 4) throw new IllegalArgumentException("Usage: <source-folder> <clinic-uuid> <branch-uuid> <schema>");
        try (var db = DriverManager.getConnection(requiredEnv("HMS_MIGRATION_JDBC_URL"), requiredEnv("HMS_MIGRATION_DB_USER"),
                requiredEnv("HMS_MIGRATION_DB_PASSWORD"))) {
            int rows = run(db, Path.of(args[0]), UUID.fromString(args[1]), UUID.fromString(args[2]), args[3]);
            System.out.println(rows == 0 ? "No new source rows imported." : "Imported " + rows + " legacy source records.");
        }
    }

    public static int run(Connection db, Path folder, UUID clinic, UUID branch, String schema) throws IOException, SQLException {
        if (!schema.matches("[a-z][a-z0-9_]{0,62}")) throw new IllegalArgumentException("Invalid database schema");
        if (!db.getAutoCommit()) throw new IllegalArgumentException("Use a dedicated connection in auto-commit mode");
        if (!Files.isDirectory(folder)) throw new IOException("Legacy source must be an existing directory");
        List<String> existing = FILES.stream().filter(name -> Files.isRegularFile(folder.resolve(name))).toList();
        if (existing.isEmpty()) throw new IOException("The directory contains no recognized HMS records");
        String originalFingerprint = fingerprint(folder, existing);
        LegacyImport importer = new LegacyImport(db, clinic, branch);
        db.setAutoCommit(false);
        try {
            try (var statement = db.createStatement()) { statement.execute("SET LOCAL search_path TO " + schema + ", pg_catalog"); }
            importer.loadTarget();
            if (!importer.alreadyImported(originalFingerprint)) {
                importer.read(new TextFileRepository(folder));
                if (!originalFingerprint.equals(fingerprint(folder, existing)) ||
                        !existing.equals(FILES.stream().filter(name -> Files.isRegularFile(folder.resolve(name))).toList()))
                    throw new IOException("Legacy files changed during import. Close the old HMS session and retry.");

                importer.archiveClinicalSource(folder, existing);
                if (!originalFingerprint.equals(fingerprint(folder, existing)))
                    throw new IOException("Legacy files changed while preserving the source. Retry with a stable copy.");

                try (var statement = db.prepareStatement("""
                        INSERT INTO legacy_imports(clinic_id,branch_id,source_fingerprint,record_counts)
                        VALUES (?,?,?,jsonb_build_object('imported_source_records',?))
                        """)) {
                    statement.setObject(1, clinic);
                    statement.setObject(2, branch);
                    statement.setString(3, originalFingerprint);
                    statement.setInt(4, importer.imported);
                    statement.executeUpdate();
                }
            }
            db.commit();
            return importer.imported;
        } catch (IOException | SQLException | RuntimeException ex) {
            try { db.rollback(); } catch (SQLException rollback) { ex.addSuppressed(rollback); }
            throw ex;
        } finally {
            db.setAutoCommit(true);
        }
    }

    private void loadTarget() throws SQLException {
        try (var statement = db.prepareStatement("""
                SELECT b.time_zone,c.currency FROM branches b JOIN clinics c ON c.id=b.clinic_id
                WHERE b.clinic_id=? AND b.id=? AND b.deleted_at IS NULL AND c.deleted_at IS NULL FOR UPDATE OF b
                """)) {
            statement.setObject(1, clinic);
            statement.setObject(2, branch);
            try (var row = statement.executeQuery()) {
                if (!row.next()) throw new SQLException("Import target branch is unavailable.");
                zone = ZoneId.of(row.getString(1));
                currency = row.getString(2);
            }
        }
    }

    private boolean alreadyImported(String fingerprint) throws SQLException {
        try (var statement = db.prepareStatement("SELECT source_fingerprint FROM legacy_imports WHERE clinic_id=? AND branch_id=?")) {
            statement.setObject(1, clinic);
            statement.setObject(2, branch);
            try (var row = statement.executeQuery()) {
                if (!row.next()) return false;
                if (fingerprint.equals(row.getString(1))) return true;
                throw new SQLException("This branch has already imported a different legacy dataset.");
            }
        }
    }

    private void read(TextFileRepository source) throws IOException, SQLException {
        List<User> users = source.loadUsers();
        List<Appointment> appointments = source.loadAppointments();
        var usersById = caseInsensitiveIds(users.stream().map(User::getUserId).toList());
        var appointmentsById = caseInsensitiveIds(appointments.stream().map(Appointment::getAppointmentId).toList());
        var modules = new EnumMap<Module, List<String[]>>(Module.class);
        for (Module module : Module.values()) modules.put(module, source.loadModule(module));
        var departmentsById = caseInsensitiveIds(modules.get(Module.DEPARTMENTS).stream().map(row -> row[0]).toList());
        var assessmentsById = caseInsensitiveIds(modules.get(Module.ASSESSMENT_TYPES).stream().map(row -> row[0]).toList());

        for (User user : users) {
            String role = switch (user.getRole()) {
                case "Administrative Staff" -> "ADMIN";
                case "Medical Manager" -> "MANAGER";
                case "Doctor" -> "DOCTOR";
                case "Patient" -> "PATIENT";
                default -> throw new IOException("Unknown legacy user role");
            };
            put("users", "clinic_id,id,display_name,email,phone", clinic, user.getUserId(), user.getName(), user.getEmail(), user.getPhoneNumber());
            put("branch_memberships", "clinic_id,branch_id,user_id,role", clinic, branch,user.getUserId(), role);
            String[] details = HospitalService.userDetails(user);
            if (role.equals("DOCTOR"))
                put("doctor_profiles","clinic_id,id,specialization,license_number",clinic,user.getUserId(),details[0],details[1]);
            if (role.equals("PATIENT"))
                put("patient_profiles","clinic_id,id,birth_date,medical_record_number",clinic,user.getUserId(),date(details[0]),details[1]);
            imported++;
        }
        for (String[] account : source.loadAccounts()) {
            boolean active = !account[3].startsWith("!");
            put("accounts", "clinic_id,user_id,username,password_salt,password_hash,active", clinic, canonical(usersById, account[0]), account[1], account[2],
                active ? account[3] : account[3].substring(1), active);
            imported++;
        }
        for (Appointment appointment : appointments) {
            OffsetDateTime start = localTime(appointment.getDate(), appointment.getTime());
            put("appointments","clinic_id,branch_id,id,patient_id,doctor_id,starts_at,duration_minutes,ends_at,status",
                    clinic,branch,appointment.getAppointmentId(),canonical(usersById, appointment.getPatientId()),canonical(usersById, appointment.getDoctorId()),
                    start,30,start.plusMinutes(30),appointment.getStatus());
            imported++;
        }
        for (Module module : Module.values()) {
            for (String[] row : modules.get(module)) {
                switch (module) {
                    case DEPARTMENTS -> put("departments","clinic_id,branch_id,id,name,specialty,manager_id",clinic,branch,row[0],row[1],row[2],canonical(usersById, row[3]));
                    case DOCTOR_ASSIGNMENTS -> put("doctor_assignments","clinic_id,branch_id,id,doctor_id,manager_id,department_id",clinic,branch,row[0],canonical(usersById, row[1]),canonical(usersById, row[2]),canonical(departmentsById, row[3]));
                    case ASSETS -> put("assets","clinic_id,branch_id,id,name,asset_type,department_id,status",clinic,branch,row[0],row[1],row[2],canonical(departmentsById, row[3]),row[4]);
                    case SHIFTS -> put("shifts","clinic_id,branch_id,id,doctor_id,department_id,starts_at,ends_at",clinic,branch,
                            row[0],canonical(usersById, row[1]),canonical(departmentsById, row[2]),localTime(row[3],row[4]),localTime(row[3],row[5]));
                    case ASSESSMENT_TYPES -> put("assessment_types","clinic_id,branch_id,id,name,metric,unit,low_limit,high_limit,base_fee",clinic,branch,
                            row[0],row[1],row[2],row[3],decimal(row[4]),decimal(row[5]),decimal(row[6]));
                    case ASSESSMENTS -> put("assessments","clinic_id,branch_id,id,patient_id,doctor_id,assessment_type_id,recorded_on,result,notes,grade,charge,appointment_id",
                            clinic,branch,row[0],canonical(usersById, row[1]),canonical(usersById, row[2]),canonical(assessmentsById, row[3]),date(row[4]),decimal(row[5]),row[6],row[7],decimal(row[8]),optional(canonical(appointmentsById, row[9])));
                    case PRESCRIPTIONS -> put("prescriptions","clinic_id,branch_id,id,patient_id,doctor_id,issued_on,medication,dosage,instructions,appointment_id",
                            clinic,branch,row[0],canonical(usersById, row[1]),canonical(usersById, row[2]),date(row[3]),row[4],row[5],row[6],optional(canonical(appointmentsById, row[7])));
                    case REQUESTS -> put("service_requests","clinic_id,branch_id,id,patient_id,doctor_id,requested_on,request_type,description,status,appointment_id",
                            clinic,branch,row[0],canonical(usersById, row[1]),canonical(usersById, row[2]),date(row[3]),row[4],row[5],row[6],optional(canonical(appointmentsById, row[7])));
                    case FEEDBACK -> put("feedback","clinic_id,branch_id,id,patient_id,doctor_id,appointment_id,recorded_on,rating,comment",
                            clinic,branch,row[0],canonical(usersById, row[1]),canonical(usersById, row[2]),optional(canonical(appointmentsById, row[3])),date(row[4]),Integer.parseInt(row[5]),row[6]);
                    case INSURANCE -> put("insurance_networks","clinic_id,branch_id,id,name,discount_percent",clinic,branch,row[0],row[1],decimal(row[2]));
                    case RATES -> put("consultation_rates","clinic_id,branch_id,department_id,base_rate",clinic,branch,canonical(departmentsById, row[0]),decimal(row[1]));
                    case INVOICES -> invoice(row, usersById);
                }
                imported++;
            }
        }
    }

    private void invoice(String[] row, Map<String, String> usersById) throws SQLException {
        BigDecimal gross = decimal(row[5]), discount = decimal(row[7]);
        boolean cancelled = row[8].equalsIgnoreCase("Cancelled");
        put("invoices","clinic_id,branch_id,id,patient_id,doctor_id,issued_on,description,gross,insurance_label,discount,currency,voided_at",
                clinic,branch,row[0],canonical(usersById, row[1]),canonical(usersById, row[2]),date(row[3]),row[4],gross,row[6],discount,currency,cancelled ? OffsetDateTime.now() : null);
        if (row[8].equalsIgnoreCase("Paid") && gross.compareTo(discount) > 0) {
            put("payment_transactions","clinic_id,branch_id,id,invoice_id,kind,method,amount,idempotency_key",
                    clinic,branch,UUID.randomUUID(),row[0],"LEGACY_SETTLEMENT","LEGACY",gross.subtract(discount),UUID.randomUUID());
        }
    }

    private void archiveClinicalSource(Path folder, List<String> files) throws IOException, SQLException {
        for (String file : files) {
            if (List.of("identity.txt","users.txt","accounts.txt").contains(file)) continue;
            try (var rows = Files.newBufferedReader(folder.resolve(file), StandardCharsets.UTF_8)) {
                String line;
                long number = 0;
                while ((line = rows.readLine()) != null) {
                    put("legacy_archive","clinic_id,branch_id,file_name,source_row,raw_record,reason",
                            clinic,branch,file,++number,line,"Original imported line");
                }
            }
        }
    }

    private OffsetDateTime localTime(String date, String time) throws IOException {
        LocalDateTime local = LocalDateTime.of(date(date), LocalTime.parse(time));
        var offsets = zone.getRules().getValidOffsets(local);
        if (offsets.size() != 1) throw new IOException("A legacy appointment or shift has an ambiguous local time");
        return local.atOffset(offsets.getFirst());
    }

    private void put(String table, String columns, Object... values) throws SQLException {
        String markers = Stream.generate(() -> "?").limit(values.length).collect(Collectors.joining(","));
        try (var statement = db.prepareStatement("INSERT INTO " + table + "(" + columns + ") VALUES (" + markers + ")")) {
            for (int i = 0; i < values.length; ++i) statement.setObject(i + 1, values[i]);
            statement.executeUpdate();
        }
    }

    private static String fingerprint(Path folder, List<String> files) throws IOException {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            for (String file : files) {
                digest.update(file.getBytes(StandardCharsets.UTF_8));
                digest.update(java.nio.ByteBuffer.allocate(Long.BYTES).putLong(Files.size(folder.resolve(file))).array());
                try (var input = new DigestInputStream(Files.newInputStream(folder.resolve(file)), digest)) {
                    input.transferTo(OutputStream.nullOutputStream());
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }

    private static Map<String, String> caseInsensitiveIds(List<String> ids) throws IOException {
        var byId = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        for (String id : ids) {
            if (byId.putIfAbsent(id, id) != null) throw new IOException("Legacy source contains duplicate record IDs.");
        }
        return byId;
    }

    private static String canonical(Map<String, String> byId, String id) {
        return byId.getOrDefault(id, id);
    }

    private static String requiredEnv(String key) {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Missing " + key);
        return value;
    }

    private static LocalDate date(String value) { return LocalDate.parse(value); }
    private static BigDecimal decimal(String value) { return new BigDecimal(value); }
    private static String optional(String value) { return value.isBlank() ? null : value; }
}
