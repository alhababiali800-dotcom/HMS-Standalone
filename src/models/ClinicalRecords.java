package models;

/** Immutable records used by the HMS clinical, operations, and reporting modules. */
public final class ClinicalRecords {
    private ClinicalRecords() { }

    public record Department(String id, String name, String specialty, String managerId) { }
    public record DoctorAssignment(String id, String doctorId, String managerId, String departmentId) { }
    public record HospitalAsset(String id, String name, String type, String departmentId, String status) { }
    public record DoctorShift(String id, String doctorId, String departmentId, String date,
                              String startTime, String endTime) { }
    public record AssessmentType(String id, String name, String metric, String unit,
                                 double lowLimit, double highLimit, double baseFee) { }
    public record MedicalAssessment(String id, String patientId, String doctorId, String typeId,
                                    String date, double value, String notes, String grade,
                                    double charge) { }
    public record Prescription(String id, String patientId, String doctorId, String date,
                               String medication, String dosage, String instructions) { }
    public record ServiceRequest(String id, String patientId, String doctorId, String date,
                                 String type, String description, String status) { }
    public record Feedback(String id, String patientId, String doctorId, String date,
                           int rating, String comment) { }
    public record InsuranceNetwork(String id, String name, double discountPercent) { }
    public record ConsultationRate(String departmentId, double baseRate) { }
    public record Invoice(String id, String patientId, String doctorId, String date,
                          String description, double grossAmount, String insuranceNetwork,
                          double discountAmount, String status) {
        public double netAmount() { return Math.max(0, grossAmount - discountAmount); }
    }
}
