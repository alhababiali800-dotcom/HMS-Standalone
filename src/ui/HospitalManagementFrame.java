package ui;

import models.AdminStaff;
import models.Appointment;
import models.ClinicalRecords;
import models.Doctor;
import models.MedicalManager;
import models.Patient;
import models.User;
import utils.HospitalFeatureService;
import utils.HospitalService;
import utils.ValidationException;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.table.AbstractTableModel;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** Role-aware desktop interface for hospital administration and clinical workflows. */
public class HospitalManagementFrame extends JFrame {
    private final HospitalService core;
    private final HospitalFeatureService features;
    private User currentUser;
    private final UserTableModel userModel = new UserTableModel();
    private final AppointmentTableModel appointmentModel = new AppointmentTableModel();
    private final JTable userTable = new JTable(userModel);
    private final JTable appointmentTable = new JTable(appointmentModel);

    public HospitalManagementFrame(HospitalService core, HospitalFeatureService features, User currentUser) {
        super("APU Medical Centre — Hospital Management System");
        this.core = core; this.features = features; this.currentUser = currentUser;
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setSize(1120, 700); setLocationRelativeTo(null);
        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("My profile", buildProfilePanel());
        if (!(currentUser instanceof MedicalManager)) tabs.addTab("Appointments", buildAppointmentsPanel());
        if (currentUser instanceof AdminStaff) tabs.addTab("Users & logins", buildUsersPanel());
        for (HospitalFeatureService.Module module : HospitalFeatureService.Module.values()) {
            if (features.canAccess(module, currentUser)) tabs.addTab(module.title(), buildModulePanel(module));
        }
        if (currentUser instanceof AdminStaff || currentUser instanceof MedicalManager) tabs.addTab("Reports", buildReportsPanel());
        add(tabs, BorderLayout.CENTER);

        JPanel bottom = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        bottom.add(button("Log out", this::logout));
        add(bottom, BorderLayout.SOUTH);

        refresh();
    }

