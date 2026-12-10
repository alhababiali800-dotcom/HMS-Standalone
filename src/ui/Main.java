package ui;

import models.User;
import utils.HospitalFeatureService;
import utils.HospitalService;
import utils.TextFileRepository;

import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Path;

public class Main {
    public static void main(String[] args) {
        Path dataDirectory = args.length > 0 ? Path.of(args[0]) : Path.of("data");
        SwingUtilities.invokeLater(() -> start(dataDirectory));
    }

    private static void start(Path dataDirectory) {
        FileChannel session = null;
        try {
            HmsTheme.install();
            TextFileRepository repository = new TextFileRepository(dataDirectory);
            session = repository.lockSession();
            UiText.configure(dataDirectory);
            HospitalService core = new HospitalService(dataDirectory);
            HospitalFeatureService features = new HospitalFeatureService(core, repository);
            showLogin(core, features, session);
        } catch (Exception ex) {
            if (session != null) closeSession(session);
            HmsTheme.message(null, UiText.t("Unable to start the Hospital Management System.") + "\n" + UiText.error(ex.getMessage()),
                    "Startup error", JOptionPane.ERROR_MESSAGE);
        }
    }

    private static void showLogin(HospitalService core, HospitalFeatureService features, FileChannel session) {
        User user = AuthWindow.open(features);
        if (user == null) closeSession(session);
        else new HospitalManagementFrame(core, features, user,
                () -> SwingUtilities.invokeLater(() -> showLogin(core, features, session))).setVisible(true);
    }

    private static void closeSession(FileChannel session) {
        try { session.close(); } catch (IOException ex) { System.err.println(ex.getMessage()); }
    }
}
