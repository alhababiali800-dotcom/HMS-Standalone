package ui;

import models.User;
import utils.HospitalFeatureService;
import utils.HospitalService;
import utils.TextFileRepository;

import javax.swing.JDialog;
import javax.swing.JOptionPane;
import javax.swing.JProgressBar;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.util.concurrent.ExecutionException;

public class Main {
    private record DesktopSession(HospitalService core, HospitalFeatureService features, FileChannel lock) { }

    public static void main(String[] args) {
        Path dataDirectory = args.length > 0 ? Path.of(args[0]) : Path.of("data");
        SwingUtilities.invokeLater(() -> start(dataDirectory));
    }

    private static void start(Path dataDirectory) {
        try {
            HmsTheme.install();
        } catch (ReflectiveOperationException | javax.swing.UnsupportedLookAndFeelException failure) {
            startupError(failure);
            return;
        }
        JDialog loading = new JDialog();
        loading.setTitle(UiText.t("Hospital Management System"));
        loading.setDefaultCloseOperation(JDialog.DO_NOTHING_ON_CLOSE);
        var progress = new JProgressBar();
        progress.setIndeterminate(true);
        loading.add(progress);
        loading.setSize(360, 90);
        loading.setLocationRelativeTo(null);
        HmsTheme.orient(loading);
        loading.setVisible(true);
        new SwingWorker<DesktopSession, Void>() {
            @Override
            protected DesktopSession doInBackground() throws Exception {
                TextFileRepository repository = new TextFileRepository(dataDirectory);
                FileChannel lock = repository.lockSession();
                try {
                    UiText.configure(dataDirectory);
                    HospitalService core = new HospitalService(repository);
                    return new DesktopSession(core, new HospitalFeatureService(core, repository), lock);
                } catch (Exception startupFailure) {
                    closeSession(lock);
                    throw startupFailure;
                }
            }

            @Override
            protected void done() {
                loading.dispose();
                DesktopSession session = null;
                try {
                    session = get();
                    showLogin(session.core(), session.features(), session.lock());
                } catch (ExecutionException failure) {
                    startupError(failure.getCause());
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    startupError(failure);
                } catch (RuntimeException failure) {
                    if (session != null) closeSession(session.lock());
                    startupError(failure);
                }
            }
        }.execute();
    }

    private static void startupError(Throwable failure) {
        HmsTheme.message(null, UiText.t("Unable to start the Hospital Management System.") + "\n" + UiText.error(failure.getMessage()),
                "Startup error", JOptionPane.ERROR_MESSAGE);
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
