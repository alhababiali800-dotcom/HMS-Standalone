package utils;

import models.AdminStaff;
import models.Appointment;
import models.Doctor;
import models.MedicalManager;
import models.Patient;
import models.User;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Coordinates validation, in-memory domain objects, and durable text storage. */
public class HospitalService {
    private final HospitalDataRepository repository;
    private final ArrayList<User> users;
    private final ArrayList<Appointment> appointments;

    public HospitalService(Path dataDirectory) throws IOException {
        this(new TextFileRepository(dataDirectory));
    }

    public HospitalService(HospitalDataRepository repository) throws IOException {
        this.repository = java.util.Objects.requireNonNull(repository);
        users = repository.loadUsers();
        appointments = repository.loadAppointments();
        validateLoadedData();
    }

    public List<User> getUsers() {
        ArrayList<User> copy = new ArrayList<>(users);
        copy.sort(Comparator.comparing(User::getName, String.CASE_INSENSITIVE_ORDER));
        return List.copyOf(copy);
    }

    public List<Appointment> getAppointments() {
        ArrayList<Appointment> copy = new ArrayList<>(appointments);
        AppointmentOperations.sortByDateTime(copy);
        return List.copyOf(copy);
    }

    public void addUser(User user) throws ValidationException, IOException {
        addUser(user, null);
    }

    void addUser(User user, List<String[]> accounts) throws ValidationException, IOException {
        validateUser(user);
        validateContactDetails(user, null);
        if (UserOperations.searchById(users, user.getUserId()) != null) {
            throw new ValidationException("A user with this ID already exists.");
        }
        users.add(user);
        try { persistUsers(accounts); } catch (IOException ex) { users.remove(user); throw ex; }
    }

    public void updateUser(User user) throws ValidationException, IOException {
        validateUser(user);
        int index = userIndex(user.getUserId());
        if (index < 0) throw new ValidationException("User was not found.");
        validateContactDetails(user, users.get(index));
        for (Appointment appointment : appointments) {
            if (appointment.getPatientId().equalsIgnoreCase(user.getUserId()) && !(user instanceof Patient))
                throw new ValidationException("A user with appointments as a patient must remain a patient.");
            if (appointment.getDoctorId().equalsIgnoreCase(user.getUserId()) && !(user instanceof Doctor))
                throw new ValidationException("A user with appointments as a doctor must remain a doctor.");
        }
        User previous = users.set(index, user);
        try { persistUsers(null); } catch (IOException ex) { users.set(index, previous); throw ex; }
    }

    public void deleteUser(String userId) throws ValidationException, IOException {
        deleteUser(userId, null);
    }

    void deleteUser(String userId, List<String[]> accounts) throws ValidationException, IOException {
        int index = userIndex(userId);
        if (index < 0) throw new ValidationException("User was not found.");
        for (Appointment appointment : appointments) {
            if (appointment.getPatientId().equalsIgnoreCase(userId)
                    || appointment.getDoctorId().equalsIgnoreCase(userId)) {
                throw new ValidationException("This user is linked to an appointment. Delete or reassign that appointment first.");
            }
        }
        User removed = users.remove(index);
        try {
            persistUsers(accounts);
        } catch (IOException ex) {
            users.add(index, removed);
            throw ex;
        }
    }

    void saveAccounts(List<String[]> accounts) throws IOException { persistUsers(accounts); }

    public String nextAppointmentId() {
        int candidate = 1;
        while (true) {
            String id = String.format(Locale.ROOT, "AP%03d", candidate++);
            if (appointmentIndex(id) < 0) return id;
        }
    }

    public void addAppointment(Appointment appointment) throws ValidationException, IOException {
        validateAppointment(appointment);
        ensureFutureBooking(appointment);
        if (AppointmentOperations.searchById(appointments, appointment.getAppointmentId()) != null) {
            throw new ValidationException("An appointment with this ID already exists.");
        }
        appointments.add(appointment);
        try {
            persistAppointments();
        } catch (IOException ex) {
            appointments.remove(appointment);
            throw ex;
        }
    }

    public void updateAppointment(Appointment appointment) throws ValidationException, IOException {
        validateAppointment(appointment);
        int index = appointmentIndex(appointment.getAppointmentId());
        if (index < 0) throw new ValidationException("Appointment was not found.");
        Appointment current = appointments.get(index);
        if ("Completed".equals(current.getStatus())) throw new ValidationException("A completed appointment cannot be changed.");
        boolean bookingChanged = "Booked".equals(appointment.getStatus()) && (!"Booked".equals(current.getStatus())
                || !current.getDate().equals(appointment.getDate()) || !current.getTime().equals(appointment.getTime()));
        if (bookingChanged) ensureFutureBooking(appointment);
        Appointment previous = appointments.set(index, appointment);
        try {
            persistAppointments();
        } catch (IOException ex) {
            appointments.set(index, previous);
            throw ex;
        }
    }

