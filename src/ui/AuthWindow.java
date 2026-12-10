package ui;

import models.User;
import utils.HospitalFeatureService;

import javax.swing.*;
import java.awt.*;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutionException;

import static ui.HmsTheme.*;
import static ui.UiText.t;

final class AuthWindow extends JDialog {
    private enum Screen { SETUP, SIGN_IN, REGISTER }

    private final HospitalFeatureService service;
    private final Map<String, JTextField> inputs = new LinkedHashMap<>();
    private Screen screen;
    private User signedIn;
    private String notice;
    private boolean submitting;

    private AuthWindow(HospitalFeatureService service) {
        super((Frame) null, t("Hospital Management System"), true);
        this.service = service;
        screen = service.needsFirstAdministrator() ? Screen.SETUP : Screen.SIGN_IN;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setMinimumSize(new Dimension(820, 505));
        render();
        pack();
        setLocationRelativeTo(null);
    }

    static User open(HospitalFeatureService service) {
        AuthWindow window = new AuthWindow(service);
        window.setVisible(true);
        return window.signedIn;
    }

    private void render() {
        Map<String, String> previous = new LinkedHashMap<>();
        inputs.forEach((key, field) -> {
            if (!(field instanceof JPasswordField)) previous.put(key, field.getText());
        });
        inputs.clear();
        JPanel root = panel(new BorderLayout(22, 0), CANVAS);
        root.setBorder(padding(18, 18, 18));
        root.add(introduction(), BorderLayout.LINE_START);

        JPanel panel = card(new BorderLayout(0, 16));
        panel.setBorder(padding(23, 26, 22));
        JPanel header = HmsTheme.panel(new BorderLayout(12, 6), SURFACE);
        header.setOpaque(false);
        String title = switch (screen) {
            case SETUP -> "Set up the administrator account";
            case SIGN_IN -> "Sign in to your account";
            case REGISTER -> "Create your patient account";
        };
        header.add(label(t(title), 22, Font.BOLD, TEXT), BorderLayout.CENTER);
        header.add(styledButton(UiText.switchLabel(), false, () -> { UiText.toggle(); render(); pack(); }), BorderLayout.LINE_END);
        panel.add(header, BorderLayout.NORTH);

        JPanel body = HmsTheme.panel(new BorderLayout(0, 14), SURFACE);
        body.setOpaque(false);
        JPanel form = HmsTheme.panel(new GridLayout(0, screen == Screen.SIGN_IN ? 1 : 2, 14, 12), SURFACE);
        form.setOpaque(false);
        if (screen != Screen.SIGN_IN) {
            add(form, screen == Screen.SETUP ? "Administrator ID" : "Patient ID", screen == Screen.SETUP ? "A001" : "");
            add(form, "Full name", "");
            add(form, "Email", "");
            add(form, "Phone", "");
        }
        if (screen == Screen.REGISTER) {
            add(form, "Date of birth (YYYY-MM-DD)", "");
            add(form, "Medical record number", "");
        }
        add(form, "Username", "");
        add(form, screen == Screen.SIGN_IN ? "Password" : "Password (8+ characters)", "");
        previous.forEach((key, value) -> { if (inputs.containsKey(key)) inputs.get(key).setText(value); });
        body.add(form, BorderLayout.NORTH);
        if (notice != null) body.add(label(t(notice), 14, Font.BOLD, ACCENT), BorderLayout.SOUTH);
        panel.add(body, BorderLayout.CENTER);

        JPanel actions = HmsTheme.panel(new FlowLayout(FlowLayout.TRAILING, 8, 0), SURFACE);
        actions.setOpaque(false);
        if (screen == Screen.SIGN_IN) actions.add(button("Register as patient", () -> navigate(Screen.REGISTER)));
        else if (screen == Screen.REGISTER) actions.add(button("Return to sign in", () -> navigate(Screen.SIGN_IN)));
        else actions.add(button("Exit", this::dispose));
        JButton submit = primary(switch (screen) {
            case SETUP -> "Create administrator";
            case SIGN_IN -> "Sign in";
            case REGISTER -> "Create account";
        }, this::submit);
        actions.add(submit);
        panel.add(actions, BorderLayout.SOUTH);
        root.add(panel, BorderLayout.CENTER);
        getRootPane().setDefaultButton(submit);
        setTitle(t("Hospital Management System"));
        setContentPane(root);
        orient(this);
        revalidate();
        repaint();
    }

