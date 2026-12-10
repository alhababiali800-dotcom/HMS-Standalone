import models.Appointment;
import models.Doctor;
import models.Patient;
import utils.HospitalService;
import utils.ValidationException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;

/** Small dependency-free service and persistence integration check. */
public final class IntegrationTest {
    public static void main(String[] args) throws Exception {
        Path directory = Files.createTempDirectory("hms-integration-");
        try {
            HospitalService service = new HospitalService(directory);
            Patient patient = new Patient("P1", "Amina Tan", "amina@example.test", "+60 12-345 6789", "2000-01-02", "MRN\t1\nverified");
            Doctor doctor = new Doctor("D1", "Dr Lee", "lee@example.test", "0123456789", "Cardiology", "LIC1");
            service.addUser(patient);
            service.addUser(doctor);
            String bookingDate = LocalDate.now().plusDays(7).toString();
            service.addAppointment(new Appointment("A1", "P1", "D1", bookingDate, "09:30", "Booked"));
            expectValidation(() -> service.addAppointment(
                    new Appointment("A2", "P1", "D1", bookingDate, "09:30", "Booked")), "overlap");
            expectValidation(() -> service.deleteUser("P1"), "referenced user deletion");
            expectValidation(() -> service.addUser(new Patient("P2", "Future Patient", "p2@example.test", "0123456789", bookingDate, "MRN2")), "future birth date");
            expectValidation(() -> service.addUser(new Patient("P2", "Invalid Phone", "p2@example.test", "-------", "2000-01-01", "MRN2")), "phone without digits");
            expectValidation(() -> service.addUser(new Patient("P2", "Duplicate Record", "p2@example.test", "0123456789", "2000-01-01", "MRN\t1\nverified")), "duplicate medical record number");

            HospitalService reloaded = new HospitalService(directory);
            check(reloaded.getUsers().size() == 2, "users reload from text storage");
            check(reloaded.getAppointments().size() == 1, "appointments reload from text storage");
            check(reloaded.getAppointments().get(0).getTime().equals("09:30"), "appointment fields are preserved");
            Patient restoredPatient = (Patient) utils.UserOperations.searchById(new java.util.ArrayList<>(reloaded.getUsers()), "P1");
            check(restoredPatient.getMedicalRecordNumber().equals("MRN\t1\nverified"), "tabs and line breaks round-trip safely");
            check(Files.isRegularFile(directory.resolve("users.txt")), "users file exists");
            check(Files.isRegularFile(directory.resolve("appointments.txt")), "appointments file exists");
            check(Files.readString(directory.resolve("users.txt")).contains("Patient\tP1\tAmina Tan"), "text records remain human-readable");
            HospitalService stale = new HospitalService(directory);
            reloaded.addAppointment(new Appointment("#AP002", "P1", "D1", bookingDate, "11:00", "Booked"));
            check(new HospitalService(directory).getAppointments().size() == 2, "IDs starting with # survive a restart");
            try {
                stale.deleteAppointment("A1");
                throw new AssertionError("Expected stale writer to be rejected");
            } catch (java.io.IOException expected) {
                check(stale.getAppointments().size() == 1, "a rejected write rolls back in memory");
            }
            var repository = new utils.TextFileRepository(directory);
            try (var session = repository.lockSession()) {
                try (var second = repository.lockSession()) { throw new AssertionError("Expected exclusive data session"); }
                catch (java.io.IOException expected) { }
            }
            reloaded.deleteAppointment("#AP002");
            reloaded.deleteAppointment("A1");
            reloaded.deleteUser("P1");
            check(new HospitalService(directory).getUsers().size() == 1, "delete is persisted");
            System.out.println("HMS integration checks passed.");
        } finally {
            try (var paths = Files.walk(directory)) {
                paths.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
                    try { Files.deleteIfExists(path); } catch (Exception ex) { throw new RuntimeException(ex); }
                });
            }
        }
    }

    private static void expectValidation(CheckedAction action, String description) throws Exception {
        try { action.run(); throw new AssertionError("Expected validation for " + description); }
        catch (ValidationException expected) { }
    }
    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError("Failed: " + description);
    }
    @FunctionalInterface private interface CheckedAction { void run() throws Exception; }
}
