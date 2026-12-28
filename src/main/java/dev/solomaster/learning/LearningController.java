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
import org.springframework.web.bind.annotation.PathVariable;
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
  private final Drafts drafts;
  private final JavaActivity javaActivity;

  LearningController(
      JdbcClient db,
      Drafts drafts,
      @Value("${solomaster.learning.vault-path}") String vault,
      @Value("${solomaster.learning.log:.scratch/language.md}") String log)
      throws IOException {
    this.course = Course.load();
    var clock = Clock.system(ZoneId.of("Europe/Stockholm"));
    practice = new Practice(db, course, clock);
    javaActivity = new JavaActivity(db, clock);
    notes = new Notes(vault);
    vocabulary = new Vocabulary(db, log);
    this.drafts = drafts;
  }

  @GetMapping("/session")
  Practice.Session session(@RequestParam(required = false) Integer lesson) {
    return practice.session(lesson);
  }

  @GetMapping("/skills")
  Practice.SkillMap skills() {
    return practice.skillMap();
  }

  @GetMapping("/sql-review")
  List<Practice.ReviewSet> reviewSets() {
    return practice.reviewSets();
  }

  @PostMapping("/sql-review")
  @Transactional
  List<Practice.ReviewSet> approveReviewSet(@RequestBody Practice.ReviewApproval approval) {
    return practice.approveReviewSet(approval);
  }

  @GetMapping("/sql-review/{id}")
  Practice.ReviewView reviewVariant(@PathVariable String id) {
    return practice.reviewView(id);
  }

  @PostMapping("/sql-review/{id}")
  @Transactional
  Practice.Feedback answerReview(
      @PathVariable String id, @RequestBody Practice.ReviewAnswer answer) {
    return practice.reviewAnswer(id, answer);
  }

  @GetMapping("/java")
  JavaActivity.View javaActivity() {
    return javaActivity.view();
  }

  @PostMapping("/java")
  @Transactional
  JavaActivity.View reviewJava(@RequestBody JavaActivity.Review review) {
    return javaActivity.review(review);
  }

  @GetMapping("/drafts")
  List<Drafts.Summary> drafts() {
    return drafts.summaries();
  }

  @GetMapping("/drafts/{id}")
  ResponseEntity<Drafts.Draft> draft(@PathVariable long id) {
    return ResponseEntity.of(drafts.find(id));
  }

  @PostMapping("/drafts/{id}")
  ResponseEntity<Drafts.Draft> reviewDraft(
      @PathVariable long id, @RequestBody Drafts.Review review) {
    boolean saved = drafts.review(id, review);
    return drafts
        .find(id)
        .map(draft -> ResponseEntity.status(saved ? 200 : 409).body(draft))
        .orElseGet(() -> ResponseEntity.notFound().build());
  }

  @GetMapping("/drafts/{id}/exercise")
  ResponseEntity<Drafts.Exercise> draftExercise(@PathVariable long id) {
    return ResponseEntity.of(drafts.exercise(id));
  }

  @GetMapping("/drafts/{id}/example")
  ResponseEntity<Drafts.Example> draftExample(@PathVariable long id) {
    return ResponseEntity.of(drafts.example(id));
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
