package utils;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import models.AdminStaff;
import models.Appointment;
import models.ClinicalRecords;
import models.Doctor;
import models.MedicalManager;
import models.Patient;
import models.User;

/** File-backed services for the assignment's clinical and hospital operations modules. */
public final class HospitalFeatureService {
    public enum Module {
        DEPARTMENTS("departments.txt", "Departments", "ID", "Name", "Specialty", "Manager ID"),
        DOCTOR_ASSIGNMENTS("doctor_assignments.txt", "Doctor–manager assignments", "ID", "Doctor ID", "Manager ID", "Department ID"),
        ASSETS("assets.txt", "Hospital assets", "ID", "Name", "Type", "Department ID", "Status"),
        SHIFTS("shifts.txt", "Doctor shifts", "ID", "Doctor ID", "Department ID", "Date", "Start", "End"),
        ASSESSMENT_TYPES("assessment_types.txt", "Assessment types", "ID", "Name", "Metric", "Unit", "Low limit", "High limit", "Base fee"),
        ASSESSMENTS("assessments.txt", "Medical assessments", "ID", "Patient ID", "Doctor ID", "Type ID", "Date", "Result", "Notes", "Grade", "Charge", "Appointment ID"),
        PRESCRIPTIONS("prescriptions.txt", "Prescriptions", "ID", "Patient ID", "Doctor ID", "Date", "Medication", "Dosage", "Instructions", "Appointment ID"),
        REQUESTS("service_requests.txt", "Lab / imaging requests", "ID", "Patient ID", "Doctor ID", "Date", "Type", "Description", "Status", "Appointment ID"),
        FEEDBACK("feedback.txt", "Patient feedback", "ID", "Patient ID", "Doctor ID", "Appointment ID", "Date", "Rating (1–5)", "Comment"),
        INSURANCE("insurance_networks.txt", "Insurance networks", "ID", "Name", "Discount %"),
        RATES("consultation_rates.txt", "Consultation rates", "Department ID", "Base rate"),
        INVOICES("invoices.txt", "Billing invoices", "ID", "Patient ID", "Doctor ID", "Date", "Description", "Gross", "Insurance", "Discount amount", "Status");

        final String file;
        final String title;
        final String[] fields;
        Module(String file, String title, String... fields) { this.file = file; this.title = title; this.fields = fields; }
        public String title() { return title; }
        public String[] fields() { return fields.clone(); }
        boolean hasVisit() { return this == ASSESSMENTS || this == PRESCRIPTIONS || this == REQUESTS; }
    }

    private final HospitalService core;
    private final TextFileRepository repository;
    private final Map<Module, ArrayList<String[]>> data = new EnumMap<>(Module.class);
    private final Map<String, LoginFailures> loginFailures = new java.util.HashMap<>();
    private ArrayList<String[]> accounts;

    public HospitalFeatureService(HospitalService core, TextFileRepository repository) throws IOException {
        this.core = core; this.repository = repository;
        for (Module module : Module.values()) data.put(module, new ArrayList<>(repository.loadRows(module.file, module.fields.length, module.hasVisit())));
        accounts = new ArrayList<>(repository.loadAccounts());
        validateLoadedData();
    }

    public boolean needsFirstAdministrator() {
        return accounts.stream().noneMatch(account -> isEnabled(account) && isAdministrator(account[0]));
    }

    public void createFirstAdministrator(String id, String name, String email, String phone,
                                         String username, char[] password) throws IOException, ValidationException {
        if (!needsFirstAdministrator()) throw new ValidationException("An administrator account already exists.");
        if (password.length < 8) throw new ValidationException("Password must contain at least 8 characters.");
        User admin = utils.UserOperations.searchById(new ArrayList<>(core.getUsers()), id.trim());
        boolean created = admin == null;
        if (created) admin = new AdminStaff(id.trim(), name.trim(), email.trim(), phone.trim());
        if (!(admin instanceof AdminStaff)) throw new ValidationException("The selected ID belongs to a non-administrator user.");
        addAccount(admin.getUserId(), username, password, created ? admin : null);
        audit(admin, "initialize-admin", admin.getUserId());
    }

    public void registerPatient(String id, String name, String email, String phone, String dob, String mrn,
                                String username, char[] password) throws IOException, ValidationException {
        if (password.length < 8) throw new ValidationException("Password must contain at least 8 characters.");
        Patient patient = new Patient(id.trim(), name.trim(), email.trim(), phone.trim(), dob.trim(), mrn.trim());
        addAccount(patient.getUserId(), username, password, patient);
        audit(patient, "register-patient", patient.getUserId());
    }

    public User authenticate(String username, char[] password) {
        if (username == null) return null;
        String key = username.trim().toLowerCase(Locale.ROOT);
        Instant now = Instant.now();
        LoginFailures failures = loginFailures.get(key);
        if (failures != null && failures.count() >= 5 && now.isBefore(failures.expires())) return null;
        for (String[] account : accounts) {
            if (!account[1].equalsIgnoreCase(key) || !isEnabled(account)) continue;
            if (PasswordSecurity.verify(password, account[2], account[3])) {
                loginFailures.remove(key);
                return UserOperations.searchById(new ArrayList<>(core.getUsers()), account[0]);
            }
            int count = failures != null && now.isBefore(failures.expires()) ? failures.count() + 1 : 1;
            loginFailures.put(key, new LoginFailures(count, now.plusSeconds(60)));
            return null;
        }
        return null;
    }

    private record LoginFailures(int count, Instant expires) { }

    public void changePassword(User actor, char[] current, char[] replacement) throws IOException, ValidationException {
        String[] account = requireAccount(actor.getUserId());
        if (authenticate(account[1], current) == null) throw new ValidationException("Current password could not be verified.");
        replacePassword(account, replacement);
        audit(actor, "change-password", actor.getUserId());
    }

    public void resetPassword(User actor, String userId, char[] replacement) throws IOException, ValidationException {
        if (!(actor instanceof AdminStaff)) throw new ValidationException("Only an administrator can reset a password.");
        replacePassword(requireAccount(userId), replacement);
        audit(actor, "reset-password", userId);
    }

