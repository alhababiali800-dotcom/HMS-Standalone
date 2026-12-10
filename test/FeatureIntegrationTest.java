import models.Doctor;
import models.MedicalManager;
import models.User;
import utils.HospitalFeatureService;
import utils.HospitalService;
import utils.TextFileRepository;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

/** End-to-end checks for login, role permissions, clinical grading, billing, and text persistence. */
public final class FeatureIntegrationTest {
    public static void main(String[] args) throws Exception {
        Path directory = Files.createTempDirectory("hms-features-");
        try {
            TextFileRepository repository = new TextFileRepository(directory);
            HospitalService core = new HospitalService(directory);
            HospitalFeatureService service = new HospitalFeatureService(core, repository);
            check(service.needsFirstAdministrator(), "first-run setup is detected");
            service.createFirstAdministrator("A1", "Admin User", "admin@example.test", "0123456789", "admin", "SafePass123".toCharArray());
            service.registerPatient("P1", "Patient One", "patient@example.test", "0123456780", "2001-02-03", "MRN1", "patient", "Patient123".toCharArray());
            core.addUser(new MedicalManager("M1", "Manager One", "manager@example.test", "0123456781", "Cardiology"));
            core.addUser(new MedicalManager("M2", "Manager Two", "manager2@example.test", "0123456783", "Emergency"));
            core.addUser(new Doctor("D1", "Doctor One", "doctor@example.test", "0123456782", "Cardiology", "LIC1"));
            service.createLoginForUser("D1", "doctor", "Doctor123".toCharArray());
            User patient = service.authenticate("patient", "Patient123".toCharArray());
            User doctor = service.authenticate("doctor", "Doctor123".toCharArray());
            User admin = service.authenticate("admin", "SafePass123".toCharArray());
            check(patient != null && doctor != null && admin != null, "each account authenticates");
            check(service.authenticate("patient", "wrong-pass".toCharArray()) == null, "incorrect password is rejected");
            check(!service.canAccess(HospitalFeatureService.Module.DEPARTMENTS, patient), "patients cannot access administration sections");

            service.add(HospitalFeatureService.Module.DEPARTMENTS, new String[]{"DEP1", "Cardiology", "Cardiology", "M1"}, admin);
            service.add(HospitalFeatureService.Module.DEPARTMENTS, new String[]{"DEP2", "Emergency", "Emergency", "M2"}, admin);
            MedicalManager managerOne = (MedicalManager) utils.UserOperations.searchById(new java.util.ArrayList<>(core.getUsers()), "M1");
            check(service.getRows(HospitalFeatureService.Module.DEPARTMENTS, managerOne).size() == 1, "managers see only their own departments");
            expectValidation(() -> service.updateByKey(HospitalFeatureService.Module.DEPARTMENTS, "DEP2",
                    new String[]{"DEP2", "Emergency", "Emergency", "M2"}, managerOne), "cross-department edits are rejected");
            service.add(HospitalFeatureService.Module.DOCTOR_ASSIGNMENTS, new String[]{"DA1", "D1", "M1", "DEP1"}, admin);
            service.add(HospitalFeatureService.Module.RATES, new String[]{"DEP1", "200"}, admin);
            service.add(HospitalFeatureService.Module.INSURANCE, new String[]{"INS1", "HealthPlus", "10"}, admin);
            service.add(HospitalFeatureService.Module.ASSESSMENT_TYPES, new String[]{"T1", "Weight", "Weight", "kg", "45", "90", "100"}, admin);
            service.add(HospitalFeatureService.Module.ASSESSMENTS,
                    new String[]{"AS1", "P1", "D1", "T1", "2026-09-27", "100", "Review needed", "", ""}, doctor);
            String[] assessment = service.getRows(HospitalFeatureService.Module.ASSESSMENTS, admin).get(0);
            check(assessment[7].equals("Above range") && assessment[8].equals("125.00"), "measurement grade and fee use configured criteria");
            service.add(HospitalFeatureService.Module.INVOICES,
                    new String[]{"I1", "P1", "D1", "2026-09-27", "Consultation", "", "HealthPlus", "", "Open"}, admin);
            String[] invoice = service.getRows(HospitalFeatureService.Module.INVOICES, admin).get(0);
            check(invoice[5].equals("200.00") && invoice[7].equals("20.00"), "consultation rate and insurance discount determine invoice");
            service.add(HospitalFeatureService.Module.PRESCRIPTIONS,
                    new String[]{"RX1", "P1", "D1", "2026-09-27", "Medicine", "1 tablet", "Once daily"}, doctor);
            service.add(HospitalFeatureService.Module.REQUESTS,
                    new String[]{"REQ1", "P1", "D1", "2026-09-27", "Lab", "Blood test", "Pending"}, doctor);
            String bookingDate = LocalDate.now().plusDays(7).toString();
            service.add(HospitalFeatureService.Module.SHIFTS,
                    new String[]{"SH1", "D1", "DEP1", bookingDate, "09:00", "11:00"}, admin);
            check(service.getRows(HospitalFeatureService.Module.SHIFTS, patient).size() == 1, "patients can view doctor shifts");
            check(!service.canEdit(HospitalFeatureService.Module.SHIFTS, patient), "patients have read-only access to shifts");
            core.addAppointment(new models.Appointment("AP1", "P1", "D1", bookingDate, "10:00", "Booked"));
            List<String> freeSlots = service.getAvailableSlots("D1", "P1", bookingDate);
            check(freeSlots.contains("09:30") && !freeSlots.contains("10:00") && freeSlots.contains("10:30"), "slot browser removes overlapping bookings");
            core.updateAppointment(new models.Appointment("AP1", "P1", "D1", bookingDate, "10:00", "Completed"));
            service.add(HospitalFeatureService.Module.FEEDBACK,
                    new String[]{"", "", "D1", "AP1", bookingDate, "5", "Clear explanation"}, patient);
            check(service.getRows(HospitalFeatureService.Module.PRESCRIPTIONS, patient).size() == 1, "patient can view personal prescriptions");
            check(service.getRows(HospitalFeatureService.Module.ASSESSMENTS, patient).size() == 1, "patient can view personal assessment history");
            check(service.getRows(HospitalFeatureService.Module.ASSESSMENTS, doctor).size() == 1, "doctor sees their clinical entries");

            HospitalService reloadedCore = new HospitalService(directory);
            HospitalFeatureService reloaded = new HospitalFeatureService(reloadedCore, new TextFileRepository(directory));
            check(reloaded.authenticate("admin", "SafePass123".toCharArray()) != null, "account hashes persist");
            check(reloaded.getRows(HospitalFeatureService.Module.INVOICES, admin).get(0)[7].equals("20.00"), "invoice persists to text file");
            check(reloaded.getRows(HospitalFeatureService.Module.REQUESTS, doctor).size() == 1, "service request persists to text file");
            check(reloaded.getRows(HospitalFeatureService.Module.DOCTOR_ASSIGNMENTS, admin).size() == 1, "doctor manager assignments persist");
            check(reloaded.reportRows().stream().anyMatch(row -> row[0].equals("Net invoiced revenue") && row[1].equals("180.00")), "revenue report reflects discounted amount");
            System.out.println("HMS feature integration checks passed.");
        } finally {
            try (var paths = Files.walk(directory)) {
                paths.sorted(java.util.Comparator.reverseOrder()).forEach(path -> { try { Files.deleteIfExists(path); } catch (Exception ex) { throw new RuntimeException(ex); } });
            }
        }
    }
    private static void check(boolean condition, String description) { if (!condition) throw new AssertionError("Failed: " + description); }
    private static void expectValidation(CheckedAction action, String description) throws Exception {
        try { action.run(); throw new AssertionError("Expected validation for " + description); }
        catch (utils.ValidationException expected) { }
    }
    @FunctionalInterface private interface CheckedAction { void run() throws Exception; }
}
