package ui;

import java.awt.Component;
import java.awt.Container;
import java.awt.Window;
import java.nio.file.Files;
import java.util.Comparator;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JPasswordField;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import models.User;
import utils.HospitalFeatureService;
import utils.HospitalService;
import utils.TextFileRepository;

public final class SwingLoginTest {
    public static void main(String[] args) throws Exception {
        var directory = Files.createTempDirectory("hms-swing-test");
        try {
            Files.writeString(directory.resolve(".hms-language"), "en");
            UiText.configure(directory);
            var storage = new TextFileRepository(directory);
            var features = new HospitalFeatureService(new HospitalService(storage), storage);
            features.createFirstAdministrator("A001", "Demo Admin", "admin@example.test", "0123456789",
                    "admin", "test-password".toCharArray());
            var failure = new AtomicReference<Throwable>();
            var signedIn = new AtomicReference<User>();
            SwingUtilities.invokeAndWait(() -> {
                var timeout = new Timer(10_000, event -> {
                    failure.set(new AssertionError("The login dialog did not complete."));
                    closeDialogs();
                });
                timeout.setRepeats(false);
                try {
                    HmsTheme.install();
                    SwingUtilities.invokeLater(() -> {
                        try {
                            var dialog = loginDialog();
                            check(dialog.getComponentOrientation().isLeftToRight(), "English dialog uses LTR");
                            var language = find(dialog, JButton.class, "العربية");
                            check(language != null, "Language button is available");
                            language.doClick(0);
                            check(!dialog.getComponentOrientation().isLeftToRight(), "Arabic dialog uses RTL");
                            check(!dialog.getRootPane().getDefaultButton().getComponentOrientation().isLeftToRight(),
                                    "The default button adopted the Arabic direction");
                            var english = find(dialog, JButton.class, "English");
                            check(english != null, "Can switch back to English");
                            english.doClick(0);
                            check(dialog.getComponentOrientation().isLeftToRight(), "English direction was restored");
                            var username = find(dialog, JTextField.class, null);
                            var password = find(dialog, JPasswordField.class, null);
                            check(username != null && !(username instanceof JPasswordField) && password != null,
                                    "Sign-in fields are available");
                            username.setText("admin");
                            password.setText("test-password");
                            dialog.getRootPane().getDefaultButton().doClick(0);
                            check(!dialog.isEnabled(), "Asynchronous login stops duplicate submission");
                        } catch (Throwable ex) {
                            failure.set(ex);
                            closeDialogs();
                        }
                    });
                    timeout.start();
                    signedIn.set(AuthWindow.open(features));
                } catch (Exception ex) {
                    failure.set(ex);
                } finally {
                    timeout.stop();
                }
            });
            if (failure.get() != null) throw new AssertionError("Swing login validation failed.", failure.get());
            check(signedIn.get() != null && "A001".equals(signedIn.get().getUserId()), "Authentication completed");
            System.out.println("SwingLoginTest passed.");
        } finally {
            try (var paths = Files.walk(directory)) {
                for (var path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static JDialog loginDialog() {
        for (Window window : Window.getWindows()) {
            if (window instanceof JDialog dialog && dialog.isShowing() && dialog instanceof AuthWindow) return dialog;
        }
        throw new AssertionError("HMS login dialog is unavailable.");
    }

    private static void closeDialogs() {
        for (Window window : Window.getWindows()) if (window.isShowing()) window.dispose();
    }

    private static <T extends Component> T find(Component candidate, Class<T> type, String buttonText) {
        if (type.isInstance(candidate) && (buttonText == null || ((JButton) candidate).getText().equals(buttonText)))
            return type.cast(candidate);
        if (candidate instanceof Container container) {
            for (Component child : container.getComponents()) {
                T result = find(child, type, buttonText);
                if (result != null) return result;
            }
        }
        return null;
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