    private void replacePassword(String[] account, char[] replacement) throws IOException, ValidationException {
        if (replacement.length < 8) throw new ValidationException("Password must contain at least 8 characters.");
        PasswordSecurity.Hash hash = PasswordSecurity.hash(replacement);
        saveUpdatedAccount(account, new String[]{account[0], account[1], hash.salt(), (isEnabled(account) ? "" : "!") + hash.value()});
        loginFailures.remove(account[1].toLowerCase(Locale.ROOT));
    }

    public boolean loginEnabled(String userId) {
        return accounts.stream().anyMatch(account -> account[0].equalsIgnoreCase(userId) && isEnabled(account));
    }

    public void setLoginEnabled(User actor, String userId, boolean enabled) throws IOException, ValidationException {
        if (!(actor instanceof AdminStaff)) throw new ValidationException("Only an administrator can manage login access.");
        String[] account = requireAccount(userId);
        if (isEnabled(account) == enabled) return;
        if (!enabled && (actor.getUserId().equalsIgnoreCase(userId) || (isAdministrator(userId) && otherActiveAdministrators(userId) == 0)))
            throw new ValidationException("You cannot disable your own login or the last active administrator.");
        String hash = enabled ? account[3].substring(1) : "!" + account[3];
        saveUpdatedAccount(account, new String[]{account[0], account[1], account[2], hash});
        audit(actor, enabled ? "enable-login" : "disable-login", userId);
    }

    private String[] requireAccount(String userId) throws ValidationException {
        return accounts.stream().filter(account -> account[0].equalsIgnoreCase(userId)).findFirst()
                .orElseThrow(() -> new ValidationException("This user has no login."));
    }

    private void saveUpdatedAccount(String[] previous, String[] replacement) throws IOException {
        int index = accounts.indexOf(previous);
        accounts.set(index, replacement);
        try { core.saveAccounts(accounts); } catch (IOException ex) { accounts.set(index, previous); throw ex; }
    }

    private static boolean isEnabled(String[] account) { return !account[3].startsWith("!"); }

    private boolean isAdministrator(String userId) {
        return UserOperations.searchById(new ArrayList<>(core.getUsers()), userId) instanceof AdminStaff;
    }

    private long otherActiveAdministrators(String userId) {
        return accounts.stream().filter(a -> isEnabled(a) && !a[0].equalsIgnoreCase(userId) && isAdministrator(a[0])).count();
    }

    public void backup(Path destination, User actor) throws IOException, ValidationException {
        if (!(actor instanceof AdminStaff)) throw new ValidationException("Only an administrator can export a backup.");
        repository.backup(destination, java.util.Arrays.stream(Module.values()).map(module -> module.file).toList());
        audit(actor, "export-backup", "");
    }

    private void audit(User actor, String action, String record) {
        try { repository.appendAudit(Instant.now().toString(), actor.getUserId(), action, record); }
        catch (IOException ex) { System.err.println("Could not write HMS audit event: " + ex.getMessage()); }
    }

    public void createLoginForUser(String userId, String username, char[] password, User actor) throws ValidationException, IOException {
        if (!(actor instanceof AdminStaff)) throw new ValidationException("Only an administrator can create a staff login.");
        if (utils.UserOperations.searchById(new ArrayList<>(core.getUsers()), userId) == null)
            throw new ValidationException("Create the user record before creating its login.");
        addAccount(userId, username, password, null);
        audit(actor, "create-login", userId);
    }
    
    public boolean hasLogin(String userId) {
        return accounts.stream().anyMatch(account -> account[0].equalsIgnoreCase(userId));
    }

    public void createUser(User user, User actor) throws IOException, ValidationException {
        if (!(actor instanceof AdminStaff)) throw new ValidationException("Only an administrator can create users here.");
        core.addUser(user);
        audit(actor, "add-user", user.getUserId());
    }

    public void updateUser(User updated, User actor) throws IOException, ValidationException {
        User existing = utils.UserOperations.searchById(new ArrayList<>(core.getUsers()), updated.getUserId());
        if (existing == null) throw new ValidationException("User was not found.");
        if (!(actor instanceof AdminStaff) && (!actor.getUserId().equalsIgnoreCase(updated.getUserId()) || !existing.getRole().equals(updated.getRole())
                || !java.util.Arrays.equals(HospitalService.userDetails(existing), HospitalService.userDetails(updated))))
            throw new ValidationException("You can only edit your own contact details.");
        if (actor.getUserId().equalsIgnoreCase(updated.getUserId()) && !existing.getRole().equals(updated.getRole()))
            throw new ValidationException("You cannot change the role of your own active account.");
        if (existing instanceof AdminStaff && !(updated instanceof AdminStaff) && loginEnabled(existing.getUserId())
                && otherActiveAdministrators(existing.getUserId()) == 0)
            throw new ValidationException("The last administrator cannot be changed to another role.");
        for (Module module : Module.values()) for (String[] row : data.get(module)) {
            if (referencesUser(module, row, updated.getUserId()) && !roleCompatible(module, row, updated))
                throw new ValidationException("This user is referenced by " + module.title() + " and must keep the required role.");
        }
        core.updateUser(updated);
        audit(actor, "update-user", updated.getUserId());
    }

    private void addAccount(String userId, String username, char[] password, User newUser) throws ValidationException, IOException {
        String normalized = username == null ? "" : username.trim();
        if (normalized.isBlank()) throw new ValidationException("Username is required.");
        if (password.length < 8) throw new ValidationException("Password must contain at least 8 characters.");
        for (String[] account : accounts) {
            if (account[0].equalsIgnoreCase(userId)) throw new ValidationException("This user already has a login.");
            if (account[1].equalsIgnoreCase(normalized)) throw new ValidationException("That username is already in use.");
        }
        PasswordSecurity.Hash hash = PasswordSecurity.hash(password);
        accounts.add(new String[]{userId, normalized, hash.salt(), hash.value()});
        try {
            if (newUser == null) core.saveAccounts(accounts);
            else core.addUser(newUser, accounts);
        } catch (IOException | ValidationException ex) { accounts.remove(accounts.size() - 1); throw ex; }
    }

    public boolean canAccess(Module module, User user) {
        if (user instanceof AdminStaff) return true;
        if (user instanceof MedicalManager) return switch (module) {
            case DEPARTMENTS, SHIFTS -> true;
            default -> false;
        };
        if (user instanceof Doctor) return switch (module) {
            case SHIFTS, ASSESSMENTS, PRESCRIPTIONS, REQUESTS -> true;
            default -> false;
        };
        if (user instanceof Patient) return switch (module) {
            case SHIFTS, ASSESSMENTS, PRESCRIPTIONS, FEEDBACK, INVOICES -> true;
            default -> false;
        };
        return false;
    }

    public boolean canEdit(Module module, User user) {
    if (user instanceof AdminStaff) {
        return switch (module) {
            case ASSESSMENTS, PRESCRIPTIONS, FEEDBACK -> false;
            default -> true;
        };
    }

    if (user instanceof MedicalManager) return switch (module) {
        case DEPARTMENTS, SHIFTS -> true;
        default -> false;
    };

    if (user instanceof Doctor) return switch (module) {
        case ASSESSMENTS, PRESCRIPTIONS, REQUESTS -> true;
        default -> false;
    };

    return user instanceof Patient && module == Module.FEEDBACK;
}

    public List<String[]> getRows(Module module, User viewer) {
        if (!canAccess(module, viewer)) return List.of();
        ArrayList<String[]> visible = new ArrayList<>();
        for (String[] row : data.get(module)) if (visibleTo(module, row, viewer)) visible.add(row.clone());
        return List.copyOf(visible);
    }

    public void add(Module module, String[] input, User actor) throws IOException, ValidationException {
        if (!canEdit(module, actor)) throw new ValidationException("Your role cannot add records in this section.");
        String[] row = normalize(module, input, actor, null);
        validate(module, row, actor, null);
        data.get(module).add(row);
        try { persist(module); } catch (IOException ex) { data.get(module).remove(row); throw ex; }
        audit(actor, "add-" + module.name(), row[0]);
    }

    public void update(Module module, int index, String[] input, User actor) throws IOException, ValidationException {
        if (!canEdit(module, actor)) throw new ValidationException("Your role cannot edit records in this section.");
        ArrayList<String[]> rows = data.get(module);
        if (index < 0 || index >= rows.size()) throw new ValidationException("Record was not found.");
        String[] existing = rows.get(index);
        if (!visibleTo(module, existing, actor)) throw new ValidationException("You cannot edit this record.");
        String[] row = normalize(module, input, actor, existing);
        if (!existing[0].equalsIgnoreCase(row[0])) throw new ValidationException("Record identifiers cannot be changed.");
        validate(module, row, actor, index);
        ensureUpdateReferences(module, rows.get(index), row);
        String[] previous = rows.set(index, row);
        try { persist(module); } catch (IOException ex) { rows.set(index, previous); throw ex; }
        audit(actor, "update-" + module.name(), row[0]);
    }

    public void updateByKey(Module module, String key, String[] input, User actor) throws IOException, ValidationException {
        if (!canEdit(module, actor)) throw new ValidationException("Your role cannot edit records in this section.");
        int index = findIndex(module, key);
        if (index < 0) throw new ValidationException("Record was not found.");
        update(module, index, input, actor);
    }

    public void delete(Module module, int index, User actor) throws IOException, ValidationException {
        if (!canEdit(module, actor)) throw new ValidationException("Your role cannot delete records in this section.");
        ArrayList<String[]> rows = data.get(module);
        if (index < 0 || index >= rows.size()) throw new ValidationException("Record was not found.");
        if (!visibleTo(module, rows.get(index), actor)) throw new ValidationException("You cannot delete this record.");
        if (module == Module.INVOICES && rows.get(index)[8].equalsIgnoreCase("Paid"))
            throw new ValidationException("A paid invoice must be retained.");
        ensureNotReferenced(module, rows.get(index)[0]);
        String[] removed = rows.remove(index);
        try { persist(module); } catch (IOException ex) { rows.add(index, removed); throw ex; }
        audit(actor, "delete-" + module.name(), removed[0]);
    }

    public void deleteByKey(Module module, String key, User actor) throws IOException, ValidationException {
        if (!canEdit(module, actor)) throw new ValidationException("Your role cannot delete records in this section.");
        int index = findIndex(module, key);
        if (index < 0) throw new ValidationException("Record was not found.");
        delete(module, index, actor);
    }

    public void deleteUser(String userId, User actor) throws IOException, ValidationException {
        if (!(actor instanceof AdminStaff) || actor.getUserId().equalsIgnoreCase(userId))
            throw new ValidationException("Only another administrator can delete this user.");
        User target = utils.UserOperations.searchById(new ArrayList<>(core.getUsers()), userId);
        if (target instanceof AdminStaff && loginEnabled(userId) && otherActiveAdministrators(userId) == 0)
            throw new ValidationException("The last administrator account cannot be deleted.");
        for (Module module : Module.values()) for (String[] row : data.get(module)) {
            if (referencesUser(module, row, userId)) throw new ValidationException("This user is linked to " + module.title() + ". Remove or reassign those records first.");
        }
        ArrayList<String[]> removed = new ArrayList<>();
        for (int i = accounts.size() - 1; i >= 0; i--) if (accounts.get(i)[0].equalsIgnoreCase(userId)) removed.add(accounts.remove(i));
        try { core.deleteUser(userId, accounts); }
        catch (IOException | ValidationException ex) {
            accounts.addAll(removed);
            throw ex;
        }
        audit(actor, "delete-user", userId);
    }

    private int findIndex(Module module, String key) {
        for (int i = 0; i < data.get(module).size(); i++) if (data.get(module).get(i)[0].equalsIgnoreCase(key)) return i;
        return -1;
    }

    public String suggestedRecordId(Module module) {
        if (module == Module.RATES) return "";
        return nextId(module.name().substring(0, 2), data.get(module));
    }

    public List<String[]> reportRows(User actor) {
        if (actor instanceof MedicalManager manager) return departmentReport(manager);
        if (!(actor instanceof AdminStaff)) return List.of();
        BigDecimal billed = data.get(Module.INVOICES).stream().filter(r -> !r[8].equalsIgnoreCase("Cancelled"))
                .map(r -> money(r[5]).subtract(money(r[7]))).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal paid = data.get(Module.INVOICES).stream().filter(r -> r[8].equalsIgnoreCase("Paid"))
                .map(r -> money(r[5]).subtract(money(r[7]))).reduce(BigDecimal.ZERO, BigDecimal::add);
        double averageRating = data.get(Module.FEEDBACK).stream().mapToInt(r -> parseInt(r[5])).average().orElse(0);
        long pending = data.get(Module.REQUESTS).stream().filter(r -> "Pending".equalsIgnoreCase(r[6])).count();
        return List.of(new String[]{"Registered users", Integer.toString(core.getUsers().size())},
                new String[]{"Appointments", Integer.toString(core.getAppointments().size())},
                new String[]{"Departments", Integer.toString(data.get(Module.DEPARTMENTS).size())},
                new String[]{"Assessments", Integer.toString(data.get(Module.ASSESSMENTS).size())},
                new String[]{"Prescriptions", Integer.toString(data.get(Module.PRESCRIPTIONS).size())},
                new String[]{"Pending lab / imaging requests", Long.toString(pending)},
                new String[]{"Net invoiced revenue", formatMoney(billed)},
                new String[]{"Marked paid", formatMoney(paid)},
                new String[]{"Average feedback rating", String.format(Locale.ROOT, "%.2f / 5", averageRating)});
    }

    private List<String[]> departmentReport(MedicalManager manager) {
        return List.of(new String[]{"Managed departments", Integer.toString(getRows(Module.DEPARTMENTS, manager).size())},
                new String[]{"Doctor shifts", Integer.toString(getRows(Module.SHIFTS, manager).size())});
    }

    public List<Appointment> completedVisits(User viewer) {
        return core.getAppointments().stream().filter(a -> a.getStatus().equals("Completed"))
                .filter(a -> viewer instanceof AdminStaff
                        || (viewer instanceof Doctor && viewer.getUserId().equalsIgnoreCase(a.getDoctorId()))
                        || (viewer instanceof Patient && viewer.getUserId().equalsIgnoreCase(a.getPatientId())))
                .toList();
    }

    public List<String[]> assessmentChoices(User viewer) {
        if (!canEdit(Module.ASSESSMENTS, viewer)) return List.of();
        return data.get(Module.ASSESSMENT_TYPES).stream().map(row -> new String[]{row[0], row[1]}).toList();
    }

    public boolean canReschedule(Appointment appointment, User actor) {
        return "Booked".equals(appointment.getStatus()) && appointmentTime(appointment).isAfter(LocalDateTime.now())
                && (actor instanceof AdminStaff || (actor instanceof Patient && actor.getUserId().equalsIgnoreCase(appointment.getPatientId())));
    }

    public void bookAppointment(String appointmentId, String patientId, String doctorId, String date, String time, User actor)
            throws IOException, ValidationException {
        if (!(actor instanceof AdminStaff) && !(actor instanceof Patient && actor.getUserId().equalsIgnoreCase(patientId)))
            throw new ValidationException("This account cannot book for this patient.");
        boolean existing = appointmentId != null;
        if (existing && !canReschedule(requireAppointment(appointmentId), actor))
            throw new ValidationException("Only an upcoming booking can be rescheduled.");
        if (!getAvailableSlots(doctorId, patientId, date, existing ? appointmentId : "").contains(time))
            throw new ValidationException("Select an available slot from the doctor's roster.");
        Appointment appointment = new Appointment(existing ? appointmentId : core.nextAppointmentId(), patientId, doctorId, date, time, "Booked");
        if (existing) core.updateAppointment(appointment); else core.addAppointment(appointment);
        audit(actor, existing ? "reschedule" : "book", appointment.getAppointmentId());
    }

    public void changeAppointmentStatus(String id, String status, User actor) throws IOException, ValidationException {
        Appointment appointment = requireAppointment(id);
        if (!appointment.getStatus().equals("Booked")) throw new ValidationException("This appointment is already closed.");
        if (status.equals("Completed")) {
            if (!(actor instanceof AdminStaff) && !(actor instanceof Doctor && actor.getUserId().equalsIgnoreCase(appointment.getDoctorId())))
                throw new ValidationException("Only the assigned doctor or an administrator can complete this appointment.");
            if (appointmentTime(appointment).isAfter(LocalDateTime.now())) throw new ValidationException("This appointment has not started yet.");
        } else if (!status.equals("Cancelled") || !(actor instanceof AdminStaff || canReschedule(appointment, actor))) {
            throw new ValidationException("This appointment cannot be cancelled by this account.");
        }
        core.updateAppointment(new Appointment(id, appointment.getPatientId(), appointment.getDoctorId(), appointment.getDate(), appointment.getTime(), status));
        audit(actor, "appointment-" + status.toLowerCase(Locale.ROOT), id);
    }

    private Appointment requireAppointment(String id) throws ValidationException {
        return core.getAppointments().stream().filter(a -> a.getAppointmentId().equalsIgnoreCase(id)).findFirst()
                .orElseThrow(() -> new ValidationException("Appointment was not found."));
    }

    private static LocalDateTime appointmentTime(Appointment appointment) {
        return LocalDate.parse(appointment.getDate()).atTime(LocalTime.parse(appointment.getTime()));
    }

    /** Lists free 30-minute slots within configured roster shifts for a patient and doctor. */
    public List<String> getAvailableSlots(String doctorId, String patientId, String date) throws ValidationException {
        return getAvailableSlots(doctorId, patientId, date, "");
    }

    public List<String> getAvailableSlots(String doctorId, String patientId, String date, String excludeAppointmentId) throws ValidationException {
        LocalDate target = date(date);
        var slots = new java.util.TreeSet<String>();
        LocalDateTime now = LocalDateTime.now();
        if (target.isBefore(now.toLocalDate())) return List.of();
        List<Appointment> appointments = core.getAppointments();
        for (String[] shift : data.get(Module.SHIFTS)) {
            if (!shift[1].equalsIgnoreCase(doctorId) || !shift[3].equals(target.toString())) continue;
            LocalDateTime start = target.atTime(time(shift[4])), end = target.atTime(time(shift[5]));
            for (LocalDateTime slot = start; !slot.plusMinutes(30).isAfter(end); slot = slot.plusMinutes(30)) {
                if (!slot.isAfter(now)) continue;
                LocalDateTime candidate = slot;
                boolean occupied = appointments.stream().filter(a -> !a.getAppointmentId().equalsIgnoreCase(excludeAppointmentId))
                        .filter(a -> "Booked".equals(a.getStatus()))
                        .filter(a -> a.getDoctorId().equalsIgnoreCase(doctorId) || a.getPatientId().equalsIgnoreCase(patientId))
                        .anyMatch(a -> slotOverlaps(candidate, appointmentTime(a)));
                if (!occupied) slots.add(candidate.toLocalTime().toString());
            }
        }
        return List.copyOf(slots);
    }

