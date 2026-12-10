package utils;

import models.AdminStaff;
import models.Appointment;
import models.Doctor;
import models.MedicalManager;
import models.Patient;
import models.User;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Stores readable UTF-8 tab-separated records, escaping control characters inside fields. */
public class TextFileRepository implements HospitalDataRepository {
    private final Path directory;
    private final Path usersFile;
    private final Path appointmentsFile;
    private final Path identityFile;
    private final Map<Path, List<String>> lastRead = new HashMap<>();

    public TextFileRepository(Path directory) {
        this.directory = directory;
        usersFile = directory.resolve("users.txt");
        appointmentsFile = directory.resolve("appointments.txt");
        identityFile = directory.resolve("identity.txt");
    }

    public FileChannel lockSession() throws IOException {
        return lock(".session.lock", "This data folder is already open in another HMS window.");
    }

    private FileChannel lock(String file, String message) throws IOException {
        Files.createDirectories(directory);
        FileChannel channel = FileChannel.open(directory.resolve(file), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        try {
            if (channel.tryLock() != null) return channel;
        } catch (OverlappingFileLockException ignored) {
            // A channel in this process already owns the lock.
        } catch (IOException ex) {
            channel.close();
            throw ex;
        }
        channel.close();
        throw new IOException(message);
    }

    public ArrayList<User> loadUsers() throws IOException {
        ArrayList<User> users = new ArrayList<>();
        List<String> identity = readLines(identityFile);
        Path source = Files.exists(identityFile) ? identityFile : usersFile;
        List<String> lines = source.equals(identityFile) ? identitySection(identity, "U") : readLines(usersFile);
        int lineNumber = 0;
        for (String line : lines) {
            lineNumber++;
            if (isComment(line)) continue;
            String[] fields = decode(line, 8, source, lineNumber);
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
                throw new IOException("Invalid user record at " + source + ":" + lineNumber + ".", ex);
            }
        }
        return users;
    }

    public ArrayList<Appointment> loadAppointments() throws IOException {
        ArrayList<Appointment> appointments = new ArrayList<>();
        int lineNumber = 0;
        for (String line : readLines(appointmentsFile)) {
            lineNumber++;
            if (isComment(line)) continue;
            String[] f = decode(line, 6, appointmentsFile, lineNumber);
            appointments.add(new Appointment(f[0], f[1], f[2], f[3], f[4], f[5]));
        }
        return appointments;
    }

    public void saveUsers(List<User> users) throws IOException {
        if (Files.exists(identityFile)) {
            List<String[]> accounts = decodeRows(identitySection(lastRead.getOrDefault(identityFile, List.of()), "A"), identityFile, 4);
            saveIdentity(users, accounts);
            return;
        }
        ArrayList<String> lines = new ArrayList<>();
        lines.add("# HMS users; escaped UTF-8 tab-separated values");
        lines.add("# columns: role\tuserId\tname\temail\tphone\tdetailOne\tdetailTwo\treserved");
        for (User user : users) lines.add(encodeUser(user));
        writeAtomically(usersFile, lines);
    }

    @Override public List<String[]> loadAccounts() throws IOException {
        if (Files.exists(identityFile)) return decodeRows(identitySection(readLines(identityFile), "A"), identityFile, 4);
        return loadRows("accounts.txt", 4);
    }

    @Override public void appendAudit(String time, String actor, String action, String record) throws IOException {
        try (FileChannel ignored = lock(".write.lock", "Another HMS process is saving records.")) {
            Files.writeString(directory.resolve("audit.txt"), encode(time, actor, action, record) + System.lineSeparator(),
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
    }

    @Override public void backup(Path output) throws IOException {
        List<String> moduleFiles = java.util.Arrays.stream(HospitalFeatureService.Module.values()).map(module -> module.file).toList();
        try (FileChannel ignored = lock(".write.lock", "Another HMS process is saving records.")) {
            var names = new ArrayList<>(moduleFiles);
            names.add("appointments.txt");
            names.add("audit.txt");
            if (Files.exists(identityFile)) names.add("identity.txt");
            else names.addAll(List.of("users.txt", "accounts.txt"));
            Files.createFile(output);
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(output))) {
                for (String name : names) {
                    Path file = safeFile(name);
                    if (!Files.isRegularFile(file)) continue;
                    zip.putNextEntry(new ZipEntry(name));
                    Files.copy(file, zip);
                    zip.closeEntry();
                }
            } catch (IOException ex) {
                try { Files.deleteIfExists(output); } catch (IOException cleanup) { ex.addSuppressed(cleanup); }
                throw ex;
            }
        }
    }

    @Override public void saveIdentity(List<User> users, List<String[]> accounts) throws IOException {
        ArrayList<String> lines = new ArrayList<>();
        lines.add("# HMS identity snapshot");
        for (User user : users) lines.add("U\t" + encodeUser(user));
        for (String[] account : accounts) lines.add("A\t" + encode(account));
        writeAtomically(identityFile, lines);
    }

    private static String encodeUser(User user) {
        String[] details = HospitalService.userDetails(user);
        return encode(user.getRole(), user.getUserId(), user.getName(), user.getEmail(),
                user.getPhoneNumber(), details[0], details[1], "");
    }

