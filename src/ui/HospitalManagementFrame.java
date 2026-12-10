package ui;

import models.AdminStaff;
import models.Appointment;
import models.Doctor;
import models.MedicalManager;
import models.Patient;
import models.User;
import utils.HospitalFeatureService;
import utils.HospitalService;
import utils.ValidationException;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.ScrollPaneConstants;
import javax.swing.JSpinner;
import javax.swing.SpinnerDateModel;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.RowFilter;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.TableModel;
import javax.swing.table.TableRowSorter;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.io.IOException;
import java.io.File;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.function.Supplier;

import static ui.HmsTheme.*;
import static ui.UiText.t;

/** Role-aware desktop interface for hospital administration and clinical workflows. */
public class HospitalManagementFrame extends JFrame {
    private final HospitalService core;
    private final HospitalFeatureService features;
    private User currentUser;
    private final Runnable onLogout;
    private final UserTableModel userModel = new UserTableModel();
    private final AppointmentTableModel appointmentModel = new AppointmentTableModel();
    private final JTable userTable = new JTable(userModel);
    private final JTable appointmentTable = new JTable(appointmentModel);
    private final Map<HospitalFeatureService.Module, EntityTableModel> moduleModels = new LinkedHashMap<>();
    private final Map<String, Supplier<JPanel>> pages = new LinkedHashMap<>();
    private final Map<String, JPanel> openedPages = new HashMap<>();
    private final Map<String, JButton> navigation = new LinkedHashMap<>();
    private final JPanel workspace = panel(new BorderLayout(), CANVAS);
    private final JLabel pageTitle = label("", 24, Font.BOLD, TEXT);
    private EntityTableModel reportModel;
    private String activePage;

    public HospitalManagementFrame(HospitalService core, HospitalFeatureService features, User currentUser, Runnable onLogout) {
        super(t("Hospital Management System"));
        this.core = core; this.features = features; this.currentUser = currentUser; this.onLogout = onLogout;
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setMinimumSize(new Dimension(930, 620));
        Dimension screen = java.awt.Toolkit.getDefaultToolkit().getScreenSize();
        setSize(Math.min(1350, Math.max(930, screen.width - 60)), Math.min(850, Math.max(620, screen.height - 95)));
        setLocationRelativeTo(null);

        JPanel root = panel(new BorderLayout(), CANVAS);
        root.add(buildNavigation(), BorderLayout.LINE_START);
        JPanel main = panel(new BorderLayout(), CANVAS);
        main.add(buildHeader(), BorderLayout.NORTH);
        workspace.setBorder(padding(22, 26, 22));
        main.add(workspace, BorderLayout.CENTER);
        root.add(main, BorderLayout.CENTER);
        setContentPane(root);
        orient(this);
        showPage("Overview");
    }

