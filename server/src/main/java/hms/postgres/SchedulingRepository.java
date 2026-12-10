package hms.postgres;

import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Objects;
import hms.postgres.ClinicDatabase.Actor;

public final class SchedulingRepository {
    public record Booking(String id, OffsetDateTime startsAt, int durationMinutes, OffsetDateTime endsAt) { }

    private final ClinicDatabase database;

    public SchedulingRepository(ClinicDatabase database) {
        this.database = Objects.requireNonNull(database);
    }

    public Booking book(Actor actor, String id, String patientId, String doctorId,
                        String serviceTypeId, OffsetDateTime start) throws SQLException {
        switch (actor.role()) {
            case ADMIN, RECEPTIONIST -> { }
            case PATIENT -> {
                if (!actor.userId().equals(patientId)) throw denied();
            }
            default -> throw denied();
        }
        Objects.requireNonNull(start);
        return database.run(actor, db -> {
            try (var statement = db.prepareStatement("""
                    WITH requested AS (
                        SELECT hms_clinic_id() AS clinic, hms_branch_id() AS branch,
                               ?::text AS appointment, ?::text AS patient, ?::text AS doctor,
                               ?::text AS service, ?::timestamptz AS start_time
                    ), slot AS (
                        SELECT r.*, coalesce(s.duration_minutes,d.default_slot_minutes) AS minutes
                        FROM requested r
                        JOIN doctor_profiles d ON d.clinic_id=r.clinic AND d.id=r.doctor AND d.deleted_at IS NULL
                        JOIN users u ON u.clinic_id=d.clinic_id AND u.id=d.id AND u.deleted_at IS NULL
                        JOIN patient_profiles p ON p.clinic_id=r.clinic AND p.id=r.patient AND p.deleted_at IS NULL
                        LEFT JOIN service_types s ON s.clinic_id=r.clinic AND s.branch_id=r.branch
                             AND s.id=r.service AND s.deleted_at IS NULL
                        WHERE (r.service IS NULL OR s.id IS NOT NULL)
                          AND EXISTS (SELECT 1 FROM branch_memberships m WHERE m.clinic_id=r.clinic
                              AND m.branch_id=r.branch AND m.user_id=r.patient AND m.role='PATIENT' AND m.deleted_at IS NULL)
                          AND r.start_time > statement_timestamp()
                    )
                    INSERT INTO appointments(clinic_id,branch_id,id,patient_id,doctor_id,service_type_id,
                                             starts_at,duration_minutes,ends_at,status)
                    SELECT clinic,branch,appointment,patient,doctor,service,start_time,minutes,
                           start_time + make_interval(mins => minutes),'Booked'
                    FROM slot s
                    WHERE EXISTS (
                        SELECT 1 FROM shifts sh WHERE sh.clinic_id=s.clinic AND sh.branch_id=s.branch
                           AND sh.doctor_id=s.doctor AND sh.deleted_at IS NULL
                           AND s.start_time >= sh.starts_at
                           AND s.start_time + make_interval(mins => s.minutes) <= sh.ends_at
                    )
                    RETURNING id,starts_at,duration_minutes,ends_at
                    """)) {
                statement.setString(1, id);
                statement.setString(2, patientId);
                statement.setString(3, doctorId);
                statement.setString(4, serviceTypeId);
                statement.setObject(5, start);
                try (var row = statement.executeQuery()) {
                    if (!row.next()) throw new SQLException("The selected appointment slot is unavailable.", "23514");
                    return new Booking(row.getString(1), row.getObject(2, OffsetDateTime.class),
                            row.getInt(3), row.getObject(4, OffsetDateTime.class));
                }
            }
        });
    }

    private static SQLException denied() {
        return new SQLException("This role cannot book the requested appointment.", "42501");
    }
}
