package ui;

import models.AdminStaff;
import models.Appointment;
import models.Doctor;
import models.MedicalManager;
import models.Patient;
import models.User;
import utils.HospitalFeatureService;
import utils.HospitalFeatureService.Module;
import utils.HospitalService;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static ui.HmsTheme.*;
import static ui.UiText.t;

final class OverviewPanel extends JPanel {
    private record Metric(String label, String value) { }
    private final User viewer;
    private final HospitalFeatureService features;
    private final List<User> users;
    private final List<Appointment> appointments;
    private final Consumer<String> open;
    private final Runnable book;

    OverviewPanel(HospitalService core, HospitalFeatureService features, User viewer, Consumer<String> open, Runnable book) {
        super(new BorderLayout());
        this.features = features;
        this.viewer = viewer;
        this.open = open;
        this.book = book;
        users = core.getUsers();
        appointments = core.getAppointments().stream().filter(this::isVisible).toList();
        setBackground(CANVAS);

        JPanel body = panel(new BorderLayout(0, 16), CANVAS);
        JPanel top = panel(new BorderLayout(0, 16), CANVAS);
        top.add(banner(), BorderLayout.NORTH);
        top.add(metrics(), BorderLayout.CENTER);
        body.add(top, BorderLayout.NORTH);

        JPanel work = panel(new BorderLayout(14, 0), CANVAS);
        work.add(schedule(), BorderLayout.CENTER);
        work.add(shortcuts(), BorderLayout.LINE_END);
        body.add(work, BorderLayout.CENTER);
        add(body, BorderLayout.CENTER);
    }

    private boolean isVisible(Appointment appointment) {
        return switch (viewer) {
            case Patient patient -> appointment.getPatientId().equalsIgnoreCase(patient.getUserId());
            case Doctor doctor -> appointment.getDoctorId().equalsIgnoreCase(doctor.getUserId());
            case AdminStaff ignored -> true;
            default -> false;
        };
    }

