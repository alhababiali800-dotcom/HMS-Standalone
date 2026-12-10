package hms.postgres;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Server-side database dump encrypted with the operator's age recipient key. */
public final class EncryptedPostgresBackup {
    private EncryptedPostgresBackup() { }

    public static void main(String[] args) throws IOException, InterruptedException {
        if (args.length != 3) throw new IllegalArgumentException("Usage: <libpq-service> <age-recipient> <output.age>");
        Path destination = create(args[0], args[1], Path.of(args[2]));
        System.out.println("Encrypted database backup created at " + destination);
    }

    public static Path create(String service, String recipient, Path destination) throws IOException, InterruptedException {
        if (!service.matches("[a-zA-Z0-9_-]+")) throw new IllegalArgumentException("Invalid libpq service name.");
        if (!recipient.matches("age1[0-9a-z]+")) throw new IllegalArgumentException("Supply an age X25519 recipient.");
        Path output = destination.toAbsolutePath().normalize();
        if (Files.exists(output)) throw new IOException("The backup destination already exists.");
        Path pending = Files.createTempFile(output.getParent(), ".hms-dump-", ".age");
        List<Process> processes = List.of();
        try {
            var dump = new ProcessBuilder("pg_dump", "--format=custom", "--no-password", "--dbname=service=" + service);
            var encrypt = new ProcessBuilder("age", "--encrypt", "--recipient", recipient);
            // Send only exit statuses to the operator. Tool diagnostics can contain database metadata.
            dump.redirectError(ProcessBuilder.Redirect.DISCARD);
            encrypt.redirectError(ProcessBuilder.Redirect.DISCARD);
            encrypt.redirectOutput(pending.toFile());
            processes = ProcessBuilder.startPipeline(List.of(dump, encrypt));
            int dumpStatus = processes.get(0).waitFor();
            int cipherStatus = processes.get(1).waitFor();
            if (dumpStatus != 0 || cipherStatus != 0)
                throw new IOException("Backup failed (pg_dump exit " + dumpStatus + ", age exit " + cipherStatus + ").");
            Files.move(pending, output);
            return output;
        } finally {
            for (Process process : processes) if (process.isAlive()) process.destroyForcibly();
            Files.deleteIfExists(pending);
        }
    }
}
