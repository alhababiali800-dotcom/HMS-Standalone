package hms.postgres;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import hms.postgres.ClinicDatabase.Actor;

/** Reads an authorized chart section and logs each returned medical record in the same transaction. */
public final class ClinicalRepository {
    public enum Section {
        PATIENT("patient_profiles", "r.id", "true"),
        APPOINTMENTS("appointments", "r.patient_id", "r.branch_id=hms_branch_id()"),
        ASSESSMENTS("assessments", "r.patient_id", "r.branch_id=hms_branch_id()"),
        PRESCRIPTIONS("prescriptions", "r.patient_id", "r.branch_id=hms_branch_id()"),
        REQUESTS("service_requests", "r.patient_id", "r.branch_id=hms_branch_id()"),
        FEEDBACK("feedback", "r.patient_id", "r.branch_id=hms_branch_id()");

        private final String table;
        private final String patientColumn;
        private final String branchFilter;

        Section(String table, String patientColumn, String branchFilter) {
            this.table = table;
            this.patientColumn = patientColumn;
            this.branchFilter = branchFilter;
        }
    }

    public record MedicalRecord(String id, String dataJson) { }

    private final ClinicDatabase database;

    public ClinicalRepository(ClinicDatabase database) {
        this.database = Objects.requireNonNull(database);
    }

    public boolean archive(Actor actor, Section section, String id) throws SQLException {
        boolean allowed = switch (section) {
            case APPOINTMENTS -> actor.role() == ClinicDatabase.Role.ADMIN;
            case ASSESSMENTS, PRESCRIPTIONS -> actor.role() == ClinicDatabase.Role.DOCTOR;
            case REQUESTS -> actor.role() == ClinicDatabase.Role.ADMIN || actor.role() == ClinicDatabase.Role.DOCTOR;
            case FEEDBACK -> actor.role() == ClinicDatabase.Role.PATIENT;
            case PATIENT -> false;
        };
        if (!allowed) throw new SQLException("This role cannot archive the requested medical record.", "42501");
        String query = """
                UPDATE %s SET deleted_at=statement_timestamp() WHERE clinic_id=hms_clinic_id()
                    AND branch_id=hms_branch_id() AND id=? AND deleted_at IS NULL
                """.formatted(section.table);
        return database.run(actor, db -> {
            try (var statement = db.prepareStatement(query)) {
                statement.setString(1, id);
                return statement.executeUpdate() == 1;
            }
        });
    }

    public List<MedicalRecord> read(Actor actor, Section section, String patientId) throws SQLException {
        boolean allowed = switch (actor.role()) {
            case ADMIN -> true;
            case PATIENT -> actor.userId().equals(patientId);
            case DOCTOR -> section != Section.FEEDBACK;
            case RECEPTIONIST -> section == Section.PATIENT || section == Section.APPOINTMENTS;
            case MANAGER -> section == Section.APPOINTMENTS;
            case CASHIER -> false;
        };
        if (!allowed) throw new SQLException("This role cannot read the requested medical records.", "42501");
        String query = """
                WITH visible AS MATERIALIZED (
                    SELECT r.id, %s AS patient_id, to_jsonb(r) AS data
                    FROM %s r
                    WHERE r.clinic_id=hms_clinic_id() AND %s
                      AND %s=? AND r.deleted_at IS NULL
                ), audited AS (
                    INSERT INTO audit_logs(clinic_id,branch_id,actor_id,action,entity_type,entity_id,patient_id,request_id)
                    SELECT hms_clinic_id(),hms_branch_id(),hms_actor_id(),'VIEW',?,id,patient_id,
                           current_setting('hms.request_id')::uuid
                    FROM visible
                )
                SELECT id,data::text FROM visible ORDER BY id
                """.formatted(section.patientColumn, section.table, section.branchFilter, section.patientColumn);
        return database.run(actor, db -> {
            try (var statement = db.prepareStatement(query)) {
                statement.setString(1, patientId);
                statement.setString(2, section.table);
                try (var result = statement.executeQuery()) {
                    var rows = new ArrayList<MedicalRecord>();
                    while (result.next()) rows.add(new MedicalRecord(result.getString(1), result.getString(2)));
                    return List.copyOf(rows);
                }
            }
        });
    }
}
