package hms.postgres;

import hms.postgres.ClinicDatabase.Actor;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public final class BillingRepository {
    public enum Method { CASH, CARD, INSURANCE, BANK_TRANSFER }

    public record Transaction(UUID id, String invoiceId, String cashierId, boolean refund,
                              Method method, BigDecimal amount, UUID originalPayment, String reference) { }

    public record Installment(LocalDate dueOn, BigDecimal amount) { }

    public record DailyTotal(Method method, String currency, BigDecimal collected, BigDecimal refunded) {
        public BigDecimal net() {
            return collected.subtract(refunded);
        }
    }

    private final ClinicDatabase database;

    public BillingRepository(ClinicDatabase database) {
        this.database = Objects.requireNonNull(database);
    }

    public Transaction record(Actor actor, UUID retryKey, String invoiceId, Method method,
                              BigDecimal amount, UUID originalPayment, String reference) throws SQLException {
        requireCashier(actor);
        Objects.requireNonNull(retryKey);
        Objects.requireNonNull(method);
        if (invoiceId == null || invoiceId.isBlank()) throw new IllegalArgumentException("Invoice ID is required.");
        var money = positiveMoney(amount);
        boolean refund = originalPayment != null;
        return database.run(actor, db -> {
            try (var lock = db.prepareStatement("SELECT pg_advisory_xact_lock(hashtextextended(?,0))")) {
                lock.setString(1, actor.clinicId() + "/" + actor.branchId() + "/" + retryKey);
                lock.execute();
            }
            Transaction existing = findRetry(db, retryKey);
            if (existing != null) {
                if (!existing.invoiceId().equals(invoiceId) || !existing.cashierId().equals(actor.userId())
                        || existing.method() != method || existing.amount().compareTo(money) != 0
                        || !Objects.equals(existing.originalPayment(), originalPayment)
                        || !Objects.equals(existing.reference(), reference)) {
                    throw new SQLException("This request key identifies a different payment.", "23505");
                }
                return existing;
            }
            var transactionId = UUID.randomUUID();
            try (var insert = db.prepareStatement("""
                    INSERT INTO payment_transactions(clinic_id,branch_id,id,invoice_id,recorded_by,kind,
                                                     method,amount,related_payment_id,reference,idempotency_key)
                    VALUES (hms_clinic_id(),hms_branch_id(),?,?,hms_actor_id(),?,?,?,?,?,?)
                    """)) {
                insert.setObject(1, transactionId);
                insert.setString(2, invoiceId);
                insert.setString(3, refund ? "REFUND" : "PAYMENT");
                insert.setString(4, method.name());
                insert.setBigDecimal(5, money);
                insert.setObject(6, originalPayment);
                insert.setString(7, reference);
                insert.setObject(8, retryKey);
                insert.executeUpdate();
            }
            return new Transaction(transactionId, invoiceId, actor.userId(), refund, method, money, originalPayment, reference);
        });
    }

    public void createPlan(Actor actor, String invoiceId, List<Installment> installments) throws SQLException {
        requireCashier(actor);
        var schedule = List.copyOf(installments);
        if (schedule.isEmpty() || schedule.size() > Short.MAX_VALUE)
            throw new IllegalArgumentException("An installment plan must contain 1 to 32767 payments.");
        BigDecimal total = BigDecimal.ZERO;
        LocalDate previousDue = null;
        for (var installment : schedule) {
            LocalDate due = Objects.requireNonNull(installment.dueOn());
            if (previousDue != null && !due.isAfter(previousDue)) throw new IllegalArgumentException("Order installments by due date.");
            previousDue = due;
            total = total.add(positiveMoney(installment.amount()));
        }
        BigDecimal plannedTotal = total;
        database.run(actor, db -> {
            BigDecimal bill;
            try (var lock = db.prepareStatement("""
                    SELECT gross-discount FROM invoices WHERE clinic_id=hms_clinic_id() AND branch_id=hms_branch_id()
                        AND id=? AND voided_at IS NULL AND deleted_at IS NULL FOR UPDATE
                    """)) {
                lock.setString(1, invoiceId);
                try (var row = lock.executeQuery()) {
                    if (!row.next()) throw new SQLException("Invoice is unavailable.", "23514");
                    bill = row.getBigDecimal(1);
                }
            }
            try (var statement = db.prepareStatement("""
                    SELECT coalesce(sum(CASE WHEN kind='REFUND' THEN -amount ELSE amount END),0)
                    FROM payment_transactions WHERE clinic_id=hms_clinic_id() AND branch_id=hms_branch_id() AND invoice_id=?
                    """)) {
                statement.setString(1, invoiceId);
                try (var row = statement.executeQuery()) {
                    row.next();
                    if (bill.subtract(row.getBigDecimal(1)).compareTo(plannedTotal) != 0)
                        throw new SQLException("Installments must add up to the outstanding balance.", "23514");
                }
            }
            try (var insert = db.prepareStatement("""
                    INSERT INTO installment_plans(clinic_id,branch_id,invoice_id,sequence,due_on,amount)
                    VALUES (hms_clinic_id(),hms_branch_id(),?,?,?,?)
                    """)) {
                int sequence = 0;
                for (var installment : schedule) {
                    insert.setString(1, invoiceId);
                    insert.setInt(2, ++sequence);
                    insert.setObject(3, installment.dueOn());
                    insert.setBigDecimal(4, installment.amount());
                    insert.addBatch();
                }
                insert.executeBatch();
            }
            return null;
        });
    }

    public List<DailyTotal> dailyTotals(Actor actor, String cashierId, LocalDate businessDate) throws SQLException {
        requireCashier(actor);
        if (actor.role() == ClinicDatabase.Role.CASHIER && !actor.userId().equals(cashierId)) throw denied();
        return database.run(actor, db -> {
            try (var statement = db.prepareStatement("""
                    SELECT p.method,i.currency,
                           coalesce(sum(p.amount) FILTER (WHERE p.kind='PAYMENT'),0),
                           coalesce(sum(p.amount) FILTER (WHERE p.kind='REFUND'),0)
                    FROM payment_transactions p
                    JOIN invoices i ON i.clinic_id=p.clinic_id AND i.branch_id=p.branch_id AND i.id=p.invoice_id
                    JOIN branches b ON b.clinic_id=p.clinic_id AND b.id=p.branch_id
                    WHERE p.clinic_id=hms_clinic_id() AND p.branch_id=hms_branch_id() AND p.recorded_by=?
                      AND p.recorded_at >= (?::date::timestamp AT TIME ZONE b.time_zone)
                      AND p.recorded_at < ((?::date + 1)::timestamp AT TIME ZONE b.time_zone)
                      AND p.kind IN ('PAYMENT','REFUND')
                    GROUP BY p.method,i.currency ORDER BY p.method,i.currency
                    """)) {
                statement.setString(1, cashierId);
                statement.setObject(2, businessDate);
                statement.setObject(3, businessDate);
                try (var result = statement.executeQuery()) {
                    var totals = new ArrayList<DailyTotal>();
                    while (result.next()) {
                        totals.add(new DailyTotal(Method.valueOf(result.getString(1)), result.getString(2),
                                result.getBigDecimal(3), result.getBigDecimal(4)));
                    }
                    return List.copyOf(totals);
                }
            }
        });
    }

    private static Transaction findRetry(Connection db, UUID retryKey) throws SQLException {
        try (var statement = db.prepareStatement("""
                SELECT id,invoice_id,recorded_by,kind,method,amount,related_payment_id,reference
                FROM payment_transactions WHERE clinic_id=hms_clinic_id() AND branch_id=hms_branch_id() AND idempotency_key=?
                """)) {
            statement.setObject(1, retryKey);
            try (var row = statement.executeQuery()) {
                if (!row.next()) return null;
                if ("LEGACY_SETTLEMENT".equals(row.getString(4)))
                    throw new SQLException("This key is already in use.", "23505");
                return new Transaction(row.getObject(1, UUID.class), row.getString(2), row.getString(3),
                        "REFUND".equals(row.getString(4)), Method.valueOf(row.getString(5)), row.getBigDecimal(6),
                        row.getObject(7, UUID.class), row.getString(8));
            }
        }
    }

    private static BigDecimal positiveMoney(BigDecimal amount) {
        BigDecimal result = Objects.requireNonNull(amount).setScale(2, RoundingMode.UNNECESSARY);
        if (result.signum() <= 0 || result.precision() > 18)
            throw new IllegalArgumentException("Enter a positive amount with at most two decimal places.");
        return result;
    }

    private static void requireCashier(Actor actor) throws SQLException {
        if (actor.role() != ClinicDatabase.Role.ADMIN && actor.role() != ClinicDatabase.Role.CASHIER) throw denied();
    }

    private static SQLException denied() {
        return new SQLException("This role cannot access the requested billing operation.", "42501");
    }
}