    private JPanel buildHeader() {
        JPanel header = panel(new BorderLayout(16, 0), SURFACE);
        header.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, BORDER), padding(13, 26, 13)));
        header.add(pageTitle, BorderLayout.LINE_START);
        JPanel tools = panel(new FlowLayout(FlowLayout.TRAILING, 14, 0), SURFACE);
        tools.add(label(UiText.today(), 13, Font.PLAIN, MUTED));
        tools.add(styledButton(UiText.switchLabel(), false, this::switchLanguage));
        tools.add(button("Log out", this::logout));
        header.add(tools, BorderLayout.LINE_END);
        return header;
    }

    private JPanel buildNavigation() {
        JPanel side = panel(new BorderLayout(0, 14), NAVY);
        side.setPreferredSize(new Dimension(226, 0));
        side.setBorder(padding(19, 12, 15));
        JPanel brand = panel(new BorderLayout(10, 0), NAVY);
        brand.setBorder(padding(0, 7, 0));
        brand.add(brandMark(), BorderLayout.LINE_START);
        JPanel brandLabels = panel(new GridLayout(2, 1), NAVY);
        brandLabels.add(label("HMS", 20, Font.BOLD, SURFACE));
        brandLabels.add(label(t("APU Medical Centre"), 12, Font.PLAIN, NAV_TEXT));
        brand.add(brandLabels, BorderLayout.CENTER);
        side.add(brand, BorderLayout.NORTH);

        JPanel links = panel(null, NAVY);
        links.setLayout(new BoxLayout(links, BoxLayout.PAGE_AXIS));
        group(links, "Workspace");
        nav(links, "Overview", this::buildOverview);
        if (!(currentUser instanceof MedicalManager)) nav(links, "Appointments", this::buildAppointmentsPanel);
        modules(links, "Operations", HospitalFeatureService.Module.DEPARTMENTS, HospitalFeatureService.Module.DOCTOR_ASSIGNMENTS,
                HospitalFeatureService.Module.ASSETS, HospitalFeatureService.Module.SHIFTS);
        modules(links, "Clinical care", HospitalFeatureService.Module.ASSESSMENT_TYPES, HospitalFeatureService.Module.ASSESSMENTS,
                HospitalFeatureService.Module.PRESCRIPTIONS, HospitalFeatureService.Module.REQUESTS, HospitalFeatureService.Module.FEEDBACK);
        modules(links, "Finance", HospitalFeatureService.Module.INVOICES, HospitalFeatureService.Module.INSURANCE, HospitalFeatureService.Module.RATES);
        if (currentUser instanceof AdminStaff || currentUser instanceof MedicalManager) nav(links, "Reports", this::buildReportsPanel);
        group(links, "Account");
        if (currentUser instanceof AdminStaff) nav(links, "Users & logins", this::buildUsersPanel);
        nav(links, "My profile", this::buildProfilePanel);
        JScrollPane scroller = new JScrollPane(links);
        scroller.setBorder(null);
        scroller.getViewport().setBackground(NAVY);
        scroller.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroller.getVerticalScrollBar().setUnitIncrement(18);
        styleNavigationScroll(scroller.getVerticalScrollBar());
        side.add(scroller, BorderLayout.CENTER);

        JPanel account = panel(new GridLayout(2, 1, 0, 2), NAVY);
        account.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, NAV_SELECTED), padding(10, 8, 2)));
        JLabel accountName = label(currentUser.getName(), 14, Font.BOLD, SURFACE);
        accountName.setToolTipText(currentUser.getName());
        account.add(accountName);
        account.add(label(t(currentUser.getRole()), 13, Font.PLAIN, MINT));
        side.add(account, BorderLayout.SOUTH);
        return side;
    }

    private void group(JPanel links, String key) {
        JLabel caption = label(t(key), 12, Font.BOLD, MINT);
        caption.setBorder(padding(12, 9, 4));
        caption.setAlignmentX(Component.CENTER_ALIGNMENT);
        caption.setMaximumSize(new Dimension(Integer.MAX_VALUE, 40));
        links.add(caption);
    }

    private void modules(JPanel links, String group, HospitalFeatureService.Module... modules) {
        List<HospitalFeatureService.Module> visible = Arrays.stream(modules).filter(module -> features.canAccess(module, currentUser)).toList();
        if (visible.isEmpty()) return;
        group(links, group);
        for (HospitalFeatureService.Module module : visible) nav(links, module.title(), () -> buildModulePanel(module));
    }

    private void nav(JPanel links, String key, Supplier<JPanel> buildPage) {
        pages.put(key, buildPage);
        JButton button = new JButton(t(key));
        button.setToolTipText(t(key));
        button.setHorizontalAlignment(JButton.LEADING);
        button.setFont(font(14, Font.PLAIN));
        button.setForeground(NAV_TEXT);
        button.setBackground(NAVY);
        button.setContentAreaFilled(false);
        button.setOpaque(true);
        button.setBorder(padding(7, 10, 7));
        button.setMaximumSize(new Dimension(Integer.MAX_VALUE, 35));
        button.setAlignmentX(Component.CENTER_ALIGNMENT);
        button.addActionListener(event -> showPage(key));
        links.add(button);
        navigation.put(key, button);
    }

    private void showPage(String key) {
        if (!pages.containsKey(key)) return;
        activePage = key;
        pageTitle.setText(t(key));
        navigation.forEach((name, button) -> {
            boolean selected = key.equals(name);
            button.setBackground(selected ? NAV_SELECTED : NAVY);
            button.setForeground(selected ? SURFACE : NAV_TEXT);
            button.setFont(font(14, selected ? Font.BOLD : Font.PLAIN));
        });
        refresh();
        workspace.removeAll();
        JPanel page = key.equals("Overview") ? pages.get(key).get() : openedPages.computeIfAbsent(key, name -> pages.get(name).get());
        workspace.add(page, BorderLayout.CENTER);
        orient(workspace);
        workspace.revalidate();
        workspace.repaint();
    }

    private void switchLanguage() {
        UiText.toggle();
        HospitalManagementFrame replacement = new HospitalManagementFrame(core, features, currentUser, onLogout);
        replacement.setBounds(getBounds());
        replacement.setExtendedState(getExtendedState());
        replacement.showPage(activePage);
        replacement.setVisible(true);
        dispose();
    }

    private JPanel buildOverview() {
        return new OverviewPanel(core, features, currentUser, this::showPage, () -> bookFromRoster(null));
    }

    private JPanel buildProfilePanel() {
        JPanel panel = card(new BorderLayout(12, 16)); panel.setBorder(padding(22, 24, 22));
        JLabel summary = label(profileSummary(), 20, Font.BOLD, TEXT);
        panel.add(summary, BorderLayout.NORTH);
        JTextField[] fields = {new JTextField(currentUser.getName()), new JTextField(currentUser.getEmail()), new JTextField(currentUser.getPhoneNumber())};
        JPanel details = form(); addRow(details, "Name", fields[0]); addRow(details, "Email", fields[1]); addRow(details, "Phone", fields[2]);
        if (currentUser instanceof Patient p) { addRow(details, "Date of birth", new JLabel(p.getDateOfBirth())); addRow(details, "Medical record number", new JLabel(p.getMedicalRecordNumber())); }
        if (currentUser instanceof Doctor d) { addRow(details, "Specialization", new JLabel(d.getSpecialization())); addRow(details, "License number", new JLabel(d.getLicenseNumber())); }
        if (currentUser instanceof MedicalManager m) addRow(details, "Department", new JLabel(m.getDepartment()));
        JPanel interior = panel(new BorderLayout(), SURFACE);
        interior.setOpaque(false);
        interior.add(details, BorderLayout.NORTH);
        panel.add(interior, BorderLayout.CENTER);
        JPanel actions = actionBar();
        actions.add(primary("Save profile", () -> {
            try {
                String[] old = HospitalService.userDetails(currentUser);
                User updated = HospitalService.createUser(currentUser.getRole(), currentUser.getUserId(), fields[0].getText(), fields[1].getText(), fields[2].getText(), old[0], old[1]);
                features.updateUser(updated, currentUser); currentUser = updated; summary.setText(profileSummary()); refresh();
                message(this, t("Profile saved."), "My profile", JOptionPane.INFORMATION_MESSAGE);
            } catch (Exception ex) { showError(ex); }
        }));
        actions.add(button("Change password", this::changePassword));
        if (currentUser instanceof AdminStaff) actions.add(button("Export backup", this::exportBackup));
        panel.add(actions, BorderLayout.SOUTH);
        return panel;
    }

    private String profileSummary() {
        return UiText.format("Signed in as %s (%s)", currentUser.getName(), t(currentUser.getRole()));
    }
    private JPanel buildUsersPanel() {
        configureTable(userTable);
        JPanel panel = basePanel(userTable);
        JPanel actions = panel(new GridLayout(0, 4, 7, 7), SURFACE);
        actions.setOpaque(false);

        actions.add(primary("Add User", () -> showUserDialog(null)));
        actions.add(button("Edit User", () -> {
            User user = selectedUser();
            if (user == null) noSelection();
            else showUserDialog(user);
        }));
        actions.add(button("Delete User", this::deleteSelectedUser));
        actions.add(button("Create login", this::createLogin));
        actions.add(button("Reset password", () -> withSelectedUser(user -> resetPassword(user.getUserId()))));
        actions.add(button("Enable / disable login", () -> withSelectedUser(user -> {
            boolean enabled = features.loginEnabled(user.getUserId());
            if (confirm(UiText.format(enabled ? "Disable login for %s?" : "Enable login for %s?", user.getName())))
                runAction(() -> features.setLoginEnabled(currentUser, user.getUserId(), !enabled));
        })));
        actions.add(button("Refresh", this::refresh));

        panel.add(actions, BorderLayout.SOUTH);
        return panel;
    }

    private JPanel buildAppointmentsPanel() {
        configureTable(appointmentTable);
        JPanel panel = basePanel(appointmentTable);
        JPanel actions = actionBar();
        if (currentUser instanceof Patient || currentUser instanceof AdminStaff) {
            actions.add(primary("Browse slots & book", () -> bookFromRoster(null)));
            JButton reschedule = button("Reschedule", () -> bookFromRoster(selectedAppointment()));
            JButton cancel = button("Cancel booking", () -> changeSelectedAppointment("Cancelled"));
            reschedule.setEnabled(false); cancel.setEnabled(false);
            appointmentTable.getSelectionModel().addListSelectionListener(event -> {
                Appointment selected = selectedAppointment();
                reschedule.setEnabled(selected != null && features.canReschedule(selected, currentUser));
                cancel.setEnabled(selected != null && (features.canReschedule(selected, currentUser)
                        || (currentUser instanceof AdminStaff && selected.getStatus().equals("Booked"))));
            });
            actions.add(reschedule); actions.add(cancel);
        }
        if (currentUser instanceof Doctor || currentUser instanceof AdminStaff) {
            JButton complete = button("Mark completed", () -> changeSelectedAppointment("Completed"));
            complete.setEnabled(false);
            appointmentTable.getSelectionModel().addListSelectionListener(event -> {
                Appointment selected = selectedAppointment();
                complete.setEnabled(selected != null && selected.getStatus().equals("Booked"));
            });
            actions.add(complete);
        }
        actions.add(button("Refresh", this::refresh));
        panel.add(actions, BorderLayout.SOUTH);
        return panel;
    }

    private JPanel buildModulePanel(HospitalFeatureService.Module module) {
        String[] columns = module.fields(); EntityTableModel model = new EntityTableModel(columns);
        JTable table = new JTable(model); configureTable(table);
        JPanel panel = basePanel(table); JPanel actions = actionBar();
        moduleModels.put(module, model);
        if (features.canEdit(module, currentUser)) {
            actions.add(primary("Add", () -> showRecordDialog(module, model, table, -1)));
            actions.add(button("Edit selected", () -> {
                int selection = table.getSelectedRow();
                if (selection < 0) noSelection(); else showRecordDialog(module, model, table, selection);
            }));
            actions.add(button("Delete selected", () -> deleteRecord(module, model, table)));
        }
        actions.add(button("Refresh", () -> model.setRows(features.getRows(module, currentUser))));
        panel.add(actions, BorderLayout.SOUTH);
        model.setRows(features.getRows(module, currentUser));
        return panel;
    }

    private JPanel buildReportsPanel() {
        EntityTableModel model = new EntityTableModel(new String[]{"Hospital metric", "Current value"});
        reportModel = model;
        JTable table = new JTable(model); configureTable(table);
        Runnable refreshReport = () -> model.setRows(features.reportRows(currentUser));
        refreshReport.run();
        JPanel panel = basePanel(table);
        panel.add(button("Refresh report", refreshReport), BorderLayout.SOUTH); return panel;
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
            initial[0] = features.suggestedRecordId(module);
            if (module == HospitalFeatureService.Module.ASSETS) { initial[2] = "Ward"; initial[4] = "Available"; }
            if (module == HospitalFeatureService.Module.REQUESTS && labels.length > 4) { initial[4] = "Lab"; initial[6] = "Pending"; }
            if (module == HospitalFeatureService.Module.FEEDBACK && labels.length > 4) initial[4] = LocalDate.now().toString();
            if (module == HospitalFeatureService.Module.ASSESSMENTS && labels.length > 4) initial[4] = LocalDate.now().toString();
            if (module == HospitalFeatureService.Module.PRESCRIPTIONS && labels.length > 3) initial[3] = LocalDate.now().toString();
            if (module == HospitalFeatureService.Module.SHIFTS && labels.length > 3) initial[3] = LocalDate.now().toString();
            if (module == HospitalFeatureService.Module.INVOICES && labels.length > 3) { initial[3] = LocalDate.now().toString(); initial[8] = "Open"; }
        }
        JTextField[] inputs = new JTextField[labels.length]; JPanel form = form();
        Map<Integer, JComboBox<String>> options = new HashMap<>();
        int visitIndex = Arrays.asList(labels).indexOf("Appointment ID");
        JComboBox<VisitChoice> visits = visitIndex < 0 ? null : new JComboBox<>();
        if (visits != null) {
            visits.addItem(new VisitChoice(initial[visitIndex], null));
            for (Appointment appointment : features.completedVisits(currentUser)) visits.addItem(new VisitChoice(appointment.getAppointmentId(), appointment));
        }
        for (int i = 0; i < labels.length; i++) {
            inputs[i] = new JTextField(initial[i]);
            if (i == 0 && editing) inputs[i].setEditable(false);
            if (module == HospitalFeatureService.Module.ASSESSMENTS && (i == 7 || i == 8)) inputs[i].setEditable(false);
            if (module == HospitalFeatureService.Module.INVOICES && i == 7) inputs[i].setEditable(false);
            Map<String, String> choices = recordChoices(module, labels[i], i);
            if (i == visitIndex) addRow(form, labels[i], visits);
            else if (choices != null) {
                JComboBox<String> choice = recordChoiceBox(choices, initial[i]);
                if ((editing && i == 0) || (visits != null && (i == 1 || i == 2))) choice.setEnabled(false);
                options.put(i, choice);
                addRow(form, labels[i], choice);
            } else addRow(form, labels[i], inputs[i]);
        }
        if (visits != null) visits.addActionListener(event -> {
            VisitChoice choice = (VisitChoice) visits.getSelectedItem();
            if (choice.appointment() != null) {
                inputs[1].setText(choice.appointment().getPatientId());
                inputs[2].setText(choice.appointment().getDoctorId());
                if (options.containsKey(1)) options.get(1).setSelectedItem(choice.appointment().getPatientId());
                if (options.containsKey(2)) options.get(2).setSelectedItem(choice.appointment().getDoctorId());
                if (module == HospitalFeatureService.Module.FEEDBACK) inputs[4].setText(choice.appointment().getDate());
            }
        });
        JScrollPane scroll = new JScrollPane(form);
        scroll.setBorder(null);
        scroll.setPreferredSize(new Dimension(525, Math.min(510, form.getPreferredSize().height + 12)));
        while (HmsTheme.confirm(this, scroll, UiText.format(editing ? "Edit – %s" : "Add – %s", t(module.title())), "Save", "Cancel")) {
            String[] values = Arrays.stream(inputs).map(JTextField::getText).toArray(String[]::new);
            options.forEach((index, choice) -> values[index] = (String) choice.getSelectedItem());
            if (visits != null) values[visitIndex] = ((VisitChoice) visits.getSelectedItem()).id();
            try {
                if (editing) features.updateByKey(module, key, values, currentUser); else features.add(module, values, currentUser);
                refresh();
                return;
            } catch (Exception ex) { showError(ex); }
        }
    }

    private Map<String, String> recordChoices(HospitalFeatureService.Module module, String field, int index) {
        Map<String, String> labels = new LinkedHashMap<>();
        String[] statuses = statusOptions(module, index);
        if (statuses.length != 0) {
            for (String status : statuses) labels.put(status, t(status));
        } else if (field.equals("Patient ID") || field.equals("Doctor ID") || field.equals("Manager ID")) {
            labels.put("", t("Select"));
            var treatedPatients = currentUser instanceof Doctor ? features.completedVisits(currentUser).stream()
                    .map(Appointment::getPatientId).collect(java.util.stream.Collectors.toSet()) : java.util.Set.<String>of();
            for (User user : core.getUsers()) {
                if (user instanceof Patient && currentUser instanceof Patient && !user.getUserId().equalsIgnoreCase(currentUser.getUserId())) continue;
                if (user instanceof Patient && currentUser instanceof Doctor && treatedPatients.stream().noneMatch(id -> id.equalsIgnoreCase(user.getUserId()))) continue;
                if (field.equals("Patient ID") && user instanceof Patient || field.equals("Doctor ID") && user instanceof Doctor
                        || field.equals("Manager ID") && user instanceof MedicalManager) labels.put(user.getUserId(), new UserChoice(user).toString());
            }
        } else if (field.equals("Department ID") || (module == HospitalFeatureService.Module.RATES && index == 0)) {
            labels.put("", t("Select"));
            for (String[] row : features.getRows(HospitalFeatureService.Module.DEPARTMENTS, currentUser)) labels.put(row[0], row[1] + " (" + row[0] + ")");
        } else if (field.equals("Type ID")) {
            labels.put("", t("Select"));
            for (String[] row : features.assessmentChoices(currentUser)) labels.put(row[0], row[1] + " (" + row[0] + ")");
        } else if (field.equals("Insurance")) {
            labels.put("None", t("None"));
            for (String[] row : features.getRows(HospitalFeatureService.Module.INSURANCE, currentUser)) labels.put(row[0], row[1]);
        } else if (module == HospitalFeatureService.Module.ASSETS && field.equals("Type")) {
            for (String type : List.of("Consultation room", "Clinic", "Ward", "Lab", "Imaging room")) labels.put(type, t(type));
        } else if (module == HospitalFeatureService.Module.REQUESTS && field.equals("Type")) {
            for (String type : List.of("Lab", "X-ray / Imaging")) labels.put(type, t(type));
        } else return null;
        return labels;
    }

    private static JComboBox<String> recordChoiceBox(Map<String, String> labels, String initial) {
        if (!initial.isBlank() && !labels.containsKey(initial)) labels.put(initial, initial);
        JComboBox<String> choice = new JComboBox<>(labels.keySet().toArray(String[]::new));
        if (labels.containsKey(initial)) choice.setSelectedItem(initial);
        choice.setRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected, boolean focused) {
                Component item = super.getListCellRendererComponent(list, labels.get(value), index, selected, focused);
                item.setComponentOrientation(UiText.orientation());
                return item;
            }
        });
        return choice;
    }

    private static String[] statusOptions(HospitalFeatureService.Module module, int field) {
        if (module == HospitalFeatureService.Module.INVOICES && field == 8) return new String[]{"Open", "Paid", "Cancelled"};
        if (module == HospitalFeatureService.Module.REQUESTS && field == 6) return new String[]{"Pending", "In progress", "Completed", "Cancelled"};
        if (module == HospitalFeatureService.Module.ASSETS && field == 4) return new String[]{"Available", "Unavailable", "Maintenance"};
        return new String[0];
    }

    private record VisitChoice(String id, Appointment appointment) {
        @Override public String toString() {
            if (appointment == null) return id.isBlank() ? t("Select a completed visit") : id;
            return id + " · " + appointment.getDate() + " " + appointment.getTime() + " · " + appointment.getPatientId();
        }
    }

    private void deleteRecord(HospitalFeatureService.Module module, EntityTableModel model, JTable table) {
        int index = selectedModelRow(table); if (index < 0) { noSelection(); return; }
        String key = model.row(table.convertRowIndexToModel(index))[0];
        if (!confirm(t("Delete this record?"))) return;
        try { features.deleteByKey(module, key, currentUser); refresh(); }
        catch (Exception ex) { showError(ex); }
    }

    
    private void showUserDialog(User existing) {
        JComboBox<String> role = new JComboBox<>(new String[]{
                "Patient", "Doctor", "Administrative Staff", "Medical Manager"
        });
        localizeChoices(role);

        JTextField id = new JTextField(existing == null ? "" : existing.getUserId());
        JTextField name = new JTextField(existing == null ? "" : existing.getName());
        JTextField email = new JTextField(existing == null ? "" : existing.getEmail());
        JTextField phone = new JTextField(existing == null ? "" : existing.getPhoneNumber());

        JTextField detailOne = new JTextField();
        JTextField detailTwo = new JTextField();

        if (existing != null) {
            role.setSelectedItem(existing.getRole());
            if (existing.getUserId().equalsIgnoreCase(currentUser.getUserId())) role.setEnabled(false);
            String[] detail = HospitalService.userDetails(existing);
            detailOne.setText(detail[0]);
            detailTwo.setText(detail[1]);
            id.setEditable(false);
        }

        JPanel panel = form();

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

        while (HmsTheme.confirm(this, panel, existing == null ? "Add user" : "Edit user", "Save", "Cancel")) {

            try {
                User user = HospitalService.createUser((String) role.getSelectedItem(), id.getText(), name.getText(),
                        email.getText(), phone.getText(), detailOne.getText(), detailTwo.getText());
                if (existing == null) features.createUser(user, currentUser);
                else features.updateUser(user, currentUser);
                refresh();
                return;
            } catch (IOException | ValidationException ex) { showError(ex); }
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

        if (!HmsTheme.confirm(this, panel, "Create user login", "Save", "Cancel")) return;

        char[] secret = password.getPassword();
        try {
            User selectedUser = ((UserChoice) user.getSelectedItem()).user;

            features.createLoginForUser(
                    selectedUser.getUserId(),
                    username.getText(),
                    secret,
                    currentUser
            );

            message(this, t("Login created."), "Create user login", JOptionPane.INFORMATION_MESSAGE);
        } catch (Exception ex) { showError(ex); }
        finally { Arrays.fill(secret, '\0'); password.setText(""); }
    }

    private void withSelectedUser(java.util.function.Consumer<User> action) {
        User selected = selectedUser();
        if (selected == null) noSelection(); else action.accept(selected);
    }

    private void changePassword() { showPasswordDialog(null); }

    private void exportBackup() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle(t("Export a local data backup"));
        chooser.setApproveButtonText(t("Export backup"));
        orient(chooser);
        chooser.setSelectedFile(new File("HMS-backup-" + LocalDate.now() + ".zip"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        try {
            features.backup(chooser.getSelectedFile().toPath(), currentUser);
            message(this, t("Backup exported."), "Export backup", JOptionPane.INFORMATION_MESSAGE);
        } catch (IOException | ValidationException ex) { showError(ex); }
    }

    private void resetPassword(String userId) { showPasswordDialog(userId); }

    private void showPasswordDialog(String userId) {
        JPasswordField current = new JPasswordField(18), replacement = new JPasswordField(18), confirmation = new JPasswordField(18);
        JPanel panel = form();
        if (userId == null) addRow(panel, "Current password", current);
        addRow(panel, "New password", replacement); addRow(panel, "Confirm new password", confirmation);
        while (HmsTheme.confirm(this, panel, userId == null ? "Change password" : UiText.format("Reset password for %s", userId), "Save", "Cancel")) {
            char[] existing = current.getPassword(), next = replacement.getPassword(), repeated = confirmation.getPassword();
            try {
                if (!Arrays.equals(next, repeated)) throw new ValidationException("The new passwords do not match.");
                if (userId == null) features.changePassword(currentUser, existing, next);
                else features.resetPassword(currentUser, userId, next);
                message(this, t("Password saved."), "Change password", JOptionPane.INFORMATION_MESSAGE);
                return;
            } catch (IOException | ValidationException ex) { showError(ex); }
            finally {
                Arrays.fill(existing, '\0'); Arrays.fill(next, '\0'); Arrays.fill(repeated, '\0');
                current.setText(""); replacement.setText(""); confirmation.setText("");
            }
        }
    }

    private void bookFromRoster(Appointment existing) {
        List<User> doctors = core.getUsers().stream().filter(Doctor.class::isInstance).toList();
        if (doctors.isEmpty()) { showError(new ValidationException("There are no doctors registered yet.")); return; }
        JComboBox<UserChoice> doctor = new JComboBox<>(doctors.stream().map(UserChoice::new).toArray(UserChoice[]::new));
        List<User> patients = currentUser instanceof Patient ? List.of(currentUser) : core.getUsers().stream().filter(Patient.class::isInstance).toList();
        if (patients.isEmpty()) { showError(new ValidationException("There are no patients registered yet.")); return; }
        JComboBox<UserChoice> patient = new JComboBox<>(patients.stream().map(UserChoice::new).toArray(UserChoice[]::new));
        ZoneId zone = ZoneId.systemDefault();
        LocalDate initialDate = existing == null ? LocalDate.now().plusDays(1) : LocalDate.parse(existing.getDate());
        JSpinner date = new JSpinner(new SpinnerDateModel(Date.from(initialDate.atStartOfDay(zone).toInstant()), null, null, Calendar.DAY_OF_MONTH));
        date.setEditor(new JSpinner.DateEditor(date, "yyyy-MM-dd"));
        field(((JSpinner.DateEditor) date.getEditor()).getTextField(), "Date (YYYY-MM-DD)");
        if (existing != null) {
            selectChoice(doctor, existing.getDoctorId()); selectChoice(patient, existing.getPatientId()); patient.setEnabled(false);
        }
        JPanel criteria = form();
        if (currentUser instanceof AdminStaff) addRow(criteria, "Patient", patient);
        addRow(criteria, "Doctor", doctor); addRow(criteria, "Date (YYYY-MM-DD)", date);
        JComboBox<String> time = new JComboBox<>();
        addRow(criteria, "Available start time", time);
        String existingId = existing == null ? null : existing.getAppointmentId();
        Runnable loadTimes = () -> {
            try {
                date.commitEdit();
                String day = ((Date) date.getValue()).toInstant().atZone(zone).toLocalDate().toString();
                List<String> slots = features.getAvailableSlots(((UserChoice) doctor.getSelectedItem()).user.getUserId(),
                        ((UserChoice) patient.getSelectedItem()).user.getUserId(), day, existingId == null ? "" : existingId);
                time.setModel(new javax.swing.DefaultComboBoxModel<>(slots.isEmpty()
                        ? new String[]{t("No slots for this date")} : slots.toArray(String[]::new)));
                time.setEnabled(!slots.isEmpty());
            } catch (java.text.ParseException | ValidationException ex) { showError(ex); }
        };
        doctor.addActionListener(event -> loadTimes.run());
        patient.addActionListener(event -> loadTimes.run());
        date.addChangeListener(event -> loadTimes.run());
        loadTimes.run();
        while (HmsTheme.confirm(this, criteria, existing == null ? "Book an appointment" : "Reschedule", "Confirm", "Cancel")) {
            try {
                date.commitEdit();
                String doctorId = ((UserChoice) doctor.getSelectedItem()).user.getUserId();
                String patientId = ((UserChoice) patient.getSelectedItem()).user.getUserId();
                String day = ((Date) date.getValue()).toInstant().atZone(zone).toLocalDate().toString();
                if (!time.isEnabled() || time.getSelectedItem() == null) throw new ValidationException("No free 30-minute slots are rostered for that doctor and date.");
                features.bookAppointment(existingId, patientId, doctorId, day, (String) time.getSelectedItem(), currentUser);
                refresh();
                if (activePage.equals("Overview")) showPage("Overview");
                return;
            } catch (IOException | ValidationException ex) { showError(ex); }
            catch (java.text.ParseException ex) { showError(new ValidationException("Date must use YYYY-MM-DD.")); }
        }
    }

    private void deleteSelectedUser() {
        User user = selectedUser(); if (user == null) { noSelection(); return; }
        if (confirm(UiText.format("Delete %s (%s)?", user.getName(), user.getUserId()))) runAction(() -> features.deleteUser(user.getUserId(), currentUser));
    }
    private void changeSelectedAppointment(String status) {
        Appointment a = selectedAppointment(); if (a == null) { noSelection(); return; }
        if (confirm(UiText.format(status.equals("Completed") ? "Mark appointment %s as completed?" : "Mark appointment %s as cancelled?", a.getAppointmentId())))
            runAction(() -> features.changeAppointmentStatus(a.getAppointmentId(), status, currentUser));
    }

    private User selectedUser() { int row = userTable.getSelectedRow(); return row < 0 ? null : userModel.row(userTable.convertRowIndexToModel(row)); }
    private Appointment selectedAppointment() { int row = appointmentTable.getSelectedRow(); return row < 0 ? null : appointmentModel.row(appointmentTable.convertRowIndexToModel(row)); }
    private static int selectedModelRow(JTable table) { return table.getSelectedRow(); }
    private static void selectChoice(JComboBox<UserChoice> combo, String id) { for (int i = 0; i < combo.getItemCount(); i++) if (combo.getItemAt(i).user.getUserId().equalsIgnoreCase(id)) combo.setSelectedIndex(i); }
    private boolean confirm(String message) { return HmsTheme.confirm(this, message, "Confirm", "Yes", "No"); }
    private void noSelection() { showError(new ValidationException("Select a row first.")); }
    private void runAction(IoAction action) { try { action.run(); refresh(); } catch (Exception ex) { showError(ex); } }

    private void logout() {
        dispose();
        onLogout.run();
    }

    private void refresh() {
        userModel.setRows(core.getUsers());
        appointmentModel.setRows(core.getAppointments(), core.getUsers(), currentUser);
        moduleModels.forEach((module, model) -> model.setRows(features.getRows(module, currentUser)));
        if (reportModel != null) reportModel.setRows(features.reportRows(currentUser));
    }
    private void showError(Exception ex) { message(this, UiText.error(ex.getMessage()), "Unable to complete action", JOptionPane.ERROR_MESSAGE); }
    private static JPanel form() {
        JPanel panel = panel(new GridLayout(0, 2, 15, 10), SURFACE);
        panel.setBorder(padding(8, 8, 8));
        return panel;
    }
    private static JPanel actionBar() {
        JPanel actions = panel(new FlowLayout(FlowLayout.LEADING, 8, 0), SURFACE);
        actions.setOpaque(false);
        return actions;
    }
    private static void addRow(JPanel panel, String key, javax.swing.JComponent input) {
        JLabel caption = label(t(key), 14, Font.BOLD, MUTED);
        caption.setLabelFor(input);
        field(input, key);
        panel.add(caption);
        panel.add(input);
    }
    private static JPanel basePanel(JTable table) {
        JPanel panel = card(new BorderLayout(10, 13));
        panel.setBorder(padding(15, 16, 15));
        JScrollPane records = new JScrollPane(table);
        records.getViewport().setBackground(SURFACE);
        records.setBorder(BorderFactory.createLineBorder(BORDER));
        panel.add(records, BorderLayout.CENTER);
        JPanel filter = panel(new BorderLayout(10, 0), SURFACE);
        filter.setOpaque(false);
        JTextField search = new JTextField(22);
        field(search, "Search");
        search.getAccessibleContext().setAccessibleName(t("Search records"));
        JLabel caption = label(t("Search"), 14, Font.BOLD, MUTED);
        caption.setLabelFor(search);
        filter.add(caption, BorderLayout.LINE_START); filter.add(search, BorderLayout.CENTER);
        JLabel count = label("", 13, Font.PLAIN, MUTED);
        filter.add(count, BorderLayout.LINE_END);
        panel.add(filter, BorderLayout.NORTH);
        @SuppressWarnings("unchecked") TableRowSorter<TableModel> sorter = (TableRowSorter<TableModel>) table.getRowSorter();
        Runnable updateCount = () -> count.setText(table.getRowCount() == 0 ? t("No records found")
                : UiText.format("%d of %d records", table.getRowCount(), table.getModel().getRowCount()));
        sorter.addRowSorterListener(event -> updateCount.run());
        table.getModel().addTableModelListener(event -> javax.swing.SwingUtilities.invokeLater(updateCount));
        updateCount.run();
        search.getDocument().addDocumentListener(new DocumentListener() {
            private void apply() {
                String value = search.getText().strip();
                sorter.setRowFilter(value.isEmpty() ? null : RowFilter.regexFilter("(?iu)" + Pattern.quote(value)));
            }
            @Override public void insertUpdate(DocumentEvent event) { apply(); }
            @Override public void removeUpdate(DocumentEvent event) { apply(); }
            @Override public void changedUpdate(DocumentEvent event) { apply(); }
        });
        return panel;
    }
    private static void configureTable(JTable table) {
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setAutoCreateRowSorter(true);
        table.setFillsViewportHeight(true);
        styleTable(table);
    }

    @FunctionalInterface private interface IoAction { void run() throws Exception; }
    private static final class UserChoice { final User user; UserChoice(User user) { this.user = user; } public String toString() { return user.getName() + " (" + user.getUserId() + ")"; } }
    private static final class EntityTableModel extends AbstractTableModel {
        private final String[] columns; private List<String[]> rows = List.of();
        EntityTableModel(String[] columns) { this.columns = columns.clone(); }
        void setRows(List<String[]> rows) { this.rows = rows; fireTableDataChanged(); }
        String[] row(int index) { return rows.get(index); }
        public int getRowCount() { return rows.size(); } public int getColumnCount() { return columns.length; }
        public String getColumnName(int column) { return t(columns[column]); }
        public Object getValueAt(int row, int column) {
            String value = rows.get(row)[column];
            return switch (columns[column]) {
                case "Status", "Grade", "Type", "Insurance", "Hospital metric" -> t(value);
                default -> value;
            };
        }
    }
    private static final class UserTableModel extends AbstractTableModel {
        private final String[] columns = {"ID", "Name", "Role", "Email", "Phone", "Details"}; private List<User> rows = List.of();
        void setRows(List<User> rows) { this.rows = rows; fireTableDataChanged(); }
        User row(int index) { return rows.get(index); }
        public int getRowCount() { return rows.size(); } public int getColumnCount() { return columns.length; }
        public String getColumnName(int column) { return t(columns[column]); }
        public Object getValueAt(int row, int column) {
            User u = rows.get(row); String detail = ""; String[] d = HospitalService.userDetails(u);
            if (u instanceof Patient) detail = t("DOB") + " " + d[0] + " · " + t("MRN") + " " + d[1];
            else if (u instanceof Doctor) detail = d[0] + " · " + t("License") + " " + d[1];
            else if (u instanceof MedicalManager) detail = d[0];
            return switch (column) { case 0 -> u.getUserId(); case 1 -> u.getName(); case 2 -> t(u.getRole()); case 3 -> u.getEmail(); case 4 -> u.getPhoneNumber(); default -> detail; };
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
        public String getColumnName(int column) { return t(columns[column]); }
        public Object getValueAt(int row, int column) {
            Appointment a = rows.get(row); String patient = nameFor(a.getPatientId()), doctor = nameFor(a.getDoctorId());
            return switch (column) { case 0 -> a.getAppointmentId(); case 1 -> patient; case 2 -> doctor; case 3 -> a.getDate(); case 4 -> a.getTime(); default -> t(a.getStatus()); };
        }
        private String nameFor(String id) { for (User user : users) if (user.getUserId().equalsIgnoreCase(id)) return user.getName() + " (" + id + ")"; return id; }
    }
}