    private static boolean slotOverlaps(LocalDateTime first, LocalDateTime second) {
        return first.isBefore(second.plusMinutes(30)) && second.isBefore(first.plusMinutes(30));
    }

    private String[] normalize(Module module, String[] input, User actor, String[] previous) throws ValidationException {
        if (input == null || input.length != module.fields.length) throw new ValidationException("The form has an incorrect number of fields.");
        String[] row = input.clone();
        for (int i = 0; i < row.length; i++) row[i] = row[i] == null ? "" : row[i].trim();
        if (actor instanceof Patient patient) {
            if (module == Module.FEEDBACK && previous == null) row[0] = nextId("FB", data.get(module));
            row[1] = patient.getUserId();
        }
        if (actor instanceof MedicalManager manager && module == Module.DEPARTMENTS) row[3] = manager.getUserId();
        if (actor instanceof Doctor doctor) {
            switch (module) {
                case SHIFTS -> row[1] = doctor.getUserId();
                case ASSESSMENTS, PRESCRIPTIONS, REQUESTS -> row[2] = doctor.getUserId();
                default -> { }
            }
        }
        if (module == Module.ASSESSMENTS) {
            ClinicalRecords.AssessmentType type = assessmentType(row[3]);
            if (type == null) throw new ValidationException("Choose an existing assessment type.");
            double value = number(row[5], "Assessment result");
            String grade = value < type.lowLimit() ? "Below range" : value > type.highLimit() ? "Above range" : "Within range";
            BigDecimal fee = money(find(Module.ASSESSMENT_TYPES, row[3])[6]);
            row[7] = grade;
            row[8] = formatMoney(grade.equals("Within range") ? fee : fee.multiply(new BigDecimal("1.25")));
        }
        if (module == Module.INVOICES) {
            boolean sameCharge = previous != null && !row[5].isBlank() && decimal(row[5], "Gross amount").compareTo(money(previous[5])) == 0
                    && row[6].equalsIgnoreCase(previous[6]);
            if (row[5].isBlank()) {
                row[5] = formatMoney(configuredConsultationRate(row[2]));
            }
            row[5] = formatMoney(decimal(row[5], "Gross amount"));
            if (sameCharge) row[7] = previous[7];
            else {
                String[] insurance = findInsurance(row[6]);
                if (insurance != null) row[6] = insurance[0];
                BigDecimal discount = insurance == null ? BigDecimal.ZERO : money(insurance[2]);
                row[7] = formatMoney(money(row[5]).multiply(discount).movePointLeft(2));
            }
        }
        return row;
    }

