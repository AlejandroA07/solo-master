package dev.solomaster.learning;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;

record Practice(JdbcClient db, Course course, Clock clock) {
  private Progress progress() {
    var history =
        db.sql("SELECT * FROM learning_attempt ORDER BY id")
            .query(
                (rs, i) ->
                    new Progress.Attempt(
                        rs.getInt("lesson"),
                        rs.getString("stage"),
                        LocalDate.parse(rs.getString("day")),
                        rs.getString("answer"),
                        rs.getBoolean("correct"),
                        rs.getBoolean("helped"),
                        rs.getInt("seconds"),
                        rs.getInt("mistakes")))
            .list();
    return new Progress(course, LocalDate.now(clock), history, approvedReviewSets());
  }

  private Set<String> approvedReviewSets() {
    return Set.copyOf(
        db.sql("SELECT question_set FROM learning_sql_review_approval").query(String.class).list());
  }

  record ReviewSet(
      String key,
      String skill,
      String scope,
      int questions,
      boolean approved,
      Course.Prompt example,
      String exampleAnswer,
      String explanation) {}

  record ReviewApproval(String questionSet) {}

  record ReviewAnswer(String answer) {}

  record ReviewView(String skill, Course.Prompt prompt, Feedback result) {}

  List<ReviewSet> reviewSets() {
    var approved = approvedReviewSets();
    return Arrays.stream(SqlReview.Bank.values())
        .map(
            bank -> {
              var example = bank.example();
              return new ReviewSet(
                  bank.key,
                  bank.skill,
                  bank.scope,
                  bank.variants().size(),
                  approved.contains(bank.key),
                  example.prompt(),
                  example.prompt().options().get(Integer.parseInt(example.solution())),
                  example.explanation());
            })
        .toList();
  }

  List<ReviewSet> approveReviewSet(ReviewApproval approval) {
    var bank = SqlReview.Bank.fromKey(approval.questionSet());
    db.sql("INSERT OR IGNORE INTO learning_sql_review_approval(question_set) VALUES(?)")
        .param(bank.key)
        .update();
    return reviewSets();
  }

  ReviewView reviewView(String id) {
    var variant = SqlReview.Variant.find(id);
    var p = progress();
    var previous = p.attempts(variant.bank().anchor, variant.stage());
    var result = previous.isEmpty() ? null : reviewResult(variant, previous.getFirst().correct());
    return new ReviewView(
        variant.bank().skill,
        result == null && available(p, variant) ? variant.task().prompt() : null,
        result);
  }

  Feedback reviewAnswer(String id, ReviewAnswer input) {
    var variant = SqlReview.Variant.find(id);
    var p = progress();
    if (input.answer() == null || input.answer().length() != 1 || !available(p, variant)) {
      throw new IllegalArgumentException();
    }
    boolean correct = variant.task().solution().equals(variant.task().validate(input.answer()));
    save(variant.bank().anchor, variant.stage(), p.today(), input.answer(), correct, false, 0, 0);
    return reviewResult(variant, correct);
  }

  private static boolean available(Progress progress, SqlReview.Variant variant) {
    return progress.skills().stream()
        .filter(skill -> skill.name().equals(variant.bank().skill))
        .anyMatch(skill -> variant.id().equals(progress.availableVariant(skill)));
  }

  private static Feedback reviewResult(SqlReview.Variant variant, boolean correct) {
    return new Feedback(correct, false, variant.task().explanation(), List.of());
  }

  record Session(
      Progress.Summary summary,
      int id,
      String subtitle,
      String recall,
      Map<String, String> terms,
      String example,
      Course.Prompt exercise,
      Course.Prompt check,
      String passage,
      String code,
      String extension,
      String source,
      String url,
      List<Progress.Attempt> attempts) {}

  record LabCompletion(String checkpoint, boolean completed, String checkedAt) {}

  record SkillMap(LocalDate today, List<Progress.SkillDetail> skills, List<LabCompletion> labs) {}

  SkillMap skillMap() {
    var progress = progress();
    var labs =
        db.sql(
                "SELECT checkpoint, completed, checked_at FROM learning_lab_check ORDER BY checkpoint")
            .query(
                (row, i) ->
                    new LabCompletion(
                        row.getString("checkpoint"),
                        row.getBoolean("completed"),
                        row.getString("checked_at")))
            .list();
    return new SkillMap(progress.today(), progress.skillDetails(), labs);
  }

  Session session(Integer lesson) {
    var p = progress();
    var summary = p.summary();
    int id = lesson == null ? summary.current() : lesson;
    var l = course.lesson(id);
    return new Session(
        summary,
        id,
        l.subtitle(),
        l.recall(),
        l.terms(),
        l.example(),
        l.exercise().prompt(),
        l.check().prompt(),
        l.passage(),
        l.code(),
        l.extension(),
        l.source(),
        l.url(),
        p.history().stream()
            .filter(a -> a.lesson() == id && !a.stage().startsWith(SqlReview.STAGE_PREFIX))
            .toList());
  }

  record Submission(Integer lesson, String stage, String answer, int seconds, int mistakes) {}

  record Feedback(boolean correct, boolean helped, String explanation, List<String> checklist) {}

  Feedback attempt(Submission input) {
    if (input.lesson() == null
        || input.stage() == null
        || input.answer() == null
        || input.answer().length() > 400
        || input.seconds() < 0
        || input.seconds() > 86400
        || input.mistakes() < 0
        || input.mistakes() > 10000) throw new IllegalArgumentException();
    int id = input.lesson();
    var lesson = course.lesson(id);
    var stage = input.stage();
    String answer = input.answer();
    var p = progress();
    var previous = p.attempts(id, stage);
    boolean correct = true;
    boolean helped = !previous.isEmpty();
    String explanation = "";
    List<String> checklist = List.of();
    switch (stage) {
      case "study" -> {
        if (!"done".equals(answer)) throw new IllegalArgumentException();
      }
      case "type", "code" -> {
        if (!answer.equals(stage.equals("type") ? lesson.passage() : lesson.code()))
          throw new IllegalArgumentException();
      }
      case "exercise", "check" -> {
        var task = stage.equals("exercise") ? lesson.exercise() : lesson.check();
        answer = task.validate(answer);
        correct = task.solution().equals(answer);
        helped = helped || answer.equals("help");
        explanation = correct || answer.equals("help") ? task.explanation() : task.hint();
        if (correct || answer.equals("help")) checklist = task.checklist();
      }
      default -> throw new IllegalArgumentException();
    }
    save(id, stage, p.today(), answer, correct, helped, input.seconds(), input.mistakes());
    return new Feedback(correct, helped, explanation, checklist);
  }

  private void save(
      int lesson,
      String stage,
      LocalDate day,
      String answer,
      boolean correct,
      boolean helped,
      int seconds,
      int mistakes) {
    db.sql(
            """
      INSERT INTO learning_attempt(lesson,stage,day,answer,correct,helped,seconds,mistakes)
      VALUES(?,?,?,?,?,?,?,?) ON CONFLICT(lesson,stage,answer) DO NOTHING
      """)
        .params(lesson, stage, day.toString(), answer, correct, helped, seconds, mistakes)
        .update();
  }
}