    private static List<String> identitySection(List<String> lines, String section) throws IOException {
        ArrayList<String> result = new ArrayList<>();
        for (String line : lines) {
            if (isComment(line)) continue;
            if (!(line.startsWith("U\t") || line.startsWith("A\t"))) throw new IOException("Invalid identity snapshot.");
            if (line.startsWith(section + "\t")) result.add(line.substring(2));
        }
        return result;
    }

    public void saveAppointments(List<Appointment> appointments) throws IOException {
        ArrayList<String> lines = new ArrayList<>();
        lines.add("# HMS appointments; escaped UTF-8 tab-separated values");
        lines.add("# columns: appointmentId\tpatientId\tdoctorId\tdate\ttime\tstatus");
        for (Appointment a : appointments) lines.add(encode(a.getAppointmentId(), a.getPatientId(),
                a.getDoctorId(), a.getDate(), a.getTime(), a.getStatus()));
        writeAtomically(appointmentsFile, lines);
    }

    @Override public List<String[]> loadModule(HospitalFeatureService.Module module) throws IOException {
        return loadRows(module.file, module.fields().length, module.hasVisit());
    }

    @Override public void saveModule(HospitalFeatureService.Module module, List<String[]> rows) throws IOException {
        saveRows(module.file, module.fields(), rows);
    }

    public List<String[]> loadRows(String fileName, int fieldCount) throws IOException {
        return loadRows(fileName, fieldCount, false);
    }

    List<String[]> loadRows(String fileName, int fieldCount, boolean allowMissingLastField) throws IOException {
        Path file = safeFile(fileName);
        return decodeRows(readLines(file), file, fieldCount, allowMissingLastField);
    }

    private static List<String[]> decodeRows(List<String> lines, Path file, int fieldCount) throws IOException {
        return decodeRows(lines, file, fieldCount, false);
    }

    private static List<String[]> decodeRows(List<String> lines, Path file, int fieldCount, boolean allowMissingLastField) throws IOException {
        ArrayList<String[]> rows = new ArrayList<>();
        int lineNumber = 0;
        for (String line : lines) {
            lineNumber++;
            if (isComment(line)) continue;
            rows.add(decode(line, fieldCount, file, lineNumber, allowMissingLastField));
        }
        return rows;
    }

    private List<String> readLines(Path file) throws IOException {
        List<String> lines = currentLines(file);
        lastRead.put(file, lines);
        return lines;
    }

    private static List<String> currentLines(Path file) throws IOException {
        return Files.exists(file) ? Files.readAllLines(file, StandardCharsets.UTF_8) : List.of();
    }

    private static boolean isComment(String line) {
        return line.isBlank() || (line.startsWith("#") && (line.startsWith("# columns:") || !line.contains("\t")));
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
        try (FileChannel ignored = lock(".write.lock", "Another HMS process is saving records. Try again.")) {
            List<String> expected = lastRead.getOrDefault(destination, List.of());
            if (!expected.equals(currentLines(destination)) || (destination.equals(usersFile) && Files.exists(identityFile)))
                throw new IOException("These records changed since opening HMS. Reopen the application before saving.");
            if (destination.equals(identityFile) && !Files.exists(identityFile)
                    && !lastRead.getOrDefault(usersFile, List.of()).equals(currentLines(usersFile)))
                throw new IOException("User records changed since opening HMS. Reopen the application before saving.");
            Path temporary = Files.createTempFile(directory, destination.getFileName().toString(), ".tmp");
            try {
                Files.write(temporary, lines, StandardCharsets.UTF_8);
                Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                lastRead.put(destination, List.copyOf(lines));
            } finally { Files.deleteIfExists(temporary); }
        }
    }

    private static String encode(String... fields) {
        String line = String.join("\t", java.util.Arrays.stream(fields).map(TextFileRepository::escape).toList());
        return line.startsWith("#") ? "\\h" + line.substring(1) : line;
    }

    private static String[] decode(String line, int count, Path file, int lineNumber) throws IOException {
        return decode(line, count, file, lineNumber, false);
    }

    private static String[] decode(String line, int count, Path file, int lineNumber, boolean allowMissingLastField) throws IOException {
        ArrayList<String> fields = new ArrayList<>(); StringBuilder field = new StringBuilder();
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '\t') { fields.add(field.toString()); field.setLength(0); continue; }
            if (ch == '\\') {
                if (++i >= line.length()) throw new IOException("Malformed escape at " + file + ":" + lineNumber + ".");
                char escaped = line.charAt(i);
                switch (escaped) {
                    case '\\' -> field.append('\\'); case 't' -> field.append('\t');
                    case 'n' -> field.append('\n'); case 'r' -> field.append('\r'); case 'h' -> field.append('#');
                    default -> throw new IOException("Unknown escape at " + file + ":" + lineNumber + ".");
                }
            } else field.append(ch);
        }
        fields.add(field.toString());
        if (allowMissingLastField && fields.size() == count - 1) fields.add("");
        if (fields.size() != count) throw new IOException("Malformed record at " + file + ":" + lineNumber + ".");
        return fields.toArray(String[]::new);
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r");
    }
}