    private void validate(Module module, String[] r, User actor, Integer editingIndex) throws ValidationException {
        boolean writing = actor != null;
        boolean historical = writing && editingIndex != null && module.hasVisit()
                && data.get(module).get(editingIndex)[r.length - 1].isBlank()
                && java.util.Arrays.equals(java.util.Arrays.copyOfRange(r, 1, 3), java.util.Arrays.copyOfRange(data.get(module).get(editingIndex), 1, 3));
        for (int i = 0; i < r.length; i++) {
            boolean optional = (module == Module.ASSESSMENTS && i == 6) || (module.hasVisit() && i == r.length - 1 && (!writing || historical));
            if (r[i].isBlank() && !optional) throw new ValidationException(module.fields[i] + " is required.");
        }
        if (writing && module.hasVisit() && !r[r.length - 1].isBlank()) {
            Appointment visit = requireAppointment(r[r.length - 1]);
            if (!visit.getStatus().equals("Completed") || !visit.getPatientId().equalsIgnoreCase(r[1]) || !visit.getDoctorId().equalsIgnoreCase(r[2]))
                throw new ValidationException("Select a completed appointment for this patient and doctor.");
        }
        switch (module) {
            case DEPARTMENTS -> { requireRole(r[3], MedicalManager.class, "Medical manager"); }
            case DOCTOR_ASSIGNMENTS -> {
                requireRole(r[1], Doctor.class, "Doctor"); requireRole(r[2], MedicalManager.class, "Medical manager");
                String[] department = find(Module.DEPARTMENTS, r[3]);
                if (department == null) throw new ValidationException("Choose an existing department ID.");
                if (!department[3].equalsIgnoreCase(r[2])) throw new ValidationException("The selected medical manager must manage the selected department.");
                Doctor assignedDoctor = (Doctor) utils.UserOperations.searchById(new ArrayList<>(core.getUsers()), r[1]);
                if (writing && !assignedDoctor.getSpecialization().equalsIgnoreCase(department[2])) throw new ValidationException("The doctor's specialization must match the department specialty.");
            }
            case ASSETS -> { if (!List.of("Consultation room", "Clinic", "Ward", "Lab", "Imaging room").contains(r[2])) throw new ValidationException("Choose Consultation room, Clinic, Ward, Lab, or Imaging room."); if (!exists(Module.DEPARTMENTS, r[3])) throw new ValidationException("Choose an existing department ID."); if (writing) requireOption(r[4], "Asset status", "Available", "Unavailable", "Maintenance"); }
            case SHIFTS -> {
                date(r[3]); time(r[4]); time(r[5]);
                if (!time(r[4]).isBefore(time(r[5]))) throw new ValidationException("Shift end must be later than shift start.");
                requireRole(r[1], Doctor.class, "Doctor");
                String[] shiftDepartment = find(Module.DEPARTMENTS, r[2]);
                if (shiftDepartment == null) throw new ValidationException("Choose an existing department ID.");
                if (actor instanceof MedicalManager manager && !shiftDepartment[3].equalsIgnoreCase(manager.getUserId()))
                    throw new ValidationException("You can only roster doctors in departments you manage.");
                if (!hasDoctorAssignment(r[1], r[2])) throw new ValidationException("Assign the doctor to this department and manager before creating a shift.");
                for (int i = 0; i < data.get(module).size(); i++) if ((editingIndex == null || editingIndex != i)) {
                    String[] other = data.get(module).get(i);
                    if (other[1].equalsIgnoreCase(r[1]) && other[3].equals(r[3])
                            && time(r[4]).isBefore(time(other[5])) && time(other[4]).isBefore(time(r[5])))
                        throw new ValidationException("This doctor already has an overlapping shift on that date.");
                }
            }
            case ASSESSMENT_TYPES -> { double low = number(r[4], "Low limit"); double high = number(r[5], "High limit"); double fee = number(r[6], "Base fee"); if (high <= low) throw new ValidationException("High limit must be greater than low limit."); if (fee < 0) throw new ValidationException("Base fee cannot be negative."); }
            case ASSESSMENTS -> { requireRole(r[1], Patient.class, "Patient"); requireRole(r[2], Doctor.class, "Doctor"); date(r[4]); number(r[5], "Result"); }
            case PRESCRIPTIONS -> { requireRole(r[1], Patient.class, "Patient"); requireRole(r[2], Doctor.class, "Doctor"); date(r[3]); }
            case REQUESTS -> { requireRole(r[1], Patient.class, "Patient"); requireRole(r[2], Doctor.class, "Doctor"); date(r[3]); if (!List.of("Lab", "X-ray / Imaging").contains(r[4])) throw new ValidationException("Request type must be Lab or X-ray / Imaging."); if (writing) requireOption(r[6], "Request status", "Pending", "In progress", "Completed", "Cancelled"); }
            case FEEDBACK -> {
                requireRole(r[1], Patient.class, "Patient"); requireRole(r[2], Doctor.class, "Doctor"); date(r[4]);
                if (writing) {
                    validateFeedbackVisit(r);
                    List<String[]> feedback = data.get(module);
                    for (int i = 0; i < feedback.size(); i++) if ((editingIndex == null || editingIndex != i) && feedback.get(i)[3].equalsIgnoreCase(r[3]))
                        throw new ValidationException("Feedback has already been submitted for this appointment.");
                }
                int rating = parseInt(r[5]); if (rating < 1 || rating > 5) throw new ValidationException("Rating must be from 1 to 5.");
            }
            case INSURANCE -> {
                BigDecimal discount = decimal(r[2], "Discount", writing);
                if (discount.signum() < 0 || discount.compareTo(BigDecimal.valueOf(100)) > 0) throw new ValidationException("Insurance discount must be between 0 and 100 percent.");
                if (writing) {
                    if (r[0].equalsIgnoreCase("None") || r[1].equalsIgnoreCase("None")) throw new ValidationException("None is reserved for uninsured invoices.");
                    List<String[]> insurers = data.get(module);
                    for (int i = 0; i < insurers.size(); i++) if (editingIndex == null || editingIndex != i) {
                        String[] other = insurers.get(i);
                        if (other[0].equalsIgnoreCase(r[0]) || other[0].equalsIgnoreCase(r[1]) || other[1].equalsIgnoreCase(r[0]) || other[1].equalsIgnoreCase(r[1]))
                            throw new ValidationException("Insurance IDs and names must be unique.");
                    }
                }
            }
            case RATES -> { if (decimal(r[1], "Base rate", writing).signum() < 0) throw new ValidationException("Rate cannot be negative."); if (!exists(Module.DEPARTMENTS, r[0])) throw new ValidationException("Choose an existing department ID."); }
            case INVOICES -> {
                requireRole(r[1], Patient.class, "Patient"); requireRole(r[2], Doctor.class, "Doctor"); date(r[3]);
                if (decimal(r[5], "Gross amount", writing).signum() < 0) throw new ValidationException("Amount cannot be negative.");
                if (writing) {
                    requireOption(r[8], "Invoice status", "Open", "Paid", "Cancelled");
                    boolean retainedInsurance = editingIndex != null && data.get(module).get(editingIndex)[6].equalsIgnoreCase(r[6]);
                    if (!retainedInsurance && !r[6].equalsIgnoreCase("None") && findInsurance(r[6]) == null)
                        throw new ValidationException("Choose an accepted insurance network or enter None.");
                }
            }
        }
        String id = r[0];
        for (int i = 0; i < data.get(module).size(); i++) if ((editingIndex == null || editingIndex != i)
                && data.get(module).get(i)[0].equalsIgnoreCase(id)) throw new ValidationException("That ID already exists.");
    }

    private boolean visibleTo(Module module, String[] r, User viewer) {
        if (viewer instanceof MedicalManager manager) {
            if (module == Module.DEPARTMENTS) return r[3].equalsIgnoreCase(manager.getUserId());
            if (module == Module.SHIFTS) {
                String[] department = find(Module.DEPARTMENTS, r[2]);
                return department != null && department[3].equalsIgnoreCase(manager.getUserId());
            }
        }
        if (viewer instanceof Patient p) {
            if (module == Module.FEEDBACK || module == Module.ASSESSMENTS || module == Module.PRESCRIPTIONS || module == Module.INVOICES)
                return r[1].equalsIgnoreCase(p.getUserId());
        }
        if (viewer instanceof Doctor d) {
            if (module == Module.SHIFTS) return r[1].equalsIgnoreCase(d.getUserId());
            if (module == Module.ASSESSMENTS || module == Module.PRESCRIPTIONS || module == Module.REQUESTS)
                return r[2].equalsIgnoreCase(d.getUserId());
        }
        return true;
    }

