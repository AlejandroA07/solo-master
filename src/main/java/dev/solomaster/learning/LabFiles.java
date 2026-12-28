package dev.solomaster.learning;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;

/** Creates the reviewed practice files. Existing learner files are never opened for writing. */
final class LabFiles {
  private static final String DATABASE = "jobs.db";
  private static final String EXPLORE = "explore.sql";
  private static final String ALERT = "alert.sql";
  private static final String REPORT = "report.sql";
  private static final List<String> FILENAMES = List.of(DATABASE, EXPLORE, ALERT, REPORT);

  private final Path folder;

  LabFiles(Path root) {
    folder = root.toAbsolutePath().normalize().resolve("overnight-jobs");
  }

  record Location(String folder, String database, String explore, String alert, String report) {}

  Location location() {
    return new Location(
        folder.toString(),
        file(DATABASE).toString(),
        file(EXPLORE).toString(),
        file(ALERT).toString(),
        file(REPORT).toString());
  }

  boolean ready() throws IOException {
    if (!ensureDirectory(false)) {
      return false;
    }
    boolean complete = true;
    for (String filename : FILENAMES) {
      if (!regularFile(file(filename))) {
        complete = false;
      }
    }
    return complete;
  }

  byte[] savedSolution(LabChecks.Checkpoint checkpoint) throws IOException {
    if (!ensureDirectory(false)) {
      return null;
    }
    Path solution = file(checkpoint.filename());
    if (!regularFile(solution)) {
      return null;
    }
    try (var input = Files.newInputStream(solution, NOFOLLOW_LINKS)) {
      return input.readNBytes(LabChecks.MAX_QUERY + 1);
    }
  }

  synchronized void prepare() throws IOException {
    ensureDirectory(true);
    for (String name : FILENAMES) {
      regularFile(file(name));
    }
    createMissing(DATABASE, LabFiles::seed);
    createMissing(
        EXPLORE,
        temporary ->
            Files.writeString(
                temporary,
                """
        -- Inspect the overnight attempts. Each job can have several rows.
        SELECT run_id, job_name, attempt, status, finished_at, error_message
        FROM job_runs
        ORDER BY job_name, attempt;
        """));
    createMissing(
        ALERT,
        temporary ->
            Files.writeString(
                temporary,
                """
        -- Return the latest attempt for sync_catalog, even if it succeeded.
        -- Columns: job_name, attempt, status, error_message.
        -- Write your query below.
        """));
    createMissing(
        REPORT,
        temporary ->
            Files.writeString(
                temporary,
                """
        -- Return one row per job whose latest attempt failed.
        -- Columns: job_name, attempt, error_message from that same attempt.
        -- Write your query below.
        """));
  }

  private Path file(String name) {
    return folder.resolve(name);
  }

  private boolean ensureDirectory(boolean create) throws IOException {
    Path current = folder.getRoot();
    for (Path component : folder) {
      current = current.resolve(component);
      var attributes = attributes(current);
      if (attributes == null && !create) {
        return false;
      }
      if (attributes == null) {
        try {
          Files.createDirectory(
              current,
              PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        } catch (FileAlreadyExistsException ignored) {
          // A second process may have created the directory. Check what it created.
        }
        attributes = attributes(current);
      }
      if (attributes == null || !attributes.isDirectory()) {
        throw new IOException("Lab storage requires ordinary directories.");
      }
    }
    return true;
  }

  private void createMissing(String name, FileWriter writer) throws IOException {
    Path destination = file(name);
    if (regularFile(destination)) {
      return;
    }
    Path temporary = Files.createTempFile(folder, ".prepare-", ".tmp");
    try {
      writer.write(temporary);
      // Publish the completed file without replacing a file another process saved first.
      try {
        Files.createLink(destination, temporary);
      } catch (FileAlreadyExistsException existing) {
        if (!regularFile(destination)) {
          throw existing;
        }
      }
    } finally {
      Files.deleteIfExists(temporary);
    }
  }

  private static boolean regularFile(Path path) throws IOException {
    var attributes = attributes(path);
    if (attributes == null) {
      return false;
    }
    if (!attributes.isRegularFile()) {
      throw new IOException("Lab storage requires ordinary files.");
    }
    return true;
  }

  private static BasicFileAttributes attributes(Path path) throws IOException {
    try {
      return Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS);
    } catch (NoSuchFileException missing) {
      return null;
    }
  }

  private static void seed(Path file) throws IOException {
    try (var db = DriverManager.getConnection("jdbc:sqlite:" + file.toUri().toASCIIString())) {
      db.setAutoCommit(false);
      try (var ddl = db.createStatement()) {
        ddl.executeUpdate(
            """
            CREATE TABLE job_runs (
              run_id INTEGER PRIMARY KEY,
              job_name TEXT NOT NULL,
              attempt INTEGER NOT NULL CHECK (attempt >= 1),
              status TEXT NOT NULL CHECK (status IN ('failed', 'succeeded')),
              finished_at TEXT NOT NULL,
              error_message TEXT,
              UNIQUE (job_name, attempt)
            )
            """);
      }
      try (var insert = db.prepareStatement("INSERT INTO job_runs VALUES (?, ?, ?, ?, ?, ?)")) {
        for (JobRun row : SEED_ROWS) {
          insert.setInt(1, row.id());
          insert.setString(2, row.name());
          insert.setInt(3, row.attempt());
          insert.setString(4, row.error() == null ? "succeeded" : "failed");
          insert.setString(5, row.finishedAt());
          insert.setString(6, row.error());
          insert.addBatch();
        }
        insert.executeBatch();
      }
      db.commit();
    } catch (SQLException failure) {
      throw new IOException("Could not create the practice database.", failure);
    }
  }

  @FunctionalInterface
  private interface FileWriter {
    void write(Path file) throws IOException;
  }

  private record JobRun(int id, String name, int attempt, String finishedAt, String error) {}

  private static final List<JobRun> SEED_ROWS =
      List.of(
          new JobRun(101, "send_invoices", 1, "01:00", "Mail server timed out"),
          new JobRun(102, "sync_catalog", 1, "01:02", "Source file missing"),
          new JobRun(103, "export_orders", 1, "01:04", null),
          new JobRun(104, "send_invoices", 2, "01:05", null),
          new JobRun(105, "refresh_prices", 1, "01:06", "API rate limit reached"),
          new JobRun(106, "sync_catalog", 2, "01:09", "Download timed out"),
          new JobRun(107, "backup_files", 1, "01:11", "Storage full"),
          new JobRun(108, "refresh_prices", 2, "01:14", "API rate limit reached"),
          new JobRun(109, "refresh_prices", 3, "01:21", null));
}
