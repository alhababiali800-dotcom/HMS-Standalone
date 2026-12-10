import models.Doctor;
import models.Appointment;
import models.AdminStaff;
import models.Patient;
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
            User patient = service.authenticate("patient", "Patient123".toCharArray());
            User admin = service.authenticate("admin", "SafePass123".toCharArray());
            service.createLoginForUser("D1", "doctor", "Doctor123".toCharArray(), admin);
            User doctor = service.authenticate("doctor", "Doctor123".toCharArray());
            check(patient != null && doctor != null && admin != null, "each account authenticates");
            check(service.authenticate("patient", "wrong-pass".toCharArray()) == null, "incorrect password is rejected");
            check(!service.canAccess(HospitalFeatureService.Module.DEPARTMENTS, patient), "patients cannot access administration sections");

            service.add(HospitalFeatureService.Module.DEPARTMENTS, new String[]{"DEP0", "Overflow clinic", "Cardiology", "M1"}, admin);
            service.add(HospitalFeatureService.Module.RATES, new String[]{"DEP0", "900"}, admin);
            service.add(HospitalFeatureService.Module.DEPARTMENTS, new String[]{"DEP1", "Cardiology", "Cardiology", "M1"}, admin);
            service.add(HospitalFeatureService.Module.DEPARTMENTS, new String[]{"DEP2", "Emergency", "Emergency", "M2"}, admin);
            MedicalManager managerOne = (MedicalManager) utils.UserOperations.searchById(new java.util.ArrayList<>(core.getUsers()), "M1");
            check(service.getRows(HospitalFeatureService.Module.DEPARTMENTS, managerOne).size() == 2, "managers see only their own departments");
            expectValidation(() -> service.updateByKey(HospitalFeatureService.Module.DEPARTMENTS, "DEP2",
                    new String[]{"DEP2", "Emergency", "Emergency", "M2"}, managerOne), "cross-department edits are rejected");
            service.add(HospitalFeatureService.Module.DOCTOR_ASSIGNMENTS, new String[]{"DA1", "D1", "M1", "DEP1"}, admin);
            service.add(HospitalFeatureService.Module.RATES, new String[]{"DEP1", "200"}, admin);
            expectValidation(() -> service.updateUser(new Doctor("D1", "Doctor One", "doctor@example.test", "0123456789", "Neurology", "LIC1"), admin),
                    "specialty cannot invalidate an assignment");
            service.add(HospitalFeatureService.Module.INSURANCE, new String[]{"INS1", "HealthPlus", "10"}, admin);
            service.add(HospitalFeatureService.Module.ASSESSMENT_TYPES, new String[]{"T1", "Weight", "Weight", "kg", "45", "90", "100"}, admin);
            String pastVisit = LocalDate.now().minusDays(1).toString();
            core.addAppointment(new Appointment("VISIT1", "P1", "D1", pastVisit, "10:00", "Completed"));
            expectValidation(() -> service.add(HospitalFeatureService.Module.PRESCRIPTIONS,
                    new String[]{"RX9", "P1", "D1", pastVisit, "Medicine", "1 tablet", "Once daily", ""}, doctor), "clinical records need a visit");
            service.add(HospitalFeatureService.Module.ASSESSMENTS,
                    new String[]{"AS1", "P1", "D1", "T1", pastVisit, "100", "Review needed", "", "", "VISIT1"}, doctor);
            String[] assessment = service.getRows(HospitalFeatureService.Module.ASSESSMENTS, admin).get(0);
            check(assessment[7].equals("Above range") && assessment[8].equals("125.00"), "measurement grade and fee use configured criteria");
            service.add(HospitalFeatureService.Module.INVOICES,
                    new String[]{"I1", "P1", "D1", "2026-09-27", "Consultation", "", "HealthPlus", "", "Open"}, admin);
            String[] invoice = service.getRows(HospitalFeatureService.Module.INVOICES, admin).get(0);
            check(invoice[5].equals("200.00") && invoice[7].equals("20.00"), "consultation rate and insurance discount determine invoice");
            service.updateByKey(HospitalFeatureService.Module.INSURANCE, "INS1", new String[]{"INS1", "HealthPlus", "30"}, admin);
            invoice[8] = "Paid";
            service.updateByKey(HospitalFeatureService.Module.INVOICES, "I1", invoice, admin);
            check(service.getRows(HospitalFeatureService.Module.INVOICES, admin).getFirst()[7].equals("20.00"), "status changes do not reprice existing invoices");
            expectValidation(() -> service.deleteByKey(HospitalFeatureService.Module.INSURANCE, "INS1", admin), "in-use insurance is retained");
            service.add(HospitalFeatureService.Module.PRESCRIPTIONS,
                    new String[]{"RX1", "P1", "D1", pastVisit, "Medicine", "1 tablet", "Once daily", "VISIT1"}, doctor);
            service.add(HospitalFeatureService.Module.REQUESTS,
                    new String[]{"REQ1", "P1", "D1", pastVisit, "Lab", "Blood test", "Pending", "VISIT1"}, doctor);
            expectValidation(() -> service.updateByKey(HospitalFeatureService.Module.REQUESTS, "REQ1",
                    new String[]{"REQ1", "P1", "D1", pastVisit, "Lab", "Blood test", "Unknown", "VISIT1"}, doctor), "undefined statuses are rejected");
            String bookingDate = LocalDate.now().plusDays(7).toString();
            service.add(HospitalFeatureService.Module.SHIFTS,
                    new String[]{"SH1", "D1", "DEP1", bookingDate, "09:00", "11:00"}, admin);
            check(service.getRows(HospitalFeatureService.Module.SHIFTS, patient).size() == 1, "patients can view doctor shifts");
            check(!service.canEdit(HospitalFeatureService.Module.SHIFTS, patient), "patients have read-only access to shifts");
            service.bookAppointment(null, "P1", "D1", bookingDate, "10:00", patient);
            List<String> freeSlots = service.getAvailableSlots("D1", "P1", bookingDate);
            check(freeSlots.contains("09:30") && !freeSlots.contains("10:00") && freeSlots.contains("10:30"), "slot browser removes overlapping bookings");
            expectValidation(() -> service.changeAppointmentStatus("AP001", "Completed", doctor), "future appointments cannot be marked completed");
            expectValidation(() -> service.deleteByKey(HospitalFeatureService.Module.SHIFTS, "SH1", admin), "bookings prevent shift removal");
            service.add(HospitalFeatureService.Module.SHIFTS, new String[]{"SH2", "D1", "DEP1", bookingDate, "22:30", "23:30"}, admin);
            service.add(HospitalFeatureService.Module.SHIFTS, new String[]{"SH3", "D1", "DEP1", pastVisit, "09:00", "11:00"}, admin);
            var night = new java.util.concurrent.FutureTask<>(() -> service.getAvailableSlots("D1", "P1", bookingDate));
            Thread thread = new Thread(night); thread.setDaemon(true); thread.start();
            List<String> eveningSlots = night.get(3, java.util.concurrent.TimeUnit.SECONDS);
            check(eveningSlots.contains("23:00") && !eveningSlots.contains("23:30"), "late shifts terminate and stop at the shift end");
            check(service.getAvailableSlots("D1", "P1", pastVisit).isEmpty(), "the slot browser hides past dates");
            service.add(HospitalFeatureService.Module.FEEDBACK,
                    new String[]{"", "", "D1", "VISIT1", pastVisit, "5", "Clear explanation"}, patient);
            expectValidation(() -> service.add(HospitalFeatureService.Module.FEEDBACK,
                    new String[]{"", "", "D1", "VISIT1", pastVisit, "4", "Duplicate"}, patient), "one rating per visit");
            expectValidation(() -> service.changeAppointmentStatus("VISIT1", "Cancelled", patient), "a completed visit cannot be cancelled");
            check(service.getRows(HospitalFeatureService.Module.PRESCRIPTIONS, patient).size() == 1, "patient can view personal prescriptions");
            check(service.getRows(HospitalFeatureService.Module.ASSESSMENTS, patient).size() == 1, "patient can view personal assessment history");
            check(service.getRows(HospitalFeatureService.Module.ASSESSMENTS, doctor).size() == 1, "doctor sees their clinical entries");
            service.changePassword(patient, "Patient123".toCharArray(), "NewPatient123".toCharArray());
            service.setLoginEnabled(admin, "P1", false);
            check(service.authenticate("patient", "NewPatient123".toCharArray()) == null, "disabled accounts cannot sign in");
            service.setLoginEnabled(admin, "P1", true);
            check(service.authenticate("patient", "NewPatient123".toCharArray()) != null, "enabled account retains the new password");
            expectValidation(() -> service.setLoginEnabled(admin, "A1", false), "administrator cannot lock out their own login");
            Path backup = directory.resolve("backup.zip");
            service.backup(backup, admin);
            try (var zip = new java.util.zip.ZipFile(backup.toFile())) {
                check(zip.getEntry("identity.txt") != null && zip.getEntry("appointments.txt") != null && zip.getEntry("audit.txt") != null,
                        "backup contains the active records and audit log");
            }

            HospitalService reloadedCore = new HospitalService(directory);
            HospitalFeatureService reloaded = new HospitalFeatureService(reloadedCore, new TextFileRepository(directory));
            check(reloaded.authenticate("admin", "SafePass123".toCharArray()) != null, "account hashes persist");
            check(reloaded.getRows(HospitalFeatureService.Module.INVOICES, admin).get(0)[7].equals("20.00"), "invoice persists to text file");
            check(reloaded.getRows(HospitalFeatureService.Module.REQUESTS, doctor).size() == 1, "service request persists to text file");
            check(reloaded.getRows(HospitalFeatureService.Module.DOCTOR_ASSIGNMENTS, admin).size() == 1, "doctor manager assignments persist");
            check(reloaded.reportRows(admin).stream().anyMatch(row -> row[0].equals("Net invoiced revenue") && row[1].equals("180.00")), "revenue report reflects discounted amount");
            check(reloaded.reportRows(managerOne).stream().noneMatch(row -> row[0].contains("revenue")), "medical manager reports exclude global revenue");
            checkLegacyRecords(directory.resolve("legacy"), pastVisit);
            System.out.println("HMS feature integration checks passed.");
        } finally {
            try (var paths = Files.walk(directory)) {
                paths.sorted(java.util.Comparator.reverseOrder()).forEach(path -> { try { Files.deleteIfExists(path); } catch (Exception ex) { throw new RuntimeException(ex); } });
            }
        }
    }

    private static void checkLegacyRecords(Path directory, String pastVisit) throws Exception {
        HospitalService initial = new HospitalService(directory);
        User admin = new AdminStaff("A1", "Legacy Admin", "a@example.test", "0123456789");
        User patient = new Patient("P1", "Legacy Patient", "p@example.test", "0123456789", "2000-01-01", "MRN01");
        User doctor = new Doctor("D1", "Legacy Doctor", "d@example.test", "0123456789", "Cardiology", "LIC01");
        for (User user : List.of(admin, patient, doctor)) initial.addUser(user);
        TextFileRepository before = new TextFileRepository(directory);
        var hash = utils.PasswordSecurity.hash("Legacy123".toCharArray());
        before.saveRows("accounts.txt", new String[]{"User ID", "Username", "Salt", "Hash"},
                List.<String[]>of(new String[]{"A1", "legacy", hash.salt(), hash.value()}));
        before.saveRows("prescriptions.txt", new String[]{"ID", "Patient ID", "Doctor ID", "Date", "Medication", "Dosage", "Instructions"},
                List.<String[]>of(new String[]{"RX1", "P1", "D1", pastVisit, "Medicine", "1 tablet", "Once daily"}));
        before.saveAppointments(List.of(new Appointment("OLD1", "P1", "D1", pastVisit, "09:00", "Booked")));

        HospitalService core = new HospitalService(directory);
        HospitalFeatureService feature = new HospitalFeatureService(core, new TextFileRepository(directory));
        check(feature.getRows(HospitalFeatureService.Module.PRESCRIPTIONS, doctor).getFirst()[7].isEmpty(), "old prescriptions remain readable");
        check(feature.authenticate("legacy", "Legacy123".toCharArray()) != null, "old account format can sign in");
        feature.changeAppointmentStatus("OLD1", "Completed", doctor);
        feature.createLoginForUser("D1", "doctor", "LegacyDoctor123".toCharArray(), admin);

        HospitalService reloaded = new HospitalService(directory);
        HospitalFeatureService migrated = new HospitalFeatureService(reloaded, new TextFileRepository(directory));
        check(Files.isRegularFile(directory.resolve("identity.txt")) && reloaded.getUsers().size() == 3, "identity migration retains existing users");
        check(migrated.authenticate("legacy", "Legacy123".toCharArray()) != null, "migration retains the existing password");
        check(migrated.completedVisits(doctor).stream().anyMatch(a -> a.getAppointmentId().equals("OLD1")), "completion persists across a restart");
    }
    private static void check(boolean condition, String description) { if (!condition) throw new AssertionError("Failed: " + description); }
    private static void expectValidation(CheckedAction action, String description) throws Exception {
        try { action.run(); throw new AssertionError("Expected validation for " + description); }
        catch (utils.ValidationException expected) { }
    }
    @FunctionalInterface private interface CheckedAction { void run() throws Exception; }
}
