package dev.solomaster.learning;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Learning owns the draft lifecycle. Research can only propose an excerpt from a brief. */
@Service
public class Drafts {
  private static final Pattern SOURCE_NAME = Pattern.compile("[a-z0-9][a-z0-9-]{0,123}\\.md");
  private final JdbcClient db;

  Drafts(JdbcClient db) {
    this.db = db;
  }

  public long propose(String sourceName, String sourceTitle, String excerpt) {
    if (sourceName == null || !SOURCE_NAME.matcher(sourceName).matches()) {
      throw new IllegalArgumentException();
    }
    String title = text(sourceTitle, 200);
    String claim = text(excerpt, 1000);
    if (title.isBlank() || claim.isBlank()) {
      throw new IllegalArgumentException();
    }
    db.sql(
            """
        INSERT INTO learning_exercise_draft (source_name, source_title, excerpt)
        VALUES (?, ?, ?)
        ON CONFLICT (source_name, excerpt) DO NOTHING
        """)
        .params(sourceName, title, claim)
        .update();
    return db.sql("SELECT id FROM learning_exercise_draft WHERE source_name = ? AND excerpt = ?")
        .params(sourceName, claim)
        .query(Long.class)
        .single();
  }

  record Summary(long id, String sourceTitle, String excerpt, String question, String status) {}

  record Draft(
      long id,
      String sourceName,
      String sourceTitle,
      String excerpt,
      String question,
      String answer,
      String status,
      int revision) {}

  record Review(String action, Integer revision, String question, String answer) {}

  record Exercise(long id, String question, String sourceName, String sourceTitle) {}

  record Example(String answer) {}

  List<Summary> summaries() {
    return db.sql(
            """
        SELECT id, source_title, substr(excerpt, 1, 150) AS preview, question, status
        FROM learning_exercise_draft ORDER BY id DESC
        """)
        .query(
            (row, i) ->
                new Summary(
                    row.getLong("id"),
                    row.getString("source_title"),
                    row.getString("preview"),
                    row.getString("question"),
                    row.getString("status")))
        .list();
  }

  Optional<Draft> find(long id) {
    return db.sql(
            """
        SELECT id, source_name, source_title, excerpt, question, example_answer, status, revision
        FROM learning_exercise_draft WHERE id = ?
        """)
        .params(id)
        .query(
            (row, i) ->
                new Draft(
                    row.getLong("id"),
                    row.getString("source_name"),
                    row.getString("source_title"),
                    row.getString("excerpt"),
                    row.getString("question"),
                    row.getString("example_answer"),
                    row.getString("status"),
                    row.getInt("revision")))
        .optional();
  }

  boolean review(long id, Review review) {
    if (review.action() == null || review.revision() == null || review.revision() < 0) {
      throw new IllegalArgumentException();
    }
    if (review.action().equals("reopen")) {
      return db.sql(
                  """
          UPDATE learning_exercise_draft SET status = 'draft', revision = revision + 1
          WHERE id = ? AND revision = ? AND status = 'rejected'
          """)
              .params(id, review.revision())
              .update()
          == 1;
    }
    String status =
        switch (review.action()) {
          case "save" -> "draft";
          case "approve" -> "approved";
          case "reject" -> "rejected";
          default -> throw new IllegalArgumentException();
        };
    String question = text(review.question(), 1000);
    String answer = text(review.answer(), 4000);
    if (status.equals("approved") && (question.isBlank() || answer.isBlank())) {
      throw new IllegalArgumentException();
    }
    return db.sql(
                """
        UPDATE learning_exercise_draft
        SET status = ?, question = ?, example_answer = ?, revision = revision + 1
        WHERE id = ? AND revision = ? AND status = 'draft'
        """)
            .params(status, question, answer, id, review.revision())
            .update()
        == 1;
  }

  Optional<Exercise> exercise(long id) {
    return db.sql(
            """
        SELECT id, question, source_name, source_title FROM learning_exercise_draft
        WHERE id = ? AND status = 'approved'
        """)
        .params(id)
        .query(
            (row, i) ->
                new Exercise(
                    row.getLong("id"),
                    row.getString("question"),
                    row.getString("source_name"),
                    row.getString("source_title")))
        .optional();
  }

  Optional<Example> example(long id) {
    return db.sql(
            """
        SELECT example_answer FROM learning_exercise_draft WHERE id = ? AND status = 'approved'
        """)
        .params(id)
        .query((row, i) -> new Example(row.getString("example_answer")))
        .optional();
  }

  private static String text(String value, int limit) {
    if (value == null || value.length() > limit || value.indexOf(0) >= 0) {
      throw new IllegalArgumentException();
    }
    return value.strip();
  }
}
