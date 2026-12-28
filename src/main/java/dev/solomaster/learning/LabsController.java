package dev.solomaster.learning;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;

/** Lab files are for the single local learner, behind the existing Learning request filters. */
@Controller
public class LabsController {
  private static final String FILES = "/learning/api/labs/overnight-jobs/files";
  private final LabFiles files;

  LabsController(@Value("${solomaster.learning.labs-path}") String root) {
    files = new LabFiles(Path.of(root));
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

  @ExceptionHandler(IOException.class)
  ResponseEntity<String> unavailable() {
    return ResponseEntity.status(503)
        .body("Practice files are unavailable. Check the lab folder and try again.");
  }
}
