package utils;

import models.AdminStaff;
import models.Appointment;
import models.Doctor;
import models.MedicalManager;
import models.Patient;
import models.User;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/** Stores readable UTF-8 tab-separated records, escaping control characters inside fields. */
public class TextFileRepository {
    private final Path directory;
    private final Path usersFile;
    private final Path appointmentsFile;

    public TextFileRepository(Path directory) {
        this.directory = directory;
        usersFile = directory.resolve("users.txt");
        appointmentsFile = directory.resolve("appointments.txt");
    }

    public ArrayList<User> loadUsers() throws IOException {
        ArrayList<User> users = new ArrayList<>();
        if (!Files.exists(usersFile)) return users;
        int lineNumber = 0;
        for (String line : Files.readAllLines(usersFile, StandardCharsets.UTF_8)) {
            lineNumber++;
            if (line.isBlank() || line.startsWith("#")) continue;
            String[] fields = decode(line, 8, usersFile, lineNumber);
            String id = fields[1], name = fields[2], email = fields[3], phone = fields[4];
            try {
                users.add(switch (fields[0]) {
                    case "Patient" -> new Patient(id, name, email, phone, fields[5], fields[6]);
                    case "Doctor" -> new Doctor(id, name, email, phone, fields[5], fields[6]);
                    case "Administrative Staff" -> new AdminStaff(id, name, email, phone);
                    case "Medical Manager" -> new MedicalManager(id, name, email, phone, fields[5]);
                    default -> throw new IllegalArgumentException("unknown user role " + fields[0]);
                });
            } catch (RuntimeException ex) {
                throw new IOException("Invalid user record at " + usersFile + ":" + lineNumber + ".", ex);
            }
        }
        return users;
    }

    public ArrayList<Appointment> loadAppointments() throws IOException {
        ArrayList<Appointment> appointments = new ArrayList<>();
        if (!Files.exists(appointmentsFile)) return appointments;
        int lineNumber = 0;
        for (String line : Files.readAllLines(appointmentsFile, StandardCharsets.UTF_8)) {
            lineNumber++;
            if (line.isBlank() || line.startsWith("#")) continue;
            String[] f = decode(line, 6, appointmentsFile, lineNumber);
            appointments.add(new Appointment(f[0], f[1], f[2], f[3], f[4], f[5]));
        }
        return appointments;
    }

    public void saveUsers(List<User> users) throws IOException {
        ArrayList<String> lines = new ArrayList<>();
        lines.add("# HMS users; escaped UTF-8 tab-separated values");
        lines.add("# columns: role\tuserId\tname\temail\tphone\tdetailOne\tdetailTwo\treserved");
        for (User user : users) {
            String[] details = HospitalService.userDetails(user);
            lines.add(encode(user.getRole(), user.getUserId(), user.getName(), user.getEmail(),
                    user.getPhoneNumber(), details[0], details[1], ""));
        }
        writeAtomically(usersFile, lines);
    }

    public void saveAppointments(List<Appointment> appointments) throws IOException {
        ArrayList<String> lines = new ArrayList<>();
        lines.add("# HMS appointments; escaped UTF-8 tab-separated values");
        lines.add("# columns: appointmentId\tpatientId\tdoctorId\tdate\ttime\tstatus");
        for (Appointment a : appointments) lines.add(encode(a.getAppointmentId(), a.getPatientId(),
                a.getDoctorId(), a.getDate(), a.getTime(), a.getStatus()));
        writeAtomically(appointmentsFile, lines);
    }

    public List<String[]> loadRows(String fileName, int fieldCount) throws IOException {
        Path file = safeFile(fileName);
        ArrayList<String[]> rows = new ArrayList<>();
        if (!Files.exists(file)) return rows;
        int lineNumber = 0;
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            lineNumber++;
            if (line.isBlank() || line.startsWith("#")) continue;
            rows.add(decode(line, fieldCount, file, lineNumber));
        }
        return rows;
    }

    public void saveRows(String fileName, String[] header, List<String[]> rows) throws IOException {
        Path file = safeFile(fileName);
        ArrayList<String> lines = new ArrayList<>();
        lines.add("# HMS " + fileName + "; escaped UTF-8 tab-separated values");
        lines.add("# columns: " + String.join("\t", header));
        for (String[] row : rows) {
            if (row.length != header.length) throw new IOException("Invalid field count for " + fileName + ".");
            lines.add(encode(row));
        }
        writeAtomically(file, lines);
    }

    private Path safeFile(String fileName) throws IOException {
        if (fileName == null || !fileName.matches("[a-z_]+\\.txt")) throw new IOException("Invalid text data file name.");
        return directory.resolve(fileName);
    }

    private void writeAtomically(Path destination, List<String> lines) throws IOException {
        Files.createDirectories(directory);
        Path temporary = Files.createTempFile(directory, destination.getFileName().toString(), ".tmp");
        try {
            Files.write(temporary, lines, StandardCharsets.UTF_8);
            try { Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
            catch (java.nio.file.AtomicMoveNotSupportedException ex) {
                Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally { Files.deleteIfExists(temporary); }
    }

    private static String encode(String... fields) {
        return String.join("\t", java.util.Arrays.stream(fields).map(TextFileRepository::escape).toList());
    }

    private static String[] decode(String line, int count, Path file, int lineNumber) throws IOException {
        ArrayList<String> fields = new ArrayList<>(); StringBuilder field = new StringBuilder();
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '\t') { fields.add(field.toString()); field.setLength(0); continue; }
            if (ch == '\\') {
                if (++i >= line.length()) throw new IOException("Malformed escape at " + file + ":" + lineNumber + ".");
                char escaped = line.charAt(i);
                switch (escaped) {
                    case '\\' -> field.append('\\'); case 't' -> field.append('\t');
                    case 'n' -> field.append('\n'); case 'r' -> field.append('\r');
                    default -> throw new IOException("Unknown escape at " + file + ":" + lineNumber + ".");
                }
            } else field.append(ch);
        }
        fields.add(field.toString());
        if (fields.size() != count) throw new IOException("Malformed record at " + file + ":" + lineNumber + ".");
        return fields.toArray(String[]::new);
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r");
    }
}
