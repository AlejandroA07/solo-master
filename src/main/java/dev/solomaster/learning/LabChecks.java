package dev.solomaster.learning;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Checks a saved version once and records comparisons by checkpoint. */
final class LabChecks {
  static final int MAX_QUERY = 32_768;
  private static final int HISTORY_PAGE_SIZE = 10;

  enum Checkpoint {
    ALERT("alert"),
    REPORT("report");

    private final String key;

    Checkpoint(String key) {
      this.key = key;
    }

    String filename() {
      return key + ".sql";
    }

    static Checkpoint fromKey(String key) {
      return switch (key) {
        case "alert" -> ALERT;
        case "report" -> REPORT;
        default -> throw new IllegalArgumentException("Invalid checkpoint");
      };
    }
  }

  record Check(
      String checkpoint,
      String filename,
      String checkedAt,
      boolean changed,
      boolean completed,
      LabCheckerWorker.Outcome outcome) {}

  record HistoryEntry(
      long id, String checkedAt, boolean matchesSavedQuery, LabCheckerWorker.Outcome outcome) {}

  record History(List<HistoryEntry> attempts, Long before) {}

  record Resume(String checkpoint) {}

  private record Saved(String version, String checkedAt, boolean completed, String report) {}

  private record Running(Checkpoint checkpoint, String version, CompletableFuture<Check> result) {}

  private final LabFiles files;
  private final LabCheckerWorker worker;
  private final JdbcClient db;
  private final AtomicReference<Running> running = new AtomicReference<>();

  LabChecks(LabFiles files, LabCheckerWorker worker, JdbcClient db) {
    this.files = files;
    this.worker = worker;
    this.db = db;
  }

  Check last(Checkpoint checkpoint) {
    Saved saved = saved(checkpoint);
    if (saved == null) {
      return null;
    }
    return new Check(
        checkpoint.key,
        checkpoint.filename(),
        saved.checkedAt(),
        changed(checkpoint, saved.version()),
        saved.completed(),
        LabCheckerWorker.JSON.readValue(saved.report(), LabCheckerWorker.Outcome.class));
  }

  History history(Checkpoint checkpoint, Long before) {
    if (before != null && before < 1) {
      throw new IllegalArgumentException("Invalid history cursor");
    }
    String current = savedVersion(checkpoint);
    List<HistoryEntry> rows =
        db.sql(
                """
        SELECT id, checked_at, version, report FROM learning_lab_attempt
        WHERE checkpoint = ? AND id < ? ORDER BY id DESC LIMIT ?
        """)
            .params(checkpoint.key, before == null ? Long.MAX_VALUE : before, HISTORY_PAGE_SIZE + 1)
            .query(
                (row, i) ->
                    new HistoryEntry(
                        row.getLong("id"),
                        row.getString("checked_at"),
                        row.getString("version").equals(current),
                        LabCheckerWorker.JSON.readValue(
                            row.getString("report"), LabCheckerWorker.Outcome.class)))
            .list();
    if (rows.size() <= HISTORY_PAGE_SIZE) {
      return new History(rows, null);
    }
    return new History(rows.subList(0, HISTORY_PAGE_SIZE), rows.get(HISTORY_PAGE_SIZE - 1).id());
  }

  Resume resume() {
    return db.sql("SELECT checkpoint FROM learning_lab_resume WHERE slot = 1")
        .query((row, i) -> new Resume(row.getString("checkpoint")))
        .optional()
        .orElse(null);
  }

  void remember(Checkpoint checkpoint) {
    db.sql(
            """
        INSERT INTO learning_lab_resume(slot, checkpoint) VALUES (1, ?)
        ON CONFLICT(slot) DO UPDATE SET checkpoint = excluded.checkpoint
        """)
        .params(checkpoint.key)
        .update();
  }

  Check run(Checkpoint checkpoint) {
    byte[] sql;
    try {
      sql = files.savedSolution(checkpoint);
    } catch (IOException e) {
      return message(
          checkpoint,
          "unreadable",
          "Couldn't read the saved SQL. Check that the solution is a regular file.");
    }
    if (sql == null || sql.length == 0) {
      return message(checkpoint, "empty", "Save your query in the solution file and check again.");
    }
    if (sql.length > MAX_QUERY) {
      return message(checkpoint, "limit", "The SQL file exceeds 32 KB.");
    }
    String version = version(sql);
    var started = new Running(checkpoint, version, new CompletableFuture<>());
    Running active = running.compareAndExchange(null, started);
    if (active != null) {
      if (active.checkpoint() != checkpoint || !active.version().equals(version)) {
        return message(
            checkpoint, "busy", "Another solution is being checked. Try again when it finishes.");
      }
      return await(active);
    }
    try {
      remember(checkpoint);
      Check result = compareAndSave(checkpoint, sql, version);
      started.result().complete(result);
      return result;
    } catch (RuntimeException e) {
      started.result().completeExceptionally(e);
      throw e;
    } finally {
      running.set(null);
    }
  }

  private Check await(Running active) {
    try {
      return active.result().get(6, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (ExecutionException | TimeoutException e) {
      // The first request returns its own error. The second can safely retry.
    }
    return message(active.checkpoint(), "unavailable", "Couldn't finish this check. Try again.");
  }

  private Check compareAndSave(Checkpoint checkpoint, byte[] sql, String version) {
    var result = worker.check(checkpoint.key, sql);
    if (!result.compared()) {
      return new Check(
          checkpoint.key, checkpoint.filename(), null, false, completed(checkpoint), result);
    }
    String now = Instant.now().toString();
    db.sql(
            """
        INSERT INTO learning_lab_attempt (checkpoint, version, checked_at, completed, report)
        VALUES (?, ?, ?, ?, ?)
        """)
        .params(
            checkpoint.key,
            version,
            now,
            "passed".equals(result.status()) ? 1 : 0,
            LabCheckerWorker.JSON.writeValueAsString(result))
        .update();
    return new Check(
        checkpoint.key,
        checkpoint.filename(),
        now,
        changed(checkpoint, version),
        completed(checkpoint),
        result);
  }

  private Check message(Checkpoint checkpoint, String status, String text) {
    return new Check(
        checkpoint.key,
        checkpoint.filename(),
        null,
        false,
        completed(checkpoint),
        LabCheckerWorker.Outcome.message(status, text));
  }

  private boolean completed(Checkpoint checkpoint) {
    Saved saved = saved(checkpoint);
    return saved != null && saved.completed();
  }

  private Saved saved(Checkpoint checkpoint) {
    return db.sql(
            "SELECT version, checked_at, completed, report FROM learning_lab_check WHERE checkpoint = ?")
        .params(checkpoint.key)
        .query(
            (row, number) ->
                new Saved(
                    row.getString("version"),
                    row.getString("checked_at"),
                    row.getBoolean("completed"),
                    row.getString("report")))
        .optional()
        .orElse(null);
  }

  private boolean changed(Checkpoint checkpoint, String expected) {
    return !expected.equals(savedVersion(checkpoint));
  }

  private String savedVersion(Checkpoint checkpoint) {
    try {
      byte[] current = files.savedSolution(checkpoint);
      return current == null || current.length > MAX_QUERY ? null : version(current);
    } catch (IOException e) {
      return null;
    }
  }

  private static String version(byte[] sql) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(sql));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
