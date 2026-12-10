package utils;

import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import models.AdminStaff;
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
        ASSESSMENTS("assessments.txt", "Medical assessments", "ID", "Patient ID", "Doctor ID", "Type ID", "Date", "Result", "Notes", "Grade", "Charge"),
        PRESCRIPTIONS("prescriptions.txt", "Prescriptions", "ID", "Patient ID", "Doctor ID", "Date", "Medication", "Dosage", "Instructions"),
        REQUESTS("service_requests.txt", "Lab / imaging requests", "ID", "Patient ID", "Doctor ID", "Date", "Type", "Description", "Status"),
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
    }

    private final HospitalService core;
    private final TextFileRepository repository;
    private final Map<Module, ArrayList<String[]>> data = new EnumMap<>(Module.class);
    private ArrayList<String[]> accounts;

    public HospitalFeatureService(HospitalService core, TextFileRepository repository) throws IOException {
        this.core = core; this.repository = repository;
        for (Module module : Module.values()) data.put(module, new ArrayList<>(repository.loadRows(module.file, module.fields.length)));
        accounts = new ArrayList<>(repository.loadRows("accounts.txt", 4));
        validateLoadedData();
    }

    public boolean needsFirstAdministrator() {
        return accounts.stream().noneMatch(account -> utils.UserOperations.searchById(new ArrayList<>(core.getUsers()), account[0]) instanceof AdminStaff);
    }

    public void createFirstAdministrator(String id, String name, String email, String phone,
                                         String username, char[] password) throws IOException, ValidationException {
        if (!needsFirstAdministrator()) throw new ValidationException("An administrator account already exists.");
        if (password.length < 8) throw new ValidationException("Password must contain at least 8 characters.");
        User admin = utils.UserOperations.searchById(new ArrayList<>(core.getUsers()), id.trim());
        boolean created = admin == null;
        if (created) {
            admin = new AdminStaff(id.trim(), name.trim(), email.trim(), phone.trim());
            core.addUser(admin);
        }
        if (!(admin instanceof AdminStaff)) throw new ValidationException("The selected ID belongs to a non-administrator user.");
        try { addAccount(admin.getUserId(), username, password); }
        catch (IOException | ValidationException ex) {
            if (created) try { core.deleteUser(admin.getUserId()); } catch (Exception ignored) { }
            throw ex;
        }
    }

    public void registerPatient(String id, String name, String email, String phone, String dob, String mrn,
                                String username, char[] password) throws IOException, ValidationException {
        if (password.length < 8) throw new ValidationException("Password must contain at least 8 characters.");
        Patient patient = new Patient(id.trim(), name.trim(), email.trim(), phone.trim(), dob.trim(), mrn.trim());
        core.addUser(patient);
        try { addAccount(patient.getUserId(), username, password); }
        catch (IOException | ValidationException ex) {
            try { core.deleteUser(patient.getUserId()); } catch (Exception ignored) { }
            throw ex;
        }
    }

    public User authenticate(String username, char[] password) {
        if (username == null) return null;
        for (String[] account : accounts) {
            if (account[1].equalsIgnoreCase(username.trim()) && PasswordSecurity.verify(password, account[2], account[3]))
                return utils.UserOperations.searchById(new ArrayList<>(core.getUsers()), account[0]);
        }
        return null;
    }

    public void createLoginForUser(String userId, String username, char[] password) throws ValidationException, IOException {
        if (utils.UserOperations.searchById(new ArrayList<>(core.getUsers()), userId) == null)
            throw new ValidationException("Create the user record before creating its login.");
        addAccount(userId, username, password);
    }
    
    public boolean hasLogin(String userId) {
        return accounts.stream().anyMatch(account -> account[0].equalsIgnoreCase(userId));
    }

    public void updateUser(User updated) throws IOException, ValidationException {
        User existing = utils.UserOperations.searchById(new ArrayList<>(core.getUsers()), updated.getUserId());
        if (existing == null) throw new ValidationException("User was not found.");
        if (existing instanceof AdminStaff && !(updated instanceof AdminStaff)
                && core.getUsers().stream().filter(AdminStaff.class::isInstance).count() <= 1)
            throw new ValidationException("The last administrator cannot be changed to another role.");
        for (Module module : Module.values()) for (String[] row : data.get(module)) {
            if (referencesUser(module, row, updated.getUserId()) && !roleCompatible(module, row, updated))
                throw new ValidationException("This user is referenced by " + module.title() + " and must keep the required role.");
        }
        core.updateUser(updated);
    }

    private void addAccount(String userId, String username, char[] password) throws ValidationException, IOException {
        String normalized = username == null ? "" : username.trim();
        if (normalized.isBlank()) throw new ValidationException("Username is required.");
        if (password.length < 8) throw new ValidationException("Password must contain at least 8 characters.");
        for (String[] account : accounts) {
            if (account[0].equalsIgnoreCase(userId)) throw new ValidationException("This user already has a login.");
            if (account[1].equalsIgnoreCase(normalized)) throw new ValidationException("That username is already in use.");
        }
        PasswordSecurity.Hash hash = PasswordSecurity.hash(password);
        accounts.add(new String[]{userId, normalized, hash.salt(), hash.value()});
        try { persistAccounts(); } catch (IOException ex) { accounts.remove(accounts.size() - 1); throw ex; }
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
        String[] row = normalize(module, input, actor, true);
        validate(module, row, actor, null);
        data.get(module).add(row);
        try { persist(module); } catch (IOException ex) { data.get(module).remove(row); throw ex; }
    }

    public void update(Module module, int index, String[] input, User actor) throws IOException, ValidationException {
        if (!canEdit(module, actor)) throw new ValidationException("Your role cannot edit records in this section.");
        ArrayList<String[]> rows = data.get(module);
        if (index < 0 || index >= rows.size()) throw new ValidationException("Record was not found.");
        if (!withinManagerScope(module, rows.get(index), actor)) throw new ValidationException("You can only edit records in your managed departments.");
        String[] row = normalize(module, input, actor, false);
        validate(module, row, actor, index);
        ensureUpdateReferences(module, rows.get(index), row);
        String[] previous = rows.set(index, row);
        try { persist(module); } catch (IOException ex) { rows.set(index, previous); throw ex; }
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
        if (!withinManagerScope(module, rows.get(index), actor)) throw new ValidationException("You can only delete records in your managed departments.");
        String[] removed = rows.remove(index);
        try { persist(module); } catch (IOException ex) { rows.add(index, removed); throw ex; }
    }

    public void deleteByKey(Module module, String key, User actor) throws IOException, ValidationException {
        if (!canEdit(module, actor)) throw new ValidationException("Your role cannot delete records in this section.");
        int index = findIndex(module, key);
        if (index < 0) throw new ValidationException("Record was not found.");
        ensureNotReferenced(module, key);
        delete(module, index, actor);
    }

    public void deleteUser(String userId) throws IOException, ValidationException {
        User target = utils.UserOperations.searchById(new ArrayList<>(core.getUsers()), userId);
        if (target instanceof AdminStaff && core.getUsers().stream().filter(AdminStaff.class::isInstance).count() <= 1)
            throw new ValidationException("The last administrator account cannot be deleted.");
        for (Module module : Module.values()) for (String[] row : data.get(module)) {
            if (referencesUser(module, row, userId)) throw new ValidationException("This user is linked to " + module.title() + ". Remove or reassign those records first.");
        }
        ArrayList<String[]> removed = new ArrayList<>();
        for (int i = accounts.size() - 1; i >= 0; i--) if (accounts.get(i)[0].equalsIgnoreCase(userId)) removed.add(accounts.remove(i));
        try { persistAccounts(); core.deleteUser(userId); }
        catch (IOException | ValidationException ex) {
            accounts.addAll(removed); try { persistAccounts(); } catch (IOException ignored) { }
            throw ex;
        }
    }

    private int findIndex(Module module, String key) {
        for (int i = 0; i < data.get(module).size(); i++) if (data.get(module).get(i)[0].equalsIgnoreCase(key)) return i;
        return -1;
    }

    public List<String[]> reportRows() {
        double billed = data.get(Module.INVOICES).stream().mapToDouble(r -> parseMoney(r[5]) - parseMoney(r[7])).sum();
        double averageRating = data.get(Module.FEEDBACK).stream().mapToInt(r -> parseInt(r[5])).average().orElse(0);
        long pending = data.get(Module.REQUESTS).stream().filter(r -> "Pending".equalsIgnoreCase(r[6])).count();
        return List.of(new String[]{"Registered users", Integer.toString(core.getUsers().size())},
                new String[]{"Appointments", Integer.toString(core.getAppointments().size())},
                new String[]{"Departments", Integer.toString(data.get(Module.DEPARTMENTS).size())},
                new String[]{"Assessments", Integer.toString(data.get(Module.ASSESSMENTS).size())},
                new String[]{"Prescriptions", Integer.toString(data.get(Module.PRESCRIPTIONS).size())},
                new String[]{"Pending lab / imaging requests", Long.toString(pending)},
                new String[]{"Net invoiced revenue", String.format(Locale.ROOT, "%.2f", billed)},
                new String[]{"Average feedback rating", String.format(Locale.ROOT, "%.2f / 5", averageRating)});
    }

    /** Lists free 30-minute slots within configured roster shifts for a patient and doctor. */
    public List<String> getAvailableSlots(String doctorId, String patientId, String date) throws ValidationException {
        return getAvailableSlots(doctorId, patientId, date, "");
    }

    public List<String> getAvailableSlots(String doctorId, String patientId, String date, String excludeAppointmentId) throws ValidationException {
        LocalDate target = date(date);
        ArrayList<String> slots = new ArrayList<>();
        for (String[] shift : data.get(Module.SHIFTS)) {
            if (!shift[1].equalsIgnoreCase(doctorId) || !shift[3].equals(target.toString())) continue;
            try {
                LocalTime start = LocalTime.parse(shift[4]), end = LocalTime.parse(shift[5]);
                for (LocalTime slot = start; !slot.plusMinutes(30).isAfter(end); slot = slot.plusMinutes(30)) {
                    LocalTime candidate = slot;
                    boolean occupied = core.getAppointments().stream().filter(a -> !a.getAppointmentId().equalsIgnoreCase(excludeAppointmentId))
                            .filter(a -> "Booked".equals(a.getStatus()) && a.getDate().equals(target.toString()))
                            .filter(a -> a.getDoctorId().equalsIgnoreCase(doctorId) || a.getPatientId().equalsIgnoreCase(patientId))
                            .anyMatch(a -> { try { LocalTime existing = LocalTime.parse(a.getTime()); return slotOverlaps(candidate, existing); } catch (RuntimeException ex) { return false; } });
                    if (!occupied && !slots.contains(candidate.toString())) slots.add(candidate.toString());
                }
            } catch (RuntimeException ignored) { }
        }
        return List.copyOf(slots);
    }

    private static boolean slotOverlaps(LocalTime first, LocalTime second) {
        LocalTime firstEnd = first.plusMinutes(30), secondEnd = second.plusMinutes(30);
        return first.isBefore(secondEnd) && second.isBefore(firstEnd);
    }

    private String[] normalize(Module module, String[] input, User actor, boolean isNew) throws ValidationException {
        if (input == null || input.length != module.fields.length) throw new ValidationException("The form has an incorrect number of fields.");
        String[] row = input.clone();
        for (int i = 0; i < row.length; i++) row[i] = row[i] == null ? "" : row[i].trim();
        if (actor instanceof Patient patient) {
            if (module == Module.FEEDBACK && isNew) row[0] = nextId("FB", data.get(module));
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
            double charge = type.baseFee() * (grade.equals("Within range") ? 1 : 1.25);
            row[7] = grade; row[8] = String.format(Locale.ROOT, "%.2f", charge);
        }
        if (module == Module.INVOICES) {
            double gross = parseMoney(row[5]);
            if (row[5].isBlank()) {
                gross = configuredConsultationRate(row[2]);
                if (gross <= 0) throw new ValidationException("Enter an invoice amount or configure a consultation rate for the doctor's department.");
                row[5] = String.format(Locale.ROOT, "%.2f", gross);
            }
            double discountRate = insuranceDiscount(row[6]);
            row[7] = String.format(Locale.ROOT, "%.2f", gross * discountRate / 100.0);
        }
        return row;
    }

    private void validate(Module module, String[] r, User actor, Integer editingIndex) throws ValidationException {
        for (int i = 0; i < r.length; i++) if (r[i].isBlank() && !(module == Module.ASSESSMENTS && i == 6))
            throw new ValidationException(module.fields[i] + " is required.");
        switch (module) {
            case DEPARTMENTS -> { requireRole(r[3], MedicalManager.class, "Medical manager"); }
            case DOCTOR_ASSIGNMENTS -> {
                requireRole(r[1], Doctor.class, "Doctor"); requireRole(r[2], MedicalManager.class, "Medical manager");
                String[] department = find(Module.DEPARTMENTS, r[3]);
                if (department == null) throw new ValidationException("Choose an existing department ID.");
                if (!department[3].equalsIgnoreCase(r[2])) throw new ValidationException("The selected medical manager must manage the selected department.");
                Doctor assignedDoctor = (Doctor) utils.UserOperations.searchById(new ArrayList<>(core.getUsers()), r[1]);
                if (!assignedDoctor.getSpecialization().equalsIgnoreCase(department[2])) throw new ValidationException("The doctor's specialization must match the department specialty.");
            }
            case ASSETS -> { if (!List.of("Consultation room", "Clinic", "Ward", "Lab", "Imaging room").contains(r[2])) throw new ValidationException("Choose Consultation room, Clinic, Ward, Lab, or Imaging room."); if (!exists(Module.DEPARTMENTS, r[3])) throw new ValidationException("Choose an existing department ID."); }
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
            case REQUESTS -> { requireRole(r[1], Patient.class, "Patient"); requireRole(r[2], Doctor.class, "Doctor"); date(r[3]); if (!List.of("Lab", "X-ray / Imaging").contains(r[4])) throw new ValidationException("Request type must be Lab or X-ray / Imaging."); }
            case FEEDBACK -> { requireRole(r[1], Patient.class, "Patient"); requireRole(r[2], Doctor.class, "Doctor"); date(r[4]); validateFeedbackVisit(r); int rating = parseInt(r[5]); if (rating < 1 || rating > 5) throw new ValidationException("Rating must be from 1 to 5."); }
            case INSURANCE -> { if (number(r[2], "Discount") < 0 || number(r[2], "Discount") > 100) throw new ValidationException("Insurance discount must be between 0 and 100 percent."); }
            case RATES -> { if (number(r[1], "Base rate") < 0) throw new ValidationException("Rate cannot be negative."); if (!exists(Module.DEPARTMENTS, r[0])) throw new ValidationException("Choose an existing department ID."); }
            case INVOICES -> { requireRole(r[1], Patient.class, "Patient"); requireRole(r[2], Doctor.class, "Doctor"); date(r[3]); if (number(r[5], "Gross amount") < 0) throw new ValidationException("Amount cannot be negative."); if (!r[6].equalsIgnoreCase("None") && !insuranceExists(r[6])) throw new ValidationException("Choose an accepted insurance network or enter None."); }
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

    private boolean withinManagerScope(Module module, String[] row, User actor) {
        if (!(actor instanceof MedicalManager manager)) return true;
        if (module == Module.DEPARTMENTS) return row[3].equalsIgnoreCase(manager.getUserId());
        if (module == Module.SHIFTS) {
            String[] department = find(Module.DEPARTMENTS, row[2]);
            return department != null && department[3].equalsIgnoreCase(manager.getUserId());
        }
        return false;
    }

    private ClinicalRecords.AssessmentType assessmentType(String id) {
        for (String[] r : data.get(Module.ASSESSMENT_TYPES)) if (r[0].equalsIgnoreCase(id))
            try { return new ClinicalRecords.AssessmentType(r[0], r[1], r[2], r[3], Double.parseDouble(r[4]), Double.parseDouble(r[5]), Double.parseDouble(r[6])); }
            catch (NumberFormatException ignored) { return null; }
        return null;
    }
    private double insuranceDiscount(String idOrName) {
        for (String[] r : data.get(Module.INSURANCE)) if (r[0].equalsIgnoreCase(idOrName) || r[1].equalsIgnoreCase(idOrName)) return parseMoney(r[2]);
        return 0;
    }
    private boolean insuranceExists(String idOrName) { return data.get(Module.INSURANCE).stream().anyMatch(r -> r[0].equalsIgnoreCase(idOrName) || r[1].equalsIgnoreCase(idOrName)); }
    private double configuredConsultationRate(String doctorId) {
        User doctor = utils.UserOperations.searchById(new ArrayList<>(core.getUsers()), doctorId);
        if (!(doctor instanceof Doctor d)) return 0;
        for (String[] dept : data.get(Module.DEPARTMENTS)) if (dept[2].equalsIgnoreCase(d.getSpecialization()) || dept[1].equalsIgnoreCase(d.getSpecialization()))
            for (String[] rate : data.get(Module.RATES)) if (rate[0].equalsIgnoreCase(dept[0])) return parseMoney(rate[1]);
        return 0;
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
                        || (updated instanceof Doctor && matchesDoctorSpecialty(updated.getUserId(), find(Module.DEPARTMENTS, row[3])[2]));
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
                case INSURANCE -> module == Module.INVOICES && r[6].equalsIgnoreCase(key);
                default -> false;
            };
            if (used) throw new ValidationException("This record is referenced by " + module.title() + ". Remove or reassign those records first.");
        }
        if (target == Module.DOCTOR_ASSIGNMENTS) {
            String[] assignment = find(Module.DOCTOR_ASSIGNMENTS, key);
            if (assignment != null && data.get(Module.SHIFTS).stream().anyMatch(r -> r[1].equalsIgnoreCase(assignment[1]) && r[2].equalsIgnoreCase(assignment[3])))
                throw new ValidationException("This assignment is used by a doctor shift. Remove those shifts first.");
        }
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
    private void persistAccounts() throws IOException { repository.saveRows("accounts.txt", new String[]{"User ID", "Username", "Salt", "Hash"}, accounts); }
    private static String nextId(String prefix, List<String[]> rows) {
        int candidate = 1;
        while (true) {
            String id = prefix + String.format("%03d", candidate++);
            if (rows.stream().noneMatch(row -> row[0].equalsIgnoreCase(id))) return id;
        }
    }
    private static double number(String value, String label) throws ValidationException {
        try { double parsed = Double.parseDouble(value); if (!Double.isFinite(parsed)) throw new NumberFormatException(); return parsed; }
        catch (NumberFormatException ex) { throw new ValidationException(label + " must be a finite number."); }
    }
    private static double parseMoney(String value) { try { return Double.parseDouble(value); } catch (RuntimeException ex) { return 0; } }
    private static int parseInt(String value) { try { return Integer.parseInt(value); } catch (RuntimeException ex) { return 0; } }
    private static LocalDate date(String value) throws ValidationException { try { return LocalDate.parse(value); } catch (DateTimeParseException ex) { throw new ValidationException("Date must use YYYY-MM-DD."); } }
    private static LocalTime time(String value) throws ValidationException {
        if (value == null || !value.matches("(?:[01]\\d|2[0-3]):[0-5]\\d")) throw new ValidationException("Time must use HH:MM.");
        try { return LocalTime.parse(value); } catch (DateTimeParseException ex) { throw new ValidationException("Time must use HH:MM."); }
    }
}