    private JPanel buildProfilePanel() {
        JPanel panel = new JPanel(new BorderLayout(8, 8)); panel.setBorder(BorderFactory.createEmptyBorder(22, 22, 22, 22));
        panel.add(new JLabel("Signed in as " + currentUser.getName() + " — " + currentUser.getRole() + " (" + currentUser.getUserId() + ")"), BorderLayout.NORTH);
        JTextField[] fields = {new JTextField(currentUser.getName()), new JTextField(currentUser.getEmail()), new JTextField(currentUser.getPhoneNumber())};
        JPanel details = form(); addRow(details, "Name", fields[0]); addRow(details, "Email", fields[1]); addRow(details, "Phone", fields[2]);
        if (currentUser instanceof Patient p) { addRow(details, "Date of birth", new JLabel(p.getDateOfBirth())); addRow(details, "Medical record number", new JLabel(p.getMedicalRecordNumber())); }
        if (currentUser instanceof Doctor d) { addRow(details, "Specialization", new JLabel(d.getSpecialization())); addRow(details, "License number", new JLabel(d.getLicenseNumber())); }
        if (currentUser instanceof MedicalManager m) addRow(details, "Department", new JLabel(m.getDepartment()));
        panel.add(details, BorderLayout.CENTER);
        panel.add(button("Save profile", () -> {
            try {
                String[] old = HospitalService.userDetails(currentUser);
                User updated = HospitalService.createUser(currentUser.getRole(), currentUser.getUserId(), fields[0].getText(), fields[1].getText(), fields[2].getText(), old[0], old[1]);
                features.updateUser(updated); currentUser = updated; refresh();
                JOptionPane.showMessageDialog(this, "Profile saved.");
            } catch (Exception ex) { showError(ex); }
        }), BorderLayout.SOUTH);
        return panel;
    }
    private JPanel buildUsersPanel() {
        configureTable(userTable);
        JPanel panel = basePanel(userTable);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT));

        actions.add(button("Add User", () -> showUserDialog(null)));
        actions.add(button("Edit User", () -> {
            User user = selectedUser();
            if (user == null) noSelection();
            else showUserDialog(user);
        }));
        actions.add(button("Delete User", this::deleteSelectedUser));
        actions.add(button("Create login", this::createLogin));
        actions.add(button("Refresh", this::refresh));

        panel.add(actions, BorderLayout.SOUTH);
        return panel;
    }

    private JPanel buildAppointmentsPanel() {
    configureTable(appointmentTable);
    JPanel panel = basePanel(appointmentTable);
    JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT));

    if (currentUser instanceof Patient) {
        actions.add(button("Browse slots & book", () -> bookFromRoster(null)));
        actions.add(button("Reschedule", () -> {
            Appointment a = selectedAppointment();
            if (a == null) noSelection();
            else bookFromRoster(a);
        }));
        actions.add(button("Cancel booking", this::deleteSelectedAppointment));
    }

    actions.add(button("Refresh", this::refresh));
    panel.add(actions, BorderLayout.SOUTH);
    return panel;
}

    private JPanel buildModulePanel(HospitalFeatureService.Module module) {
        String[] columns = module.fields(); EntityTableModel model = new EntityTableModel(columns);
        JTable table = new JTable(model); configureTable(table);
        JPanel panel = basePanel(table); JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT));
        if (features.canEdit(module, currentUser)) {
            actions.add(button("Add", () -> showRecordDialog(module, model, table, -1)));
            actions.add(button("Edit selected", () -> showRecordDialog(module, model, table, selectedModelRow(table))));
            actions.add(button("Delete selected", () -> deleteRecord(module, model, table)));
        }
        actions.add(button("Refresh", () -> model.setRows(features.getRows(module, currentUser))));
        panel.add(actions, BorderLayout.SOUTH);
        model.setRows(features.getRows(module, currentUser));
        return panel;
    }

    private JPanel buildReportsPanel() {
        EntityTableModel model = new EntityTableModel(new String[]{"Hospital metric", "Current value"});
        JTable table = new JTable(model); configureTable(table); model.setRows(features.reportRows());
        JPanel panel = basePanel(table); panel.add(new JLabel("Operational counts, pending clinical requests, feedback, and net invoiced revenue."), BorderLayout.NORTH);
        panel.add(button("Refresh report", () -> model.setRows(features.reportRows())), BorderLayout.SOUTH); return panel;
    }

    private void showRecordDialog(HospitalFeatureService.Module module, EntityTableModel model, JTable table, int viewIndex) {
        boolean editing = viewIndex >= 0;
        String[] labels = module.fields(); String[] initial = new String[labels.length];
        String key = null;
        if (editing) {
            int modelIndex = table.convertRowIndexToModel(viewIndex);
            initial = model.row(modelIndex).clone(); key = initial[0];
        } else {
            java.util.Arrays.fill(initial, "");
            if (labels.length > 0) initial[0] = module.name().substring(0, Math.min(2, module.name().length())) + String.format("%03d", model.getRowCount() + 1);
            if (module == HospitalFeatureService.Module.ASSETS && labels.length > 2) initial[2] = "Ward";
            if (module == HospitalFeatureService.Module.REQUESTS && labels.length > 4) { initial[4] = "Lab"; initial[6] = "Pending"; }
            if (module == HospitalFeatureService.Module.FEEDBACK && labels.length > 4) initial[4] = LocalDate.now().toString();
            if (module == HospitalFeatureService.Module.ASSESSMENTS && labels.length > 4) initial[4] = LocalDate.now().toString();
            if (module == HospitalFeatureService.Module.PRESCRIPTIONS && labels.length > 3) initial[3] = LocalDate.now().toString();
            if (module == HospitalFeatureService.Module.SHIFTS && labels.length > 3) initial[3] = LocalDate.now().toString();
            if (module == HospitalFeatureService.Module.INVOICES && labels.length > 3) { initial[3] = LocalDate.now().toString(); initial[8] = "Open"; }
        }
        JTextField[] inputs = new JTextField[labels.length]; JPanel form = form();
        for (int i = 0; i < labels.length; i++) {
            inputs[i] = new JTextField(initial[i]);
            if (i == 0 && editing) inputs[i].setEditable(false);
            if (module == HospitalFeatureService.Module.ASSESSMENTS && (i == 7 || i == 8)) inputs[i].setEditable(false);
            if (module == HospitalFeatureService.Module.INVOICES && i == 7) inputs[i].setEditable(false);
            addRow(form, labels[i], inputs[i]);
        }
        if (JOptionPane.showConfirmDialog(this, new JScrollPane(form), (editing ? "Edit " : "Add ") + module.title(),
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return;
        String[] values = java.util.Arrays.stream(inputs).map(JTextField::getText).toArray(String[]::new);
        try {
            if (editing) features.updateByKey(module, key, values, currentUser); else features.add(module, values, currentUser);
            model.setRows(features.getRows(module, currentUser));
        } catch (Exception ex) { showError(ex); }
    }

    private void deleteRecord(HospitalFeatureService.Module module, EntityTableModel model, JTable table) {
        int index = selectedModelRow(table); if (index < 0) { noSelection(); return; }
        String key = model.row(table.convertRowIndexToModel(index))[0];
        if (JOptionPane.showConfirmDialog(this, "Delete this record?", "Confirm", JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;
        try { features.deleteByKey(module, key, currentUser); model.setRows(features.getRows(module, currentUser)); }
        catch (Exception ex) { showError(ex); }
    }

    
    private void showUserDialog(User existing) {
        JComboBox<String> role = new JComboBox<>(new String[]{
                "Patient", "Doctor", "Administrative Staff", "Medical Manager"
        });

        JTextField id = new JTextField(existing == null ? "" : existing.getUserId());
        JTextField name = new JTextField(existing == null ? "" : existing.getName());
        JTextField email = new JTextField(existing == null ? "" : existing.getEmail());
        JTextField phone = new JTextField(existing == null ? "" : existing.getPhoneNumber());

        JTextField detailOne = new JTextField();
        JTextField detailTwo = new JTextField();

        if (existing != null) {
            role.setSelectedItem(existing.getRole());
            String[] detail = HospitalService.userDetails(existing);
            detailOne.setText(detail[0]);
            detailTwo.setText(detail[1]);
            id.setEditable(false);
        }

        JPanel panel = new JPanel(new GridLayout(0, 2, 8, 8));

        addRow(panel, "Role", role);
        addRow(panel, "User ID", id);
        addRow(panel, "Name", name);
        addRow(panel, "Email", email);
        addRow(panel, "Phone", phone);

        Runnable roleFields = () -> {
            String r = (String) role.getSelectedItem();

            // Remove old detail fields
            while (panel.getComponentCount() > 10) {
                panel.remove(panel.getComponentCount() - 1);
            }

            if (r.equals("Patient")) {
                addRow(panel, "Date of birth (YYYY-MM-DD)", detailOne);
                addRow(panel, "Medical record number", detailTwo);
            } else if (r.equals("Doctor")) {
                addRow(panel, "Specialization", detailOne);
                addRow(panel, "License number", detailTwo);
            } else if (r.equals("Medical Manager")) {
                addRow(panel, "Department", detailOne);
            }

            panel.revalidate();
            panel.repaint();
        };

        role.addActionListener(e -> roleFields.run());
        roleFields.run();

        if (JOptionPane.showConfirmDialog(
                this,
                panel,
                existing == null ? "Add user" : "Edit user",
                JOptionPane.OK_CANCEL_OPTION
        ) != JOptionPane.OK_OPTION) return;

        try {
            User user = HospitalService.createUser(
                    (String) role.getSelectedItem(),
                    id.getText(),
                    name.getText(),
                    email.getText(),
                    phone.getText(),
                    detailOne.getText(),
                    detailTwo.getText()
            );

            if (existing == null) core.addUser(user);
            else features.updateUser(user);

            refresh();
        } catch (Exception ex) {
            showError(ex);
        }
    }

    private void createLogin() {
        List<User> users = core.getUsers().stream()
                .filter(u -> !features.hasLogin(u.getUserId()))
                .toList();

        if (users.isEmpty()) {
            showError(new ValidationException("All users already have a login."));
            return;
        }

        JComboBox<UserChoice> user = new JComboBox<>(
                users.stream()
                        .map(UserChoice::new)
                        .toArray(UserChoice[]::new)
        );

        JTextField username = new JTextField();
        JPasswordField password = new JPasswordField();
        JPanel panel = form();

        addRow(panel, "User", user);
        addRow(panel, "Username", username);
        addRow(panel, "Password (8+ characters)", password);

        if (JOptionPane.showConfirmDialog(
                this,
                panel,
                "Create user login",
                JOptionPane.OK_CANCEL_OPTION
        ) != JOptionPane.OK_OPTION) return;

        try {
            User selectedUser = ((UserChoice) user.getSelectedItem()).user;

            features.createLoginForUser(
                    selectedUser.getUserId(),
                    username.getText(),
                    password.getPassword()
            );

            JOptionPane.showMessageDialog(this, "Login created.");
        } catch (Exception ex) {
            showError(ex);
        }
    }

    private void bookFromRoster(Appointment existing) {
        List<User> doctors = core.getUsers().stream().filter(Doctor.class::isInstance).toList();
        if (doctors.isEmpty()) { showError(new ValidationException("There are no doctors registered yet.")); return; }
        JComboBox<UserChoice> doctor = new JComboBox<>(doctors.stream().map(UserChoice::new).toArray(UserChoice[]::new));
        JTextField date = new JTextField(existing == null ? LocalDate.now().plusDays(1).toString() : existing.getDate());
        if (existing != null) selectChoice(doctor, existing.getDoctorId());
        JPanel criteria = form(); addRow(criteria, "Doctor", doctor); addRow(criteria, "Date (YYYY-MM-DD)", date);
        if (JOptionPane.showConfirmDialog(this, criteria, existing == null ? "Find consultation slots" : "Find a new slot", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
        User selectedDoctor = ((UserChoice) doctor.getSelectedItem()).user;
        try {
            List<String> slots = features.getAvailableSlots(selectedDoctor.getUserId(), currentUser.getUserId(), date.getText(), existing == null ? "" : existing.getAppointmentId());
            if (slots.isEmpty()) { showError(new ValidationException("No free 30-minute slots are rostered for that doctor and date.")); return; }
            JComboBox<String> time = new JComboBox<>(slots.toArray(String[]::new));
            JPanel choice = form(); addRow(choice, "Available start time", time);
            if (JOptionPane.showConfirmDialog(this, choice, existing == null ? "Book selected slot" : "Confirm reschedule", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
            String id = existing == null ? "AP" + String.format("%03d", core.getAppointments().size() + 1) : existing.getAppointmentId();
            Appointment appointment = new Appointment(id, currentUser.getUserId(), selectedDoctor.getUserId(), date.getText().trim(), (String) time.getSelectedItem(), "Booked");
            if (existing == null) core.addAppointment(appointment); else core.updateAppointment(appointment);
            refresh();
        } catch (Exception ex) { showError(ex); }
    }

    private void showAppointmentDialog(Appointment existing) {
        List<User> patients = core.getUsers().stream().filter(Patient.class::isInstance).filter(u -> !(currentUser instanceof Patient) || u.getUserId().equalsIgnoreCase(currentUser.getUserId())).toList();
        List<User> doctors = core.getUsers().stream().filter(Doctor.class::isInstance).toList();
        if (patients.isEmpty() || doctors.isEmpty()) { showError(new ValidationException("Add at least one patient and doctor first.")); return; }
        JComboBox<UserChoice> patient = new JComboBox<>(patients.stream().map(UserChoice::new).toArray(UserChoice[]::new));
        JComboBox<UserChoice> doctor = new JComboBox<>(doctors.stream().map(UserChoice::new).toArray(UserChoice[]::new));
        JTextField id = new JTextField(existing == null ? "AP" + String.format("%03d", core.getAppointments().size() + 1) : existing.getAppointmentId());
        JTextField date = new JTextField(existing == null ? LocalDate.now().plusDays(1).toString() : existing.getDate());
        JTextField time = new JTextField(existing == null ? "09:00" : existing.getTime());
        JComboBox<String> status = new JComboBox<>(new String[]{"Booked", "Completed", "Cancelled"});
        if (existing != null) { selectChoice(patient, existing.getPatientId()); selectChoice(doctor, existing.getDoctorId()); status.setSelectedItem(existing.getStatus()); id.setEditable(false); }
        if (currentUser instanceof Patient) selectChoice(patient, currentUser.getUserId());
        if (currentUser instanceof Patient) patient.setEnabled(false);
        JPanel panel = form(); addRow(panel, "Appointment ID", id); addRow(panel, "Patient", patient); addRow(panel, "Doctor", doctor);
        addRow(panel, "Date (YYYY-MM-DD)", date); addRow(panel, "Time (HH:MM)", time); addRow(panel, "Status", status);
        if (JOptionPane.showConfirmDialog(this, panel, existing == null ? "Book appointment" : "Reschedule / update appointment", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
        try {
            User p = ((UserChoice) patient.getSelectedItem()).user; User d = ((UserChoice) doctor.getSelectedItem()).user;
            Appointment a = new Appointment(id.getText(), p.getUserId(), d.getUserId(), date.getText(), time.getText(), (String) status.getSelectedItem());
            if (existing == null) core.addAppointment(a); else core.updateAppointment(a); refresh();
        } catch (Exception ex) { showError(ex); }
    }

    private void deleteSelectedUser() {
        User user = selectedUser(); if (user == null) { noSelection(); return; }
        if (confirm("Delete " + user.getName() + " (" + user.getUserId() + ")?")) runAction(() -> features.deleteUser(user.getUserId()));
    }
    private void deleteSelectedAppointment() {
        Appointment a = selectedAppointment(); if (a == null) { noSelection(); return; }
        if (!confirm(currentUser instanceof Patient ? "Cancel this appointment?" : "Delete appointment " + a.getAppointmentId() + "?")) return;
        if (currentUser instanceof Patient) {
            Appointment cancelled = new Appointment(a.getAppointmentId(), a.getPatientId(), a.getDoctorId(), a.getDate(), a.getTime(), "Cancelled");
            runAction(() -> core.updateAppointment(cancelled));
        } else runAction(() -> core.deleteAppointment(a.getAppointmentId()));
    }

    private User selectedUser() { int row = userTable.getSelectedRow(); return row < 0 ? null : userModel.row(userTable.convertRowIndexToModel(row)); }
    private Appointment selectedAppointment() { int row = appointmentTable.getSelectedRow(); return row < 0 ? null : appointmentModel.row(appointmentTable.convertRowIndexToModel(row)); }
    private static int selectedModelRow(JTable table) { return table.getSelectedRow(); }
    private static void selectChoice(JComboBox<UserChoice> combo, String id) { for (int i = 0; i < combo.getItemCount(); i++) if (combo.getItemAt(i).user.getUserId().equalsIgnoreCase(id)) combo.setSelectedIndex(i); }
    private boolean confirm(String message) { return JOptionPane.showConfirmDialog(this, message, "Confirm", JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION; }
    private void noSelection() { showError(new ValidationException("Select a row first.")); }
    private void runAction(IoAction action) { try { action.run(); refresh(); } catch (Exception ex) { showError(ex); } }

    private void logout() {
        dispose();
        Main.showLogin();
    }

    private void refresh() { userModel.setRows(core.getUsers()); appointmentModel.setRows(core.getAppointments(), core.getUsers(), currentUser); }
    private void showError(Exception ex) { JOptionPane.showMessageDialog(this, ex.getMessage(), "Unable to complete action", JOptionPane.ERROR_MESSAGE); }
    private JButton button(String label, Runnable action) { JButton b = new JButton(label); b.addActionListener(e -> action.run()); return b; }
    private static JPanel form() { JPanel panel = new JPanel(new GridLayout(0, 2, 8, 8)); panel.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8)); return panel; }
    private static void addRow(JPanel panel, String label, Component input) { panel.add(new JLabel(label)); panel.add(input); }
    private static void addRow(JPanel panel, Component label, Component input) { panel.add(label); panel.add(input); }
    private static JPanel basePanel(JTable table) { JPanel panel = new JPanel(new BorderLayout(8, 8)); panel.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12)); panel.add(new JScrollPane(table), BorderLayout.CENTER); return panel; }
    private static void configureTable(JTable table) { table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION); table.setAutoCreateRowSorter(true); table.setFillsViewportHeight(true); }

    @FunctionalInterface private interface IoAction { void run() throws Exception; }
    private static final class UserChoice { final User user; UserChoice(User user) { this.user = user; } public String toString() { return user.getName() + " (" + user.getUserId() + ")"; } }
    private static final class EntityTableModel extends AbstractTableModel {
        private final String[] columns; private List<String[]> rows = List.of();
        EntityTableModel(String[] columns) { this.columns = columns.clone(); }
        void setRows(List<String[]> rows) { this.rows = rows; fireTableDataChanged(); }
        String[] row(int index) { return rows.get(index); }
        public int getRowCount() { return rows.size(); } public int getColumnCount() { return columns.length; }
        public String getColumnName(int column) { return columns[column]; }
        public Object getValueAt(int row, int column) { return rows.get(row)[column]; }
    }
    private static final class UserTableModel extends AbstractTableModel {
        private final String[] columns = {"ID", "Name", "Role", "Email", "Phone", "Details"}; private List<User> rows = List.of();
        void setRows(List<User> rows) { this.rows = rows; fireTableDataChanged(); }
        User row(int index) { return rows.get(index); }
        public int getRowCount() { return rows.size(); } public int getColumnCount() { return columns.length; }
        public String getColumnName(int column) { return columns[column]; }
        public Object getValueAt(int row, int column) {
            User u = rows.get(row); String detail = ""; String[] d = HospitalService.userDetails(u);
            if (u instanceof Patient) detail = "DOB " + d[0] + " · MRN " + d[1];
            else if (u instanceof Doctor) detail = d[0] + " · License " + d[1];
            else if (u instanceof MedicalManager) detail = d[0];
            return switch (column) { case 0 -> u.getUserId(); case 1 -> u.getName(); case 2 -> u.getRole(); case 3 -> u.getEmail(); case 4 -> u.getPhoneNumber(); default -> detail; };
        }
    }
    private static final class AppointmentTableModel extends AbstractTableModel {
        private final String[] columns = {"ID", "Patient", "Doctor", "Date", "Time", "Status"}; private List<Appointment> rows = List.of(); private List<User> users = List.of();
        void setRows(List<Appointment> appointments, List<User> users, User viewer) {
            this.users = users; ArrayList<Appointment> visible = new ArrayList<>();
            for (Appointment a : appointments) if (!(viewer instanceof Patient p) || a.getPatientId().equalsIgnoreCase(p.getUserId())) {
                if (!(viewer instanceof Doctor d) || a.getDoctorId().equalsIgnoreCase(d.getUserId())) visible.add(a);
            }
            rows = List.copyOf(visible); fireTableDataChanged();
        }
        Appointment row(int index) { return rows.get(index); }
        public int getRowCount() { return rows.size(); } public int getColumnCount() { return columns.length; }
        public String getColumnName(int column) { return columns[column]; }
        public Object getValueAt(int row, int column) {
            Appointment a = rows.get(row); String patient = nameFor(a.getPatientId()), doctor = nameFor(a.getDoctorId());
            return switch (column) { case 0 -> a.getAppointmentId(); case 1 -> patient; case 2 -> doctor; case 3 -> a.getDate(); case 4 -> a.getTime(); default -> a.getStatus(); };
        }
        private String nameFor(String id) { for (User user : users) if (user.getUserId().equalsIgnoreCase(id)) return user.getName() + " (" + id + ")"; return id; }
    }
}