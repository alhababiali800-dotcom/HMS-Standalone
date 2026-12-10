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
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.util.Arrays;

public class Main {
    public static void main(String[] args) {
        Path dataDirectory = args.length > 0 ? Path.of(args[0]) : Path.of("data");
        javax.swing.SwingUtilities.invokeLater(() -> start(dataDirectory));
    }

    private static void start(Path dataDirectory) {
        FileChannel session = null;
        try {
            javax.swing.UIManager.setLookAndFeel(javax.swing.UIManager.getSystemLookAndFeelClassName());
            TextFileRepository repository = new TextFileRepository(dataDirectory);
            session = repository.lockSession();
            HospitalService core = new HospitalService(dataDirectory);
            HospitalFeatureService features = new HospitalFeatureService(core, repository);
            showLogin(core, features, session);
        } catch (Exception ex) {
            if (session != null) closeSession(session);
            JOptionPane.showMessageDialog(null, "Unable to start the Hospital Management System: " + ex.getMessage(),
                    "Startup error", JOptionPane.ERROR_MESSAGE);
        }
    }

    private static void showLogin(HospitalService core, HospitalFeatureService features, FileChannel session) {
        User user = !features.needsFirstAdministrator() || createAdministrator(features) ? signInOrRegister(features) : null;
        if (user == null) closeSession(session);
        else new HospitalManagementFrame(core, features, user,
                () -> javax.swing.SwingUtilities.invokeLater(() -> showLogin(core, features, session))).setVisible(true);
    }

    private static void closeSession(FileChannel session) {
        try { session.close(); } catch (IOException ex) { System.err.println(ex.getMessage()); }
    }

    private static boolean createAdministrator(HospitalFeatureService service) {
        JTextField id = new JTextField("A001"), name = new JTextField(), email = new JTextField(), phone = new JTextField();
        JTextField username = new JTextField(); JPasswordField password = new JPasswordField();
        JPanel panel = form();
        add(panel, "Administrator ID", id); add(panel, "Full name", name); add(panel, "Email", email);
        add(panel, "Phone", phone); add(panel, "Username", username); add(panel, "Password (8+ characters)", password);
        while (JOptionPane.showConfirmDialog(null, panel, "First run: create administrator", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION) {
            char[] secret = password.getPassword();
            try {
                service.createFirstAdministrator(id.getText(), name.getText(), email.getText(), phone.getText(), username.getText(), secret);
                return true;
            } catch (IOException | utils.ValidationException ex) {
                JOptionPane.showMessageDialog(null, ex.getMessage(), "Setup error", JOptionPane.ERROR_MESSAGE);
            } finally { Arrays.fill(secret, '\0'); password.setText(""); }
        }
        return false;
    }

    private static User signInOrRegister(HospitalFeatureService service) {
        while (true) {
            JTextField username = new JTextField(); JPasswordField password = new JPasswordField();
            JPanel panel = form(); add(panel, "Username", username); add(panel, "Password", password);
            Object[] options = {"Sign in", "Register as patient", "Exit"};
            int option = JOptionPane.showOptionDialog(null, panel, "Hospital Management System — Sign in",
                    JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, options, options[0]);
            if (option == 0) {
                char[] secret = password.getPassword();
                User user;
                try { user = service.authenticate(username.getText(), secret); }
                finally { Arrays.fill(secret, '\0'); password.setText(""); }
                if (user != null) return user;
                JOptionPane.showMessageDialog(null, "Sign-in failed. Check your details or wait a minute after repeated attempts.", "Sign-in failed", JOptionPane.ERROR_MESSAGE);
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
        while (JOptionPane.showConfirmDialog(null, panel, "Patient registration", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION) {
            char[] secret = password.getPassword();
            try {
                service.registerPatient(id.getText(), name.getText(), email.getText(), phone.getText(), dob.getText(),
                        mrn.getText(), username.getText(), secret);
                JOptionPane.showMessageDialog(null, "Registration complete. You can now sign in.");
                return;
            } catch (IOException | utils.ValidationException ex) {
                JOptionPane.showMessageDialog(null, ex.getMessage(), "Registration error", JOptionPane.ERROR_MESSAGE);
            } finally { Arrays.fill(secret, '\0'); password.setText(""); }
        }
    }

    private static JPanel form() { return new JPanel(new GridLayout(0, 2, 8, 8)); }
    private static void add(JPanel panel, String label, java.awt.Component field) { panel.add(new javax.swing.JLabel(label)); panel.add(field); }
}
