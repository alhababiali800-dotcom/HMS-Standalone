package hms.postgres;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;

/** Transaction boundary for trusted server code. Create actors from authenticated sessions. */
public final class ClinicDatabase {
    public enum Role { ADMIN, MANAGER, DOCTOR, RECEPTIONIST, CASHIER, PATIENT }

    public record Actor(UUID clinicId, UUID branchId, String userId, Role role) {
        public Actor {
            Objects.requireNonNull(clinicId);
            Objects.requireNonNull(branchId);
            Objects.requireNonNull(role);
            if (userId == null || userId.isBlank()) throw new IllegalArgumentException("Actor ID is required.");
        }
    }

    @FunctionalInterface
    public interface Operation<T> {
        T execute(Connection connection) throws SQLException;
    }

    private final DataSource pool;

    public ClinicDatabase(DataSource pool) {
        this.pool = Objects.requireNonNull(pool);
    }

    public <T> T run(Actor actor, Operation<T> operation) throws SQLException {
        Objects.requireNonNull(actor);
        Objects.requireNonNull(operation);
        try (var db = pool.getConnection()) {
            db.setAutoCommit(false);
            try {
                setContext(db, actor);
                requireMembership(db, actor);
                T result = operation.execute(db);
                db.commit();
                return result;
            } catch (SQLException | RuntimeException | Error failure) {
                try {
                    db.rollback();
                } catch (SQLException rollbackFailure) {
                    failure.addSuppressed(rollbackFailure);
                }
                throw failure;
            }
        }
    }

    private static void setContext(Connection db, Actor actor) throws SQLException {
        try (var statement = db.prepareStatement("""
                SELECT set_config('hms.clinic_id', ?, true), set_config('hms.branch_id', ?, true),
                       set_config('hms.actor_id', ?, true), set_config('hms.role', ?, true),
                       set_config('hms.request_id', ?, true)
                """)) {
            statement.setString(1, actor.clinicId().toString());
            statement.setString(2, actor.branchId().toString());
            statement.setString(3, actor.userId());
            statement.setString(4, actor.role().name());
            statement.setString(5, UUID.randomUUID().toString());
            statement.execute();
        }
    }

    private static void requireMembership(Connection db, Actor actor) throws SQLException {
        try (var statement = db.prepareStatement("""
                SELECT 1 FROM branch_memberships m
                JOIN clinics c ON c.id=m.clinic_id
                JOIN branches b ON b.clinic_id=m.clinic_id AND b.id=m.branch_id
                JOIN users u ON u.clinic_id=m.clinic_id AND u.id=m.user_id
                JOIN accounts a ON a.clinic_id=u.clinic_id AND a.user_id=u.id
                WHERE m.clinic_id=? AND m.branch_id=? AND m.user_id=? AND m.role=?
                  AND m.deleted_at IS NULL AND u.deleted_at IS NULL AND a.active
                  AND b.deleted_at IS NULL AND c.deleted_at IS NULL
                """)) {
            statement.setObject(1, actor.clinicId());
            statement.setObject(2, actor.branchId());
            statement.setString(3, actor.userId());
            statement.setString(4, actor.role().name());
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) throw new SQLException("No active membership for this clinic, branch, and role.", "42501");
            }
        }
    }
}
