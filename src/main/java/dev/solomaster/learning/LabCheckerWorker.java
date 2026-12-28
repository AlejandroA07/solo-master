package dev.solomaster.learning;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Starts the trusted worker with a scrubbed environment and sends the saved SQL through a pipe. */
final class LabCheckerWorker {
  private static final int MAX_OUTPUT = 48_000;
  private static final String SCRIPT = script();
  private static final Set<String> STATUSES =
      Set.of("passed", "incorrect", "empty", "limit", "query_error", "timeout", "unavailable");
  static final JsonMapper JSON = JsonMapper.builder().build();

  record Scenario(
      String name, boolean passed, String message, List<String> expected, List<String> actual) {}

  record Outcome(String status, String message, List<Scenario> scenarios) {
    boolean compared() {
      return "passed".equals(status) || "incorrect".equals(status);
    }

    static Outcome message(String status, String text) {
      return new Outcome(status, text, List.of());
    }
  }

  private final Path python;

  LabCheckerWorker(String configuredPython) {
    python = configuredPython.isBlank() ? installedPython() : Path.of(configuredPython);
  }

  Outcome check(String checkpoint, byte[] sql) {
    if (python == null
        || !python.isAbsolute()
        || !Files.isExecutable(python)
        || !System.getProperty("os.name").startsWith("Mac")) {
      return unavailable();
    }
    var builder = new ProcessBuilder(python.toString(), "-I", "-S", "-B", "-c", SCRIPT, checkpoint);
    builder.environment().clear();
    builder.redirectError(ProcessBuilder.Redirect.DISCARD);
    Process process;
    try {
      process = builder.start();
    } catch (IOException e) {
      return unavailable();
    }
    var output =
        new FutureTask<>(
            () -> {
              try (var stream = process.getInputStream()) {
                byte[] response = stream.readNBytes(MAX_OUTPUT + 1);
                if (response.length > MAX_OUTPUT) {
                  process.destroyForcibly();
                }
                return response;
              }
            });
    Thread.ofVirtual().start(output);
    Thread.ofVirtual()
        .start(
            () -> {
              try (var stream = process.getOutputStream()) {
                stream.write(sql);
              } catch (IOException e) {
                // A worker that cannot start its sandbox can exit before it reads any input.
              }
            });
    try {
      if (!process.waitFor(4, TimeUnit.SECONDS)) {
        return Outcome.message(
            "timeout", "The checker took too long. Review the query and try again.");
      }
      byte[] response = output.get(1, TimeUnit.SECONDS);
      if (process.exitValue() != 0 || response.length > MAX_OUTPUT) {
        return unavailable();
      }
      Outcome outcome = JSON.readValue(response, Outcome.class);
      if (outcome == null
          || outcome.status() == null
          || !STATUSES.contains(outcome.status())
          || outcome.message() == null
          || outcome.scenarios() == null
          || (outcome.compared() && outcome.scenarios().size() != 4)) {
        return unavailable();
      }
      return outcome;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return unavailable();
    } catch (ExecutionException | TimeoutException | JacksonException e) {
      return unavailable();
    } finally {
      process.destroyForcibly();
    }
  }

  private static Path installedPython() {
    return List.of("/opt/homebrew/bin/python3.13", "/usr/local/bin/python3.13", "/usr/bin/python3")
        .stream()
        .map(Path::of)
        .filter(Files::isExecutable)
        .findFirst()
        .orElse(null);
  }

  private static Outcome unavailable() {
    return Outcome.message(
        "unavailable",
        "The isolated checker is unavailable. You can still run your query in DBeaver or Terminal.");
  }

  private static String script() {
    try (var input = LabCheckerWorker.class.getResourceAsStream("/learning/overnight-check.py")) {
      if (input == null) {
        throw new IllegalStateException("Missing lab checker resource");
      }
      return new String(input.readAllBytes(), UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
