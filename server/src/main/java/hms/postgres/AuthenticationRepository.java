package hms.postgres;

import hms.postgres.ClinicDatabase.Actor;
import hms.postgres.ClinicDatabase.Role;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import utils.PasswordSecurity;

/** Verifies a password and resolves the server-side tenant actor. */
public final class AuthenticationRepository {
    private static final PasswordSecurity.Hash DUMMY = PasswordSecurity.hash(UUID.randomUUID().toString().toCharArray());

    private final DataSource pool;

    AuthenticationRepository(DataSource pool) {
        this.pool = Objects.requireNonNull(pool);
    }

    public Optional<Actor> signIn(String clinicSlug, UUID branch, String username, char[] password,
                                  Role role) throws SQLException {
        Objects.requireNonNull(branch);
        Objects.requireNonNull(password);
        Objects.requireNonNull(role);
        try (var db = pool.getConnection()) {
            db.setAutoCommit(false);
            try {
                setLoginValue(db, "hms.role", "LOGIN");
                setLoginValue(db, "hms.login_clinic", normalize(clinicSlug));
                setLoginValue(db, "hms.login_username", normalize(username));
                UUID clinic = lookupClinic(db);
                Credentials account = null;
                if (clinic != null) {
                    setLoginValue(db, "hms.clinic_id", clinic.toString());
                    account = lookupCredentials(db, clinic);
                }
                String salt = account == null ? DUMMY.salt() : account.salt();
                String hash = account == null ? DUMMY.value() : account.hash();
                if (!PasswordSecurity.verify(password, salt, hash) || account == null || !account.active()) {
                    return Optional.empty();
                }
                setLoginValue(db, "hms.actor_id", account.userId());
                if (!hasActiveMembership(db, clinic, branch, role, account.userId())) return Optional.empty();
                return Optional.of(new Actor(clinic, branch, account.userId(), role));
            } finally {
                db.rollback();
            }
        }
    }

    private static String normalize(String value) {
        return Objects.requireNonNull(value).strip().toLowerCase(Locale.ROOT);
    }

    private static void setLoginValue(Connection db, String setting, String value) throws SQLException {
        try (var update = db.prepareStatement("SELECT set_config(?, ?, true)")) {
            update.setString(1, setting);
            update.setString(2, value);
            update.execute();
        }
    }

    private static UUID lookupClinic(Connection db) throws SQLException {
        try (var query = db.prepareStatement("""
                SELECT id FROM clinics WHERE deleted_at IS NULL AND slug=current_setting('hms.login_clinic')
                """); var row = query.executeQuery()) {
            return row.next() ? row.getObject(1, UUID.class) : null;
        }
    }

    private record Credentials(String userId, boolean active, String salt, String hash) { }

    private static Credentials lookupCredentials(Connection db, UUID clinic) throws SQLException {
        try (var query = db.prepareStatement("""
                SELECT user_id,active,password_salt,password_hash FROM accounts
                WHERE clinic_id=? AND lower(username)=current_setting('hms.login_username')
                """)) {
            query.setObject(1, clinic);
            try (var row = query.executeQuery()) {
                if (!row.next()) return null;
                return new Credentials(row.getString(1), row.getBoolean(2), row.getString(3), row.getString(4));
            }
        }
    }

    private static boolean hasActiveMembership(Connection db, UUID clinic, UUID branch, Role role, String user) throws SQLException {
        try (var query = db.prepareStatement("""
                SELECT 1 FROM branch_memberships m
                JOIN branches b ON b.clinic_id=m.clinic_id AND b.id=m.branch_id
                JOIN users u ON u.clinic_id=m.clinic_id AND u.id=m.user_id
                WHERE m.clinic_id=? AND m.branch_id=? AND m.role=? AND m.user_id=? AND m.deleted_at IS NULL
                      AND b.deleted_at IS NULL AND u.deleted_at IS NULL
                """)) {
            query.setObject(1, clinic);
            query.setObject(2, branch);
            query.setString(3, role.name());
            query.setString(4, user);
            try (var row = query.executeQuery()) {
                return row.next();
            }
        }
    }
}
