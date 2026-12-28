package dev.solomaster.learning;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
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
    return new Progress(course, LocalDate.now(clock), history);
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
        p.history().stream().filter(a -> a.lesson() == id).toList());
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
    db.sql(
            """
      INSERT INTO learning_attempt(lesson,stage,day,answer,correct,helped,seconds,mistakes)
      VALUES(?,?,?,?,?,?,?,?) ON CONFLICT(lesson,stage,answer) DO NOTHING
      """)
        .params(
            id,
            stage,
            p.today().toString(),
            answer,
            correct,
            helped,
            input.seconds(),
            input.mistakes())
        .update();
    return new Feedback(correct, helped, explanation, checklist);
  }
}