    private ClinicalRecords.AssessmentType assessmentType(String id) {
        for (String[] r : data.get(Module.ASSESSMENT_TYPES)) if (r[0].equalsIgnoreCase(id))
            try { return new ClinicalRecords.AssessmentType(r[0], r[1], r[2], r[3], Double.parseDouble(r[4]), Double.parseDouble(r[5]), Double.parseDouble(r[6])); }
            catch (NumberFormatException ignored) { return null; }
        return null;
    }
    private String[] findInsurance(String idOrName) {
        if (idOrName.equalsIgnoreCase("None")) return null;
        String[] match = find(Module.INSURANCE, idOrName);
        if (match != null) return match;
        return data.get(Module.INSURANCE).stream().filter(row -> row[1].equalsIgnoreCase(idOrName)).findFirst().orElse(null);
    }
    private BigDecimal configuredConsultationRate(String doctorId) throws ValidationException {
        List<String> departments = data.get(Module.DOCTOR_ASSIGNMENTS).stream().filter(row -> row[1].equalsIgnoreCase(doctorId))
                .map(row -> row[3].toLowerCase(Locale.ROOT)).distinct().toList();
        if (departments.size() == 1) {
            String[] rate = find(Module.RATES, departments.getFirst());
            if (rate != null) return decimal(rate[1], "Base rate");
        }
        throw new ValidationException("Enter the invoice amount. Automatic rates require one assigned department with a configured rate.");
    }
    private boolean exists(Module module, String key) { return data.get(module).stream().anyMatch(row -> row[0].equalsIgnoreCase(key)); }
    private boolean hasDoctorAssignment(String doctorId, String departmentId) {
        return data.get(Module.DOCTOR_ASSIGNMENTS).stream().anyMatch(row -> row[1].equalsIgnoreCase(doctorId) && row[3].equalsIgnoreCase(departmentId));
    }
    private boolean referencesUser(Module module, String[] r, String id) {
        return switch (module) {
            case DEPARTMENTS -> r[3].equalsIgnoreCase(id);
            case DOCTOR_ASSIGNMENTS -> r[1].equalsIgnoreCase(id) || r[2].equalsIgnoreCase(id);
            case SHIFTS -> r[1].equalsIgnoreCase(id);
            case ASSESSMENTS, PRESCRIPTIONS, REQUESTS, FEEDBACK, INVOICES -> r[1].equalsIgnoreCase(id) || r[2].equalsIgnoreCase(id);
            default -> false;
        };
    }
    private boolean roleCompatible(Module module, String[] row, User updated) {
        return switch (module) {
            case DEPARTMENTS -> !row[3].equalsIgnoreCase(updated.getUserId()) || updated instanceof MedicalManager;
            case DOCTOR_ASSIGNMENTS -> {
                boolean doctorOk = !row[1].equalsIgnoreCase(updated.getUserId())
                        || (updated instanceof Doctor doctor && doctor.getSpecialization().equalsIgnoreCase(find(Module.DEPARTMENTS, row[3])[2]));
                boolean managerOk = !row[2].equalsIgnoreCase(updated.getUserId()) || updated instanceof MedicalManager;
                yield doctorOk && managerOk;
            }
            case SHIFTS -> !row[1].equalsIgnoreCase(updated.getUserId()) || updated instanceof Doctor;
            case ASSESSMENTS, PRESCRIPTIONS, REQUESTS, FEEDBACK, INVOICES ->
                    (!row[1].equalsIgnoreCase(updated.getUserId()) || updated instanceof Patient)
                            && (!row[2].equalsIgnoreCase(updated.getUserId()) || updated instanceof Doctor);
            default -> true;
        };
    }
    private void ensureNotReferenced(Module target, String key) throws ValidationException {
        for (Module module : Module.values()) for (String[] r : data.get(module)) {
            boolean used = switch (target) {
                case DEPARTMENTS -> (module == Module.DOCTOR_ASSIGNMENTS && r[3].equalsIgnoreCase(key)) || (module == Module.ASSETS && r[3].equalsIgnoreCase(key)) || (module == Module.SHIFTS && r[2].equalsIgnoreCase(key)) || (module == Module.RATES && r[0].equalsIgnoreCase(key));
                case DOCTOR_ASSIGNMENTS -> false;
                case ASSESSMENT_TYPES -> module == Module.ASSESSMENTS && r[3].equalsIgnoreCase(key);
                case INSURANCE -> module == Module.INVOICES && usesInsurance(r, find(Module.INSURANCE, key));
                default -> false;
            };
            if (used) throw new ValidationException("This record is referenced by " + module.title() + ". Remove or reassign those records first.");
        }
        if (target == Module.DOCTOR_ASSIGNMENTS) {
            String[] assignment = find(Module.DOCTOR_ASSIGNMENTS, key);
            if (assignment != null && data.get(Module.SHIFTS).stream().anyMatch(r -> r[1].equalsIgnoreCase(assignment[1]) && r[2].equalsIgnoreCase(assignment[3])))
                throw new ValidationException("This assignment is used by a doctor shift. Remove those shifts first.");
        }
        if (target == Module.SHIFTS && shiftHasUncoveredBookings(find(Module.SHIFTS, key), null))
            throw new ValidationException("Reschedule or cancel the affected bookings before deleting this shift.");
    }
    private void ensureUpdateReferences(Module module, String[] previous, String[] updated) throws ValidationException {
        if (module == Module.DEPARTMENTS) {
            boolean conflictingAssignment = data.get(Module.DOCTOR_ASSIGNMENTS).stream().anyMatch(r -> r[3].equalsIgnoreCase(previous[0])
                    && (!r[2].equalsIgnoreCase(updated[3]) || !matchesDoctorSpecialty(r[1], updated[2])));
            if (conflictingAssignment) throw new ValidationException("Update or remove this department's doctor assignments before changing its manager or specialty.");
        } else if (module == Module.DOCTOR_ASSIGNMENTS
                && data.get(Module.SHIFTS).stream().anyMatch(r -> r[1].equalsIgnoreCase(previous[1]) && r[2].equalsIgnoreCase(previous[3])
                && (!r[1].equalsIgnoreCase(updated[1]) || !r[2].equalsIgnoreCase(updated[3])))) {
            throw new ValidationException("Remove this doctor's shifts before changing the assignment.");
        }
        if (module == Module.SHIFTS && shiftHasUncoveredBookings(previous, updated))
            throw new ValidationException("Reschedule or cancel the affected bookings before changing this shift.");
        if (module == Module.INSURANCE && !previous[1].equalsIgnoreCase(updated[1])
                && data.get(Module.INVOICES).stream().anyMatch(row -> row[6].equalsIgnoreCase(previous[1]) && !row[6].equalsIgnoreCase(previous[0])))
            throw new ValidationException("A historical invoice refers to this insurance by name. Keep the existing name.");
        if (module == Module.INVOICES && previous[8].equalsIgnoreCase("Paid") && !java.util.Arrays.equals(previous, updated))
            throw new ValidationException("A paid invoice cannot be changed.");
    }

