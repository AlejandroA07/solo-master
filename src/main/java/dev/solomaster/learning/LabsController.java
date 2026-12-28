package dev.solomaster.learning;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** Lab files are for the single local learner, behind the existing Learning request filters. */
@Controller
public class LabsController {
  private static final String FILES = "/learning/api/labs/overnight-jobs/files";
  private static final String CHECK = "/learning/api/labs/overnight-jobs/check/{checkpoint}";
  private static final String HISTORY = "/learning/api/labs/overnight-jobs/history/{checkpoint}";
  private static final String RESUME = "/learning/api/labs/overnight-jobs/resume";
  private final LabFiles files;
  private final LabChecks checks;

  LabsController(
      @Value("${solomaster.learning.labs-path}") String root,
      @Value("${solomaster.learning.checker-python}") String python,
      JdbcClient db) {
    files = new LabFiles(Path.of(root));
    checks = new LabChecks(files, new LabCheckerWorker(python), db);
  }

  @GetMapping("/learning/labs")
  String ticket() {
    return "learning/labs";
  }

  @GetMapping(FILES)
  ResponseEntity<LabFiles.Location> location(HttpServletRequest request) throws IOException {
    if (request.getQueryString() != null || request.getContentLengthLong() > 0) {
      return ResponseEntity.badRequest().build();
    }
    return files.ready() ? ResponseEntity.ok(files.location()) : ResponseEntity.noContent().build();
  }

  @PostMapping(FILES)
  ResponseEntity<LabFiles.Location> prepare(HttpServletRequest request) throws IOException {
    if (request.getQueryString() != null || request.getContentLengthLong() != 0) {
      return ResponseEntity.badRequest().build();
    }
    files.prepare();
    return ResponseEntity.ok(files.location());
  }

  @GetMapping(CHECK)
  ResponseEntity<LabChecks.Check> lastCheck(@PathVariable String checkpoint) {
    var result = checks.last(LabChecks.Checkpoint.fromKey(checkpoint));
    return result == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(result);
  }

  @PostMapping(CHECK)
  ResponseEntity<LabChecks.Check> check(
      @PathVariable String checkpoint, HttpServletRequest request) {
    if (request.getQueryString() != null || request.getContentLengthLong() != 0) {
      return ResponseEntity.badRequest().build();
    }
    return ResponseEntity.ok(checks.run(LabChecks.Checkpoint.fromKey(checkpoint)));
  }

  @GetMapping(HISTORY)
  ResponseEntity<LabChecks.History> history(
      @PathVariable String checkpoint, @RequestParam(required = false) Long before) {
    return ResponseEntity.ok(checks.history(LabChecks.Checkpoint.fromKey(checkpoint), before));
  }

  @GetMapping(RESUME)
  ResponseEntity<LabChecks.Resume> resume() {
    var result = checks.resume();
    return result == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(result);
  }

  @PostMapping(RESUME + "/{checkpoint}")
  ResponseEntity<Void> remember(@PathVariable String checkpoint, HttpServletRequest request) {
    if (request.getQueryString() != null || request.getContentLengthLong() != 0) {
      return ResponseEntity.badRequest().build();
    }
    checks.remember(LabChecks.Checkpoint.fromKey(checkpoint));
    return ResponseEntity.noContent().build();
  }

  @ExceptionHandler({IllegalArgumentException.class, MethodArgumentTypeMismatchException.class})
  ResponseEntity<String> invalidCheckpoint() {
    return ResponseEntity.badRequest().body("Check the lab checkpoint and try again.");
  }

  @ExceptionHandler(DataAccessException.class)
  ResponseEntity<String> checkUnavailable() {
    return ResponseEntity.status(503).body("Lab check storage is unavailable.");
  }

  @ExceptionHandler(IOException.class)
  ResponseEntity<String> unavailable() {
    return ResponseEntity.status(503)
        .body("Practice files are unavailable. Check the lab folder and try again.");
  }
}