    private JPanel banner() {
        JPanel hero = hero(new BorderLayout(16, 10));
        hero.setBorder(padding(20, 24, 20));
        JPanel copy = panel(new BorderLayout(0, 7), NAVY);
        copy.setOpaque(false);
        copy.add(label(t(viewer.getRole()), 13, Font.BOLD, MINT), BorderLayout.NORTH);
        JLabel name = label(UiText.format("Welcome, %s", viewer.getName()), 29, Font.BOLD, SURFACE);
        name.setToolTipText(viewer.getName());
        copy.add(name, BorderLayout.CENTER);
        hero.add(copy, BorderLayout.CENTER);
        JComponent signal = new JComponent() {
            @Override public Dimension getPreferredSize() { return new Dimension(135, 67); }
            @Override protected void paintComponent(Graphics graphics) {
                Graphics2D g = (Graphics2D) graphics.create();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int mid = getHeight() / 2;
                g.setColor(NAV_SELECTED);
                g.drawRoundRect(4, 2, getWidth() - 9, getHeight() - 5, 18, 18);
                g.setStroke(new BasicStroke(2, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.setColor(MINT);
                g.drawPolyline(new int[]{19, 39, 50, 60, 72, 83, 91, 115},
                        new int[]{mid, mid, mid - 13, mid + 14, mid - 23, mid + 6, mid, mid}, 8);
                g.dispose();
            }
        };
        hero.add(signal, BorderLayout.LINE_END);
        return hero;
    }

    private JPanel metrics() {
        List<Metric> cells = new ArrayList<>();
        LocalDate today = LocalDate.now();
        if (viewer instanceof MedicalManager) {
            for (String[] row : features.reportRows(viewer)) cells.add(new Metric(row[0], row[1]));
        } else {
            cells.add(new Metric("Today's appointments", Long.toString(appointments.stream()
                    .filter(a -> a.getDate().equals(today.toString()) && !a.getStatus().equals("Cancelled")).count())));
            cells.add(new Metric("Upcoming appointments", Long.toString(upcoming().size())));
            if (viewer instanceof AdminStaff) cells.add(new Metric("Registered users", Integer.toString(users.size())));
            else cells.add(new Metric("Completed visits", Long.toString(appointments.stream().filter(a -> a.getStatus().equals("Completed")).count())));
        }
        JPanel row = panel(new GridLayout(1, 0, 13, 0), CANVAS);
        for (Metric metric : cells) {
            JPanel tile = card(new BorderLayout(0, 5));
            tile.setBorder(padding(13, 16, 13));
            JLabel caption = label(t(metric.label()), 13, Font.BOLD, MUTED);
            caption.setToolTipText(t(metric.label()));
            tile.add(caption, BorderLayout.NORTH);
            tile.add(label(metric.value(), 29, Font.BOLD, ACCENT), BorderLayout.CENTER);
            row.add(tile);
        }
        return row;
    }

    private List<Appointment> upcoming() {
        LocalDateTime now = LocalDateTime.now();
        return appointments.stream().filter(a -> a.getStatus().equals("Booked"))
                .filter(a -> LocalDateTime.parse(a.getDate() + "T" + a.getTime()).isAfter(now)).toList();
    }

    private JPanel schedule() {
        boolean manager = viewer instanceof MedicalManager;
        JPanel section = card(new BorderLayout(0, 12));
        section.setBorder(padding(14, 16, 14));
        String title = manager ? "Doctor shifts" : "Upcoming appointments";
        JPanel head = panel(new BorderLayout(10, 0), SURFACE);
        head.setOpaque(false);
        head.add(label(t(title), 17, Font.BOLD, TEXT), BorderLayout.CENTER);
        head.add(button(manager ? "Browse doctor shifts" : "View schedule", () -> open.accept(manager ? "Doctor shifts" : "Appointments")), BorderLayout.LINE_END);
        section.add(head, BorderLayout.NORTH);

        List<String[]> rows = manager ? features.getRows(Module.SHIFTS, viewer).stream()
                .filter(row -> !LocalDate.parse(row[3]).isBefore(LocalDate.now()))
                .sorted(java.util.Comparator.comparing(row -> row[3] + row[4])).limit(8)
                .map(row -> new String[]{name(row[1]), row[3], row[4], row[5]}).toList()
                : upcoming().stream().limit(8).map(a -> new String[]{a.getAppointmentId(),
                name(viewer instanceof Patient ? a.getDoctorId() : a.getPatientId()),
                a.getDate(), a.getTime(), t(a.getStatus())}).toList();
        if (rows.isEmpty()) {
            JLabel empty = label(t(manager ? "No records found" : "No upcoming appointments"), 14, Font.PLAIN, MUTED);
            empty.setHorizontalAlignment(SwingConstants.CENTER);
            section.add(empty, BorderLayout.CENTER);
            return section;
        }
        String[] columns = manager ? new String[]{"Doctor", "Date", "Start", "End"}
                : new String[]{"ID", viewer instanceof Patient ? "Doctor" : "Patient", "Date", "Time", "Status"};
        JTable table = new JTable(new AbstractTableModel() {
            @Override public int getRowCount() { return rows.size(); }
            @Override public int getColumnCount() { return columns.length; }
            @Override public String getColumnName(int column) { return t(columns[column]); }
            @Override public Object getValueAt(int row, int column) { return rows.get(row)[column]; }
        });
        styleTable(table);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(BorderFactory.createLineBorder(BORDER));
        scroll.getViewport().setBackground(SURFACE);
        section.add(scroll, BorderLayout.CENTER);
        return section;
    }

    private String name(String id) {
        return users.stream().filter(user -> user.getUserId().equalsIgnoreCase(id)).findFirst().map(User::getName).orElse(id);
    }

    private JPanel shortcuts() {
        JPanel section = card(new BorderLayout(0, 13));
        section.setPreferredSize(new Dimension(240, 0));
        section.setBorder(padding(14, 13, 14));
        section.add(label(t("Quick actions"), 17, Font.BOLD, TEXT), BorderLayout.NORTH);
        JPanel actions = panel(new GridLayout(0, 1, 0, 9), SURFACE);
        actions.setOpaque(false);
        if (viewer instanceof AdminStaff || viewer instanceof Patient) actions.add(primary("Book an appointment", book));
        if (viewer instanceof AdminStaff) {
            actions.add(button("Manage users", () -> open.accept("Users & logins")));
            actions.add(button("Billing invoices", () -> open.accept("Billing invoices")));
            actions.add(button("Open reports", () -> open.accept("Reports")));
        } else if (viewer instanceof Doctor) {
            actions.add(primary("View schedule", () -> open.accept("Appointments")));
            actions.add(button("Open clinical records", () -> open.accept("Medical assessments")));
            actions.add(button("Lab / imaging requests", () -> open.accept("Lab / imaging requests")));
        } else if (viewer instanceof MedicalManager) {
            actions.add(primary("Browse doctor shifts", () -> open.accept("Doctor shifts")));
            actions.add(button("Departments", () -> open.accept("Departments")));
            actions.add(button("Open reports", () -> open.accept("Reports")));
        } else {
            actions.add(button("Prescriptions", () -> open.accept("Prescriptions")));
            actions.add(button("Billing invoices", () -> open.accept("Billing invoices")));
        }
        JPanel flow = panel(new BorderLayout(), SURFACE);
        flow.setOpaque(false);
        flow.add(actions, BorderLayout.NORTH);
        section.add(flow, BorderLayout.CENTER);
        return section;
    }
}