    private static boolean usesInsurance(String[] invoice, String[] insurance) {
        return insurance != null && !invoice[6].equalsIgnoreCase("None")
                && (invoice[6].equalsIgnoreCase(insurance[0]) || invoice[6].equalsIgnoreCase(insurance[1]));
    }

    private boolean shiftHasUncoveredBookings(String[] previous, String[] replacement) {
        LocalDateTime now = LocalDateTime.now();
        return core.getAppointments().stream().filter(a -> a.getStatus().equals("Booked") && appointmentTime(a).isAfter(now))
                .anyMatch(a -> shiftCovers(previous, a) && (replacement == null || !shiftCovers(replacement, a)));
    }

    private static boolean shiftCovers(String[] shift, Appointment appointment) {
        var start = appointmentTime(appointment);
        return shift[1].equalsIgnoreCase(appointment.getDoctorId()) && shift[3].equals(appointment.getDate())
                && !start.isBefore(start.toLocalDate().atTime(LocalTime.parse(shift[4])))
                && !start.plusMinutes(30).isAfter(start.toLocalDate().atTime(LocalTime.parse(shift[5])));
    }
    private boolean matchesDoctorSpecialty(String doctorId, String specialty) {
        User doctor = utils.UserOperations.searchById(new ArrayList<>(core.getUsers()), doctorId);
        return doctor instanceof Doctor d && d.getSpecialization().equalsIgnoreCase(specialty);
    }
    private void validateFeedbackVisit(String[] row) throws ValidationException {
        boolean matchingVisit = core.getAppointments().stream().anyMatch(a -> a.getAppointmentId().equalsIgnoreCase(row[3])
                && a.getPatientId().equalsIgnoreCase(row[1]) && a.getDoctorId().equalsIgnoreCase(row[2]) && a.getDate().equals(row[4])
                && "Completed".equals(a.getStatus()));
        if (!matchingVisit) throw new ValidationException("Feedback must refer to a completed appointment for this patient and doctor.");
    }
    private void validateLoadedData() throws IOException {
        for (Module module : Module.values()) {
            List<String[]> rows = data.get(module);
            for (int i = 0; i < rows.size(); i++) {
                try { validate(module, rows.get(i), null, i); }
                catch (ValidationException ex) { throw new IOException("Invalid data in " + module.file + ": " + ex.getMessage(), ex); }
            }
        }
        java.util.HashSet<String> userIds = new java.util.HashSet<>(), usernames = new java.util.HashSet<>();
        for (String[] account : accounts) {
            if (utils.UserOperations.searchById(new ArrayList<>(core.getUsers()), account[0]) == null
                    || !userIds.add(account[0].toLowerCase(Locale.ROOT))
                    || !usernames.add(account[1].toLowerCase(Locale.ROOT))) throw new IOException("Invalid or duplicate login account in accounts.txt.");
        }
    }
    private String[] find(Module module, String key) {
        for (String[] row : data.get(module)) if (row[0].equalsIgnoreCase(key)) return row;
        return null;
    }
    private void requireRole(String id, Class<?> role, String label) throws ValidationException {
        User found = utils.UserOperations.searchById(new ArrayList<>(core.getUsers()), id);
        if (!role.isInstance(found)) throw new ValidationException(label + " ID must match an existing " + label.toLowerCase(Locale.ROOT) + ".");
    }
    private void persist(Module module) throws IOException { repository.saveRows(module.file, module.fields, data.get(module)); }
    private static String nextId(String prefix, List<String[]> rows) {
        int candidate = 1;
        while (true) {
            String id = prefix + String.format(Locale.ROOT, "%03d", candidate++);
            if (rows.stream().noneMatch(row -> row[0].equalsIgnoreCase(id))) return id;
        }
    }
    private static double number(String value, String label) throws ValidationException {
        try { double parsed = Double.parseDouble(value); if (!Double.isFinite(parsed)) throw new NumberFormatException(); return parsed; }
        catch (NumberFormatException ex) { throw new ValidationException(label + " must be a finite number."); }
    }
    private static BigDecimal decimal(String value, String label) throws ValidationException {
        return decimal(value, label, true);
    }
    private static BigDecimal decimal(String value, String label, boolean writing) throws ValidationException {
        try {
            if (writing && !value.matches("-?[0-9]{1,18}(?:\\.[0-9]{1,8})?")) throw new NumberFormatException();
            BigDecimal parsed = new BigDecimal(value);
            if (parsed.scale() < -350 || parsed.scale() > 350) throw new NumberFormatException();
            return parsed;
        } catch (NumberFormatException ex) { throw new ValidationException(label + " must be a decimal number."); }
    }
    private static BigDecimal money(String value) { try { return new BigDecimal(value); } catch (NumberFormatException ex) { return BigDecimal.ZERO; } }
    private static String formatMoney(BigDecimal value) { return value.setScale(2, RoundingMode.HALF_UP).toPlainString(); }
    private static void requireOption(String value, String label, String... options) throws ValidationException {
        if (!List.of(options).contains(value)) throw new ValidationException(label + " must be one of: " + String.join(", ", options) + ".");
    }
    private static int parseInt(String value) { try { return Integer.parseInt(value); } catch (RuntimeException ex) { return 0; } }
    private static LocalDate date(String value) throws ValidationException { try { return LocalDate.parse(value); } catch (DateTimeParseException ex) { throw new ValidationException("Date must use YYYY-MM-DD."); } }
    private static LocalTime time(String value) throws ValidationException {
        if (value == null || !value.matches("(?:[01]\\d|2[0-3]):[0-5]\\d")) throw new ValidationException("Time must use HH:MM.");
        try { return LocalTime.parse(value); } catch (DateTimeParseException ex) { throw new ValidationException("Time must use HH:MM."); }
    }
}
