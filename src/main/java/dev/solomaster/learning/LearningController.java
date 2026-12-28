package dev.solomaster.learning;

import java.io.IOException;
import java.time.Clock;
import java.time.ZoneId;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** Local, single learner. The shared loopback and cross-site filter also covers these endpoints. */
@RestController
@RequestMapping("/learning/api")
public class LearningController {
  private final Practice practice;
  private final Course course;
  private final Notes notes;
  private final Vocabulary vocabulary;

  LearningController(
      JdbcClient db,
      @Value("${solomaster.learning.vault-path}") String vault,
      @Value("${solomaster.learning.log:.scratch/language.md}") String log)
      throws IOException {
    this.course = Course.load();
    practice = new Practice(db, course, Clock.system(ZoneId.of("Europe/Stockholm")));
    notes = new Notes(vault);
    vocabulary = new Vocabulary(db, log);
  }

  @GetMapping("/session")
  Practice.Session session(@RequestParam(required = false) Integer lesson) {
    return practice.session(lesson);
  }

  @GetMapping("/skills")
  Practice.SkillMap skills() {
    return practice.skillMap();
  }

  @PostMapping("/attempt")
  @Transactional
  Practice.Feedback attempt(@RequestBody Practice.Submission input) {
    return practice.attempt(input);
  }

  @GetMapping("/notes")
  List<Notes.Note> notes() throws IOException {
    return notes.list();
  }

  @PostMapping("/notes")
  ResponseEntity<Notes.Note> saveNote(@RequestBody Notes.Edit edit) throws IOException {
    if (edit.lesson() != null) course.lesson(edit.lesson());
    var result = notes.save(edit);
    return ResponseEntity.status(result.conflict() ? 409 : 200).body(result.note());
  }

  @GetMapping("/words")
  Vocabulary.Inbox words() throws IOException {
    return vocabulary.inbox();
  }

  @PostMapping("/words")
  @Transactional(rollbackFor = IOException.class)
  void review(@RequestBody List<Vocabulary.Decision> decisions) throws IOException {
    vocabulary.review(decisions);
  }

  @ExceptionHandler({
    IllegalArgumentException.class,
    HttpMessageNotReadableException.class,
    MethodArgumentTypeMismatchException.class
  })
  ResponseEntity<String> invalid() {
    return ResponseEntity.badRequest().body("Check the entry and try again.");
  }

  @ExceptionHandler({IOException.class, DataAccessException.class})
  ResponseEntity<String> unavailable() {
    return ResponseEntity.status(503)
        .body("Local storage is unavailable. Check your setup and retry.");
  }
}