    public void deleteAppointment(String appointmentId) throws ValidationException, IOException {
        int index = appointmentIndex(appointmentId);
        if (index < 0) throw new ValidationException("Appointment was not found.");
        if ("Completed".equals(appointments.get(index).getStatus())) throw new ValidationException("A completed appointment must be retained.");
        Appointment removed = appointments.remove(index);
        try {
            persistAppointments();
        } catch (IOException ex) {
            appointments.add(index, removed);
            throw ex;
        }
    }

    public static User createUser(String role, String id, String name, String email, String phone,
                                  String detailOne, String detailTwo) throws ValidationException {
        required(id, "User ID"); required(name, "Name"); required(email, "Email"); required(phone, "Phone number");
        String normalizedRole = role.trim().toLowerCase(Locale.ROOT);
        return switch (normalizedRole) {
            case "patient" -> new Patient(id.trim(), name.trim(), email.trim(), phone.trim(),
                    requiredValue(detailOne, "Date of birth"), requiredValue(detailTwo, "Medical record number"));
            case "doctor" -> new Doctor(id.trim(), name.trim(), email.trim(), phone.trim(),
                    requiredValue(detailOne, "Specialization"), requiredValue(detailTwo, "License number"));
            case "administrative staff" -> new AdminStaff(id.trim(), name.trim(), email.trim(), phone.trim());
            case "medical manager" -> new MedicalManager(id.trim(), name.trim(), email.trim(), phone.trim(),
                    requiredValue(detailOne, "Department"));
            default -> throw new ValidationException("Choose a valid user role.");
        };
    }

    public static String[] userDetails(User user) {
        if (user instanceof Patient patient) return new String[]{patient.getDateOfBirth(), patient.getMedicalRecordNumber()};
        if (user instanceof Doctor doctor) return new String[]{doctor.getSpecialization(), doctor.getLicenseNumber()};
        if (user instanceof MedicalManager manager) return new String[]{manager.getDepartment(), ""};
        return new String[]{"", ""};
    }

