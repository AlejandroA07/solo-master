package dev.solomaster.learning;

import static org.assertj.core.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ProgressTests {
  private final Course course;
  private final LocalDate monday;
  private final List<Progress.Attempt> attempts = new ArrayList<>();

  ProgressTests() throws IOException {
    course = Course.load();
    monday = course.start();
  }

  private void record(int lesson, int day, String stage, boolean correct, boolean help) {
    attempts.add(
        new Progress.Attempt(lesson, stage, monday.plusDays(day), "", correct, help, 0, 0));
  }

  private Progress.Summary on(int day) {
    return new Progress(course, monday.plusDays(day), attempts).summary();
  }

  @Test
  void warmUpAndTypingDoNotChangeMastery() {
    for (var stage : Progress.WEIGHTS.keySet()) record(0, -1, stage, true, false);
    assertThat(on(-1).current()).isZero();
    assertThat(on(0).percent()).isZero();
    record(1, 0, "type", true, false);
    record(1, 0, "type", true, false);
    record(1, 0, "code", true, false);
    assertThat(on(0).days().get(1).percent()).isEqualTo(10);
    assertThat(on(0).skills()).allMatch(s -> s.successes() == 0);
  }

  @Test
  void partialCreditBreakAndFollowUp() {
    for (int id = 1; id <= 2; id++)
      for (var stage : Progress.WEIGHTS.keySet()) record(id, id - 1, stage, true, false);
    for (String stage : List.of("study", "exercise", "check")) record(3, 2, stage, true, false);
    assertThat(on(2).current()).isEqualTo(3);
    assertThat(on(2).percent()).isEqualTo(41);
    assertThat(on(5).current()).isEqualTo(4);
    assertThat(on(5).returning()).isTrue();
    assertThat(on(5).missed()).isEqualTo(2);
    assertThat(on(5).review()).isNotBlank();
    assertThat(on(5).gaps()).isEmpty();
    record(3, 5, "type", true, false);
    for (int id = 4; id <= 7; id++)
      for (var stage : Progress.WEIGHTS.keySet()) record(id, id - 1, stage, true, false);
    assertThat(on(7).current()).isEqualTo(8);
    assertThat(on(7).percent()).isEqualTo(100);
    assertThat(on(7).skills()).allMatch(s -> s.successes() == 3);
  }

  @Test
  void typingStatsSeparateCodeFromProse() {
    attempts.add(new Progress.Attempt(0, "type", monday, "hello", true, false, 2, 1));
    attempts.add(new Progress.Attempt(0, "code", monday, "SELECT id;", true, false, 6, 3));
    assertThat(on(0).typing())
        .containsExactly(
            new Progress.Typing("English", 1, 30, 1), new Progress.Typing("SQL", 1, 20, 3));
  }

  @Test
  void noCreditForHelpOrCrammingAndFailedCheckResets() {
    record(2, 1, "check", true, false);
    record(3, 1, "check", true, false);
    record(5, 2, "check", true, true);
    assertThat(on(3).skills().get(1).successes()).isEqualTo(1);
    record(7, 6, "check", false, false);
    record(7, 6, "check", true, true);
    assertThat(on(7).skills().get(1).successes()).isZero();
    assertThat(on(7).review()).isEqualTo("Filtering rows");
  }

  @Test
  void todaySelectsTheEarliestDueSkillWithAnUnseenCheck() {
    record(1, 0, "check", true, false);
    record(2, 1, "check", true, false);
    assertThat(on(0).plan().check()).isNull();
    assertThat(on(2).plan().check())
        .isEqualTo(new Progress.DueCheck(4, "Reading tables", monday.plusDays(1)));
    record(4, 2, "check", false, true);
    assertThat(on(2).plan().check().lesson()).isEqualTo(6);
    record(6, 2, "check", false, true);
    assertThat(on(2).plan().check())
        .isEqualTo(new Progress.DueCheck(3, "Filtering rows", monday.plusDays(2)));
  }

  @Test
  void todaySuggestsPracticeForAnUnresolvedRecentMistake() {
    record(2, 0, "exercise", true, false);
    record(2, 1, "check", false, false);
    record(1, 2, "check", false, false);
    assertThat(on(2).plan().practice())
        .isEqualTo(new Progress.PracticeSuggestion(1, "Reading tables", monday.plusDays(2)));
    record(1, 2, "exercise", true, false);
    assertThat(on(2).plan().practice())
        .isEqualTo(new Progress.PracticeSuggestion(3, "Filtering rows", monday.plusDays(1)));
    assertThat(on(8).plan().practice()).isNull();
    record(3, 8, "exercise", true, false);
    assertThat(on(8).plan().practice()).isNull();
  }

  @Test
  void openingHelpAloneDoesNotCreateATodayPracticeSuggestion() {
    attempts.add(new Progress.Attempt(2, "check", monday, "help", false, true, 0, 0));
    record(0, 0, "check", false, false);
    assertThat(on(0).plan().practice()).isNull();
    assertThat(on(0).plan().check()).isNull();
  }

  @Test
  void reviewVariantsAreDistinctAndUseThePreparedSkillBoundaries() {
    for (var bank : SqlReview.Bank.values()) {
      assertThat(course.lesson(bank.anchor).check().skill()).isEqualTo(bank.skill);
      assertThat(bank.variants())
          .extracting(
              variant ->
                  variant.task().prompt().query()
                      + variant.task().prompt().question()
                      + variant.task().prompt().table())
          .doesNotHaveDuplicates();
      for (var variant : bank.variants()) {
        var task = variant.task();
        assertThat(task.prompt().options()).hasSize(3).doesNotHaveDuplicates();
        assertThat(task.validate(task.solution())).isEqualTo(task.solution());
        assertThat(task.prompt().table()).isNotEqualTo(bank.example().prompt().table());
      }
    }
  }

  @Test
  void allPreparedActivitiesHaveValidResponsesAndFreshChecks() {
    assertThat(course.lessons()).hasSize(9);
    assertThat(course.lessons())
        .extracting(l -> l.check().prompt().table())
        .doesNotHaveDuplicates();
    for (var lesson : course.lessons()) {
      assertThat(lesson.terms()).isNotEmpty();
      assertThat(lesson.url()).startsWith("https://");
      for (var task : List.of(lesson.exercise(), lesson.check())) {
        assertThat(task.validate(task.solution())).isEqualTo(task.solution());
        assertThat(task.checklist()).hasSize(2);
        assertThat(task.prompt().rows())
            .allMatch(row -> row.size() == task.prompt().columns().size());
        assertThatThrownBy(() -> task.validate("0,0")).isInstanceOf(IllegalArgumentException.class);
      }
    }
  }

  @Test
  void learningHasNoDependencyOnResearch() throws IOException {
    try (var files = Files.walk(Path.of("src/main/java/dev/solomaster/learning"))) {
      var sources = files.filter(p -> p.toString().endsWith(".java")).toList();
      assertThat(sources).isNotEmpty();
      for (var file : sources)
        assertThat(Files.readString(file)).doesNotContain("dev.solomaster.research.");
    }
  }
}
