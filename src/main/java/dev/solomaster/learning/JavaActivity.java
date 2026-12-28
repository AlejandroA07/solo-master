package dev.solomaster.learning;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;

record JavaActivity(JdbcClient db, Clock clock) {
  private static final String ACTIVITY = "loop-boundaries-v1";
  private static final Question PRACTICE =
      new Question(
          """
          String[] jobs = {"index", "sync", "export"};
          for (int i = 0; i <= jobs.length; i++) {
              System.out.println(jobs[i]);
          }
          """,
          "Explain which index first fails and why. Then choose the rule that fixes it.",
          List.of(
              "Index 2 fails. Use i < jobs.length - 1.",
              "Index 3 fails. Use i < jobs.length to stop before the first invalid index.",
              "Index 3 fails. Start i at 1 and keep the same condition."));
  private static final Question CHECK =
      new Question(
          """
          int[] attempts = {2, 2, 3, 5};
          // Visit each pair of neighbouring values once.
          for (int i = /* start */; /* condition */; i++) {
              System.out.println(attempts[i - 1] + " -> " + attempts[i]);
          }
          """,
          "Work out the first and last pairs. Which bounds also work for zero or one value?",
          List.of(
              "Start at 0 and continue while i < attempts.length.",
              "Start at 1 and continue while i <= attempts.length.",
              "Start at 1 and continue while i < attempts.length."));
  private static final String CHECK_FEEDBACK =
      "Start at 1 so the first pair uses indices 0 and 1. Stop before the length so the last"
          + " pair uses indices 2 and 3. With zero or one value, the loop runs zero times.";

  record Question(String code, String prompt, List<String> options) {}

  record Saved(boolean practicePassed, LocalDate due, Boolean checkPassed) {}

  record View(
      boolean approved,
      boolean practicePassed,
      LocalDate due,
      Boolean checkPassed,
      Question question,
      String feedback) {}

  record Review(String action, Integer choice) {}

  private Saved saved() {
    return db.sql(
            "SELECT practice_passed, due, check_passed FROM learning_java_activity WHERE activity = ?")
        .param(ACTIVITY)
        .query(
            (row, index) ->
                new Saved(
                    row.getBoolean("practice_passed"),
                    row.getString("due") == null ? null : LocalDate.parse(row.getString("due")),
                    row.getObject("check_passed") == null ? null : row.getBoolean("check_passed")))
        .optional()
        .orElse(null);
  }

  View view() {
    return view(saved(), null);
  }

  private View view(Saved state, String feedback) {
    if (state == null) return new View(false, false, null, null, PRACTICE, null);
    Question question = null;
    if (!state.practicePassed()) {
      question = PRACTICE;
    } else if (ready(state)) {
      question = CHECK;
    }
    return new View(
        true,
        state.practicePassed(),
        state.due(),
        state.checkPassed(),
        question,
        state.checkPassed() == null ? feedback : CHECK_FEEDBACK);
  }

  private boolean ready(Saved state) {
    return state.due() != null
        && !LocalDate.now(clock).isBefore(state.due())
        && state.checkPassed() == null;
  }

  View review(Review input) {
    if (input.action() == null) throw new IllegalArgumentException();
    Integer choice = input.choice();
    if (choice != null && (choice < 0 || choice >= PRACTICE.options().size())) {
      throw new IllegalArgumentException();
    }
    Saved state = saved();
    String feedback = null;
    switch (input.action()) {
      case "approve" -> {
        if (choice != null) throw new IllegalArgumentException();
        db.sql("INSERT OR IGNORE INTO learning_java_activity(activity) VALUES(?)")
            .param(ACTIVITY)
            .update();
      }
      case "practice" -> {
        if (state == null || choice == null) throw new IllegalArgumentException();
        if (!state.practicePassed()) {
          if (choice == 1) {
            db.sql("UPDATE learning_java_activity SET practice_passed = 1 WHERE activity = ?")
                .param(ACTIVITY)
                .update();
          } else {
            feedback = "Trace the index values. Where does an array of three entries end?";
          }
        }
      }
      case "schedule" -> {
        if (choice != null || state == null || !state.practicePassed()) {
          throw new IllegalArgumentException();
        }
        db.sql("UPDATE learning_java_activity SET due = ? WHERE activity = ? AND due IS NULL")
            .params(LocalDate.now(clock).plusDays(2).toString(), ACTIVITY)
            .update();
      }
      case "check" -> {
        if (state == null || choice == null || !ready(state)) throw new IllegalArgumentException();
        db.sql("UPDATE learning_java_activity SET check_passed = ? WHERE activity = ?")
            .params(choice == 2, ACTIVITY)
            .update();
      }
      default -> throw new IllegalArgumentException();
    }
    return view(saved(), feedback);
  }
}