    private void validateUser(User user) throws ValidationException {
        required(user.getUserId(), "User ID"); required(user.getName(), "Name");
        required(user.getEmail(), "Email"); required(user.getPhoneNumber(), "Phone number");
        if (!user.getEmail().matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$"))
            throw new ValidationException("Enter a valid email address.");
        if (!user.getPhoneNumber().matches("[+0-9() .-]{7,20}"))
            throw new ValidationException("Enter a valid phone number (7–20 characters, using digits and common phone symbols).");
        if (user instanceof Patient patient) {
            try { LocalDate.parse(patient.getDateOfBirth()); }
            catch (DateTimeParseException ex) { throw new ValidationException("Date of birth must use YYYY-MM-DD."); }
            required(patient.getMedicalRecordNumber(), "Medical record number");
        } else if (user instanceof Doctor doctor) {
            required(doctor.getSpecialization(), "Specialization"); required(doctor.getLicenseNumber(), "License number");
        } else if (user instanceof MedicalManager manager) required(manager.getDepartment(), "Department");
    }

    private void validateContactDetails(User user, User previous) throws ValidationException {
        if ((previous == null || !previous.getPhoneNumber().equals(user.getPhoneNumber()))
                && user.getPhoneNumber().replaceAll("[^0-9]", "").length() < 7)
            throw new ValidationException("Phone number must contain at least seven digits.");
        if (user instanceof Patient patient) {
            Patient before = previous instanceof Patient other ? other : null;
            if ((before == null || !before.getDateOfBirth().equals(patient.getDateOfBirth()))
                    && LocalDate.parse(patient.getDateOfBirth()).isAfter(LocalDate.now()))
                throw new ValidationException("Date of birth cannot be in the future.");
            if ((before == null || !before.getMedicalRecordNumber().equalsIgnoreCase(patient.getMedicalRecordNumber()))
                    && users.stream().anyMatch(existing -> existing instanceof Patient other
                    && !other.getUserId().equalsIgnoreCase(patient.getUserId())
                    && other.getMedicalRecordNumber().trim().equalsIgnoreCase(patient.getMedicalRecordNumber().trim())))
                throw new ValidationException("That medical record number is already in use.");
        }
    }

    private void validateAppointment(Appointment appointment) throws ValidationException {
        required(appointment.getAppointmentId(), "Appointment ID");
        required(appointment.getPatientId(), "Patient ID"); required(appointment.getDoctorId(), "Doctor ID");
        User patient = UserOperations.searchById(users, appointment.getPatientId());
        User doctor = UserOperations.searchById(users, appointment.getDoctorId());
        if (!(patient instanceof Patient)) throw new ValidationException("Patient ID must belong to an existing patient.");
        if (!(doctor instanceof Doctor)) throw new ValidationException("Doctor ID must belong to an existing doctor.");
        LocalDate appointmentDate;
        try { appointmentDate = LocalDate.parse(appointment.getDate()); }
        catch (DateTimeParseException ex) { throw new ValidationException("Appointment date must use YYYY-MM-DD."); }
        if (!appointment.getTime().matches("(?:[01]\\d|2[0-3]):[0-5]\\d"))
            throw new ValidationException("Appointment time must use HH:MM (24-hour time).");
        LocalTime appointmentTime;
        try { appointmentTime = LocalTime.parse(appointment.getTime()); }
        catch (DateTimeParseException ex) { throw new ValidationException("Appointment time must use HH:MM (24-hour time)."); }
        required(appointment.getStatus(), "Status");
        if (!List.of("Booked", "Completed", "Cancelled").contains(appointment.getStatus()))
            throw new ValidationException("Status must be Booked, Completed, or Cancelled.");
        for (Appointment existing : appointments) {
            if (!existing.getAppointmentId().equalsIgnoreCase(appointment.getAppointmentId())
                    && "Booked".equals(existing.getStatus()) && "Booked".equals(appointment.getStatus())
                    && (existing.getDoctorId().equalsIgnoreCase(appointment.getDoctorId())
                    || existing.getPatientId().equalsIgnoreCase(appointment.getPatientId()))) {
                LocalDateTime start = LocalDateTime.of(appointmentDate, appointmentTime);
                LocalDateTime other = LocalDateTime.of(LocalDate.parse(existing.getDate()), LocalTime.parse(existing.getTime()));
                if (start.isBefore(other.plusMinutes(30)) && other.isBefore(start.plusMinutes(30)))
                    throw new ValidationException("This patient or doctor already has a booked appointment during that 30-minute slot.");
            }
        }
    }

    private void validateLoadedData() throws IOException {
        java.util.HashSet<String> userIds = new java.util.HashSet<>();
        for (User user : users) {
            if (!userIds.add(user.getUserId().toLowerCase(Locale.ROOT))) throw new IOException("Duplicate user ID in users.txt: " + user.getUserId());
            try { validateUser(user); } catch (ValidationException ex) { throw new IOException("Invalid user data: " + ex.getMessage(), ex); }
        }
        java.util.HashSet<String> appointmentIds = new java.util.HashSet<>();
        for (Appointment appointment : appointments) {
            if (!appointmentIds.add(appointment.getAppointmentId().toLowerCase(Locale.ROOT))) throw new IOException("Duplicate appointment ID in appointments.txt: " + appointment.getAppointmentId());
            try { validateAppointment(appointment); } catch (ValidationException ex) { throw new IOException("Invalid appointment data: " + ex.getMessage(), ex); }
        }
    }

    private int userIndex(String id) {
        for (int i = 0; i < users.size(); i++) if (users.get(i).getUserId().equalsIgnoreCase(id)) return i;
        return -1;
    }
    private int appointmentIndex(String id) {
        for (int i = 0; i < appointments.size(); i++) if (appointments.get(i).getAppointmentId().equalsIgnoreCase(id)) return i;
        return -1;
    }
    private void persistUsers(List<String[]> accounts) throws IOException {
        if (accounts == null) repository.saveUsers(users);
        else repository.saveIdentity(users, accounts);
    }
    private void persistAppointments() throws IOException { repository.saveAppointments(appointments); }
    private static void ensureFutureBooking(Appointment appointment) throws ValidationException {
        if ("Booked".equals(appointment.getStatus()) && LocalDateTime.of(LocalDate.parse(appointment.getDate()), LocalTime.parse(appointment.getTime())).isBefore(LocalDateTime.now()))
            throw new ValidationException("A new booking must be for a future date and time.");
    }
    private static void required(String value, String label) throws ValidationException {
        if (value == null || value.trim().isEmpty()) throw new ValidationException(label + " is required.");
    }
    private static String requiredValue(String value, String label) throws ValidationException { required(value, label); return value.trim(); }
}
