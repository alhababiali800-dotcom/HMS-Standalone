package hms.postgres;

import hms.postgres.ClinicDatabase.Actor;
import java.sql.SQLException;
import java.util.Objects;

public final class StaffAccessRepository {
    private final ClinicDatabase database;

    public StaffAccessRepository(ClinicDatabase database) {
        this.database = Objects.requireNonNull(database);
    }

    /** Deactivates an operational staff member in the active branch and retains their historical records. */
    public boolean deactivate(Actor admin, String staffId) throws SQLException {
        if (admin.role() != ClinicDatabase.Role.ADMIN || admin.userId().equals(staffId))
            throw new SQLException("This operation requires a branch administrator other than the staff member.", "42501");
        return database.run(admin, db -> {
            try (var statement = db.prepareStatement("""
                    UPDATE branch_memberships SET deleted_at=statement_timestamp()
                    WHERE clinic_id=hms_clinic_id() AND branch_id=hms_branch_id()
                        AND user_id=? AND role IN ('MANAGER','DOCTOR','RECEPTIONIST','CASHIER')
                        AND deleted_at IS NULL
                    """)) {
                statement.setString(1, staffId);
                return statement.executeUpdate() > 0;
            }
        });
    }
}
