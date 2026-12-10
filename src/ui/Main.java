package ui;

import models.User;
import utils.HospitalFeatureService;
import utils.HospitalService;
import utils.TextFileRepository;

import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JTextField;
import java.awt.GridLayout;
import java.nio.file.Path;

public class Main {
    public static void main(String[] args) {
        Path dataDirectory = args.length > 0 ? Path.of(args[0]) : Path.of("data");
        javax.swing.SwingUtilities.invokeLater(() -> start(dataDirectory));
    }

    public static void showLogin() {
        Path dataDirectory = Path.of("data");
        javax.swing.SwingUtilities.invokeLater(() -> start(dataDirectory));
    }

    private static void start(Path dataDirectory) {
        try {
            javax.swing.UIManager.setLookAndFeel(javax.swing.UIManager.getSystemLookAndFeelClassName());
            HospitalService core = new HospitalService(dataDirectory);
            HospitalFeatureService features = new HospitalFeatureService(core, new TextFileRepository(dataDirectory));
            if (features.needsFirstAdministrator() && !createAdministrator(features)) return;
            User user = signInOrRegister(features);
            if (user != null) new HospitalManagementFrame(core, features, user).setVisible(true);
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(null, "Unable to start the Hospital Management System: " + ex.getMessage(),
                    "Startup error", JOptionPane.ERROR_MESSAGE);
        }
    }

    private static boolean createAdministrator(HospitalFeatureService service) {
        JTextField id = new JTextField("A001"), name = new JTextField(), email = new JTextField(), phone = new JTextField();
        JTextField username = new JTextField(); JPasswordField password = new JPasswordField();
        JPanel panel = form();
        add(panel, "Administrator ID", id); add(panel, "Full name", name); add(panel, "Email", email);
        add(panel, "Phone", phone); add(panel, "Username", username); add(panel, "Password (8+ characters)", password);
        if (JOptionPane.showConfirmDialog(null, panel, "First run: create administrator", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return false;
        try {
            service.createFirstAdministrator(id.getText(), name.getText(), email.getText(), phone.getText(), username.getText(), password.getPassword());
            return true;
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(null, ex.getMessage(), "Setup error", JOptionPane.ERROR_MESSAGE);
            return createAdministrator(service);
        }
    }

    private static User signInOrRegister(HospitalFeatureService service) {
        while (true) {
            JTextField username = new JTextField(); JPasswordField password = new JPasswordField();
            JPanel panel = form(); add(panel, "Username", username); add(panel, "Password", password);
            Object[] options = {"Sign in", "Register as patient", "Exit"};
            int option = JOptionPane.showOptionDialog(null, panel, "Hospital Management System — Sign in",
                    JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, options, options[0]);
            if (option == 0) {
                User user = service.authenticate(username.getText(), password.getPassword());
                if (user != null) return user;
                JOptionPane.showMessageDialog(null, "The username or password was not recognized.", "Sign-in failed", JOptionPane.ERROR_MESSAGE);
            } else if (option == 1) {
                registerPatient(service);
            } else return null;
        }
    }

    private static void registerPatient(HospitalFeatureService service) {
        JTextField id = new JTextField(), name = new JTextField(), email = new JTextField(), phone = new JTextField();
        JTextField dob = new JTextField(), mrn = new JTextField(), username = new JTextField();
        JPasswordField password = new JPasswordField();
        JPanel panel = form(); add(panel, "Patient ID", id); add(panel, "Full name", name); add(panel, "Email", email);
        add(panel, "Phone", phone); add(panel, "Date of birth (YYYY-MM-DD)", dob); add(panel, "Medical record number", mrn);
        add(panel, "Username", username); add(panel, "Password (8+ characters)", password);
        if (JOptionPane.showConfirmDialog(null, panel, "Patient registration", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
        try {
            service.registerPatient(id.getText(), name.getText(), email.getText(), phone.getText(), dob.getText(),
                    mrn.getText(), username.getText(), password.getPassword());
            JOptionPane.showMessageDialog(null, "Registration complete. You can now sign in.");
        } catch (Exception ex) { JOptionPane.showMessageDialog(null, ex.getMessage(), "Registration error", JOptionPane.ERROR_MESSAGE); }
    }

    private static JPanel form() { return new JPanel(new GridLayout(0, 2, 8, 8)); }
    private static void add(JPanel panel, String label, java.awt.Component field) { panel.add(new javax.swing.JLabel(label)); panel.add(field); }
}