    private JPanel introduction() {
        JPanel brand = hero(new BorderLayout());
        brand.setPreferredSize(new Dimension(290, 435));
        brand.setBorder(padding(28, 25, 22));
        JPanel copy = panel(new GridBagLayout(), NAVY);
        copy.setOpaque(false);
        GridBagConstraints row = new GridBagConstraints();
        row.gridx = 0;
        row.weightx = 1;
        row.anchor = GridBagConstraints.LINE_START;
        row.fill = GridBagConstraints.HORIZONTAL;
        row.gridy = 0;
        JLabel heading = label(t("Welcome to HMS"), 25, Font.BOLD, SURFACE);
        copy.add(heading, row);
        row.gridy++;
        row.insets = new Insets(14, 0, 0, 0);
        JTextArea description = new JTextArea(t("Manage appointments, clinical records and hospital operations from one place."), 3, 18);
        description.setLineWrap(true);
        description.setWrapStyleWord(true);
        description.setEditable(false);
        description.setFocusable(false);
        description.setOpaque(false);
        description.setFont(font(15, Font.PLAIN));
        description.setForeground(NAV_TEXT);
        copy.add(description, row);
        brand.add(brandMark(), BorderLayout.NORTH);
        brand.add(copy, BorderLayout.CENTER);
        brand.add(label(t("APU Medical Centre"), 14, Font.BOLD, MINT), BorderLayout.SOUTH);
        return brand;
    }

    private void add(JPanel form, String key, String value) {
        JTextField field = key.startsWith("Password") ? new JPasswordField(17) : new JTextField(value, 17);
        HmsTheme.field(field, key);
        inputs.put(key, field);
        JPanel group = panel(new BorderLayout(0, 6), SURFACE);
        group.setOpaque(false);
        JLabel label = label(t(key), 13, Font.BOLD, MUTED);
        label.setLabelFor(field);
        group.add(label, BorderLayout.NORTH);
        group.add(field, BorderLayout.CENTER);
        form.add(group);
    }

    private void navigate(Screen next) {
        inputs.clear();
        notice = null;
        screen = next;
        render();
        pack();
    }

    private void submit() {
        if (submitting) return;
        Screen submittedScreen = screen;
        var fields = new LinkedHashMap<String, String>();
        inputs.forEach((key, field) -> {
            if (!(field instanceof JPasswordField)) fields.put(key, field.getText());
        });
        String passwordLabel = submittedScreen == Screen.SIGN_IN ? "Password" : "Password (8+ characters)";
        JPasswordField password = (JPasswordField) inputs.get(passwordLabel);
        char[] secret = password.getPassword();
        password.setText("");
        submitting = true;
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        setEnabled(false);
        setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));

        new SwingWorker<User, Void>() {
            @Override
            protected User doInBackground() throws Exception {
                try {
                    return switch (submittedScreen) {
                        case SETUP -> {
                            service.createFirstAdministrator(fields.get("Administrator ID"), fields.get("Full name"), fields.get("Email"),
                                    fields.get("Phone"), fields.get("Username"), secret);
                            yield null;
                        }
                        case SIGN_IN -> service.authenticate(fields.get("Username"), secret);
                        case REGISTER -> {
                            service.registerPatient(fields.get("Patient ID"), fields.get("Full name"), fields.get("Email"),
                                    fields.get("Phone"), fields.get("Date of birth (YYYY-MM-DD)"), fields.get("Medical record number"),
                                    fields.get("Username"), secret);
                            yield null;
                        }
                    };
                } finally {
                    Arrays.fill(secret, '\0');
                }
            }

            @Override
            protected void done() {
                submitting = false;
                setDefaultCloseOperation(DISPOSE_ON_CLOSE);
                setEnabled(true);
                setCursor(Cursor.getDefaultCursor());
                try {
                    User user = get();
                    if (submittedScreen == Screen.SIGN_IN) {
                        signedIn = user;
                        if (user != null) dispose();
                        else message(AuthWindow.this, t("Sign-in failed. Check your details or wait a minute after repeated attempts."),
                                "Sign in", JOptionPane.ERROR_MESSAGE);
                    } else {
                        inputs.clear();
                        notice = submittedScreen == Screen.REGISTER ? "Registration complete. You can now sign in." : null;
                        screen = Screen.SIGN_IN;
                        render();
                        pack();
                    }
                } catch (ExecutionException failure) {
                    message(AuthWindow.this, UiText.error(failure.getCause().getMessage()), "Unable to complete action", JOptionPane.ERROR_MESSAGE);
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    message(AuthWindow.this, t("Unable to complete action"), "Unable to complete action", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }
}
