package dev.solomaster.learning;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

/** Progress comes from distinct activities. Only a fresh first check can be evidence. */
record Progress(
    Course course, LocalDate today, List<Attempt> history, Set<String> approvedReviews) {
  Progress(Course course, LocalDate today, List<Attempt> history) {
    this(course, today, history, Set.of());
  }

  private static boolean isCheck(String stage) {
    return stage.equals("check") || stage.startsWith(SqlReview.STAGE_PREFIX);
  }

  record Attempt(
      int lesson,
      String stage,
      LocalDate day,
      String answer,
      boolean correct,
      boolean helped,
      int seconds,
      int mistakes) {}

  record Day(int id, String title, int percent, List<String> done) {}

  record Skill(String name, int successes, LocalDate due) {}

  record SkillActivity(
      int lesson, String title, String stage, LocalDate day, String outcome, boolean helped) {}

  record SkillDetail(
      Skill skill,
      int firstLesson,
      Integer freshCheck,
      String reviewVariant,
      List<SkillActivity> attempts) {}

  record Typing(String name, int passages, int wpm, int mistakes) {}

  record DueCheck(int lesson, String skill, LocalDate due, String variant) {
    DueCheck(int lesson, String skill, LocalDate due) {
      this(lesson, skill, due, null);
    }
  }

  record PracticeSuggestion(int lesson, String skill, LocalDate missedOn) {}

  record TodayPlan(DueCheck check, PracticeSuggestion practice) {}

  record Summary(
      LocalDate today,
      LocalDate start,
      int current,
      boolean returning,
      int percent,
      List<Day> days,
      List<Skill> skills,
      String review,
      List<String> gaps,
      int missed,
      List<Typing> typing,
      TodayPlan plan) {}

  static final Map<String, Integer> WEIGHTS =
      Map.of("study", 30, "exercise", 40, "check", 20, "type", 10);

  List<Attempt> attempts(int id, String stage) {
    return history.stream().filter(a -> a.lesson() == id && a.stage().equals(stage)).toList();
  }

  private Day day(int id) {
    var done =
        history.stream()
            .filter(
                a ->
                    a.lesson() == id
                        && a.correct()
                        && !a.stage().startsWith(SqlReview.STAGE_PREFIX))
            .map(Attempt::stage)
            .distinct()
            .toList();
    int percent = done.stream().mapToInt(s -> WEIGHTS.getOrDefault(s, 0)).sum();
    return new Day(id, course.lesson(id).title(), percent, done);
  }

  private Typing typing(String stage, String name) {
    var finished =
        history.stream()
            .filter(a -> a.stage().equals(stage) && a.correct() && a.seconds() > 0)
            .toList();
    int seconds = finished.stream().mapToInt(Attempt::seconds).sum();
    int chars = finished.stream().mapToInt(a -> a.answer().length()).sum();
    int wpm = seconds == 0 ? 0 : Math.round(chars * 12f / seconds);
    return new Typing(
        name, finished.size(), wpm, finished.stream().mapToInt(Attempt::mistakes).sum());
  }

  List<Skill> skills() {
    Map<String, Skill> result = new LinkedHashMap<>();
    for (int id = 1; id < course.lessons().size(); id++) {
      var name = course.lesson(id).check().skill();
      result.putIfAbsent(name, new Skill(name, 0, null));
    }
    for (var a : history) {
      if (a.lesson() == 0 || !isCheck(a.stage()) || a.helped()) continue;
      String name = course.lesson(a.lesson()).check().skill();
      var prior = result.get(name);
      if (!a.correct()) {
        result.put(name, new Skill(name, 0, a.day().plusDays(1)));
      } else if (prior.successes() < 3 && (prior.due() == null || !a.day().isBefore(prior.due()))) {
        int count = prior.successes() + 1;
        result.put(name, new Skill(name, count, count == 3 ? null : a.day().plusDays(count)));
      }
    }
    return List.copyOf(result.values());
  }

  List<SkillDetail> skillDetails() {
    return skills().stream()
        .map(
            skill -> {
              List<Integer> checkLessons = skillLessons(skill.name());
              Integer freshCheck = freshCheck(checkLessons);
              var attempts =
                  history.reversed().stream()
                      .filter(a -> a.lesson() > 0)
                      .filter(a -> a.stage().equals("exercise") || isCheck(a.stage()))
                      .filter(
                          a -> {
                            var lesson = course.lesson(a.lesson());
                            return (isCheck(a.stage())
                                    ? lesson.check().skill()
                                    : lesson.exercise().skill())
                                .equals(skill.name());
                          })
                      .map(
                          a ->
                              new SkillActivity(
                                  a.lesson(),
                                  a.stage().startsWith(SqlReview.STAGE_PREFIX)
                                      ? "Fresh SQL review"
                                      : course.lesson(a.lesson()).title(),
                                  a.stage(),
                                  a.day(),
                                  a.answer().equals("help")
                                      ? "Help opened"
                                      : a.correct() ? "Correct" : "Needs practice",
                                  a.helped()))
                      .toList();
              return new SkillDetail(
                  skill,
                  checkLessons.getFirst(),
                  freshCheck,
                  freshCheck == null ? availableVariant(skill) : null,
                  attempts);
            })
        .toList();
  }

  private List<Integer> skillLessons(String skill) {
    return IntStream.range(1, course.lessons().size())
        .filter(id -> course.lesson(id).check().skill().equals(skill))
        .boxed()
        .toList();
  }

  private Integer freshCheck(List<Integer> lessons) {
    return lessons.stream().filter(id -> attempts(id, "check").isEmpty()).findFirst().orElse(null);
  }

  String availableVariant(Skill skill) {
    if (skill.due() == null || today.isBefore(skill.due())) return null;
    var bank = SqlReview.Bank.forSkill(skill.name());
    if (!approvedReviews.contains(bank.key) || freshCheck(skillLessons(skill.name())) != null) {
      return null;
    }
    return bank.variants().stream()
        .filter(variant -> attempts(bank.anchor, variant.stage()).isEmpty())
        .map(SqlReview.Variant::id)
        .findFirst()
        .orElse(null);
  }

  private DueCheck dueCheck(List<Skill> skills) {
    for (Skill skill :
        skills.stream()
            .filter(s -> s.due() != null && !s.due().isAfter(today))
            .sorted(Comparator.comparing(Skill::due))
            .toList()) {
      Integer lesson = freshCheck(skillLessons(skill.name()));
      if (lesson != null) {
        return new DueCheck(lesson, skill.name(), skill.due());
      }
      String variant = availableVariant(skill);
      if (variant != null) {
        return new DueCheck(
            SqlReview.Bank.forSkill(skill.name()).anchor, skill.name(), skill.due(), variant);
      }
    }
    return null;
  }

  private PracticeSuggestion practiceSuggestion() {
    var followedBySuccess = new HashSet<String>();
    var finishedExercises = new HashSet<Integer>();
    for (Attempt attempt : history) {
      if (attempt.stage().equals("exercise") && attempt.correct()) {
        finishedExercises.add(attempt.lesson());
      }
    }
    for (Attempt attempt : history.reversed()) {
      if (attempt.lesson() == 0
          || attempt.day().isBefore(today.minusDays(6))
          || !(attempt.stage().equals("exercise") || isCheck(attempt.stage()))) {
        continue;
      }
      String skill = course.lesson(attempt.lesson()).check().skill();
      if (attempt.correct()) {
        followedBySuccess.add(skill);
      } else if (!attempt.answer().equals("help") && !followedBySuccess.contains(skill)) {
        if (!finishedExercises.contains(attempt.lesson())) {
          return new PracticeSuggestion(attempt.lesson(), skill, attempt.day());
        }
        for (int lesson : skillLessons(skill)) {
          if (!finishedExercises.contains(lesson)) {
            return new PracticeSuggestion(lesson, skill, attempt.day());
          }
        }
      }
    }
    return null;
  }

  Summary summary() {
    List<Day> days = new ArrayList<>();
    for (int i = 0; i < course.lessons().size(); i++) days.add(day(i));
    int sum = 0;
    int firstOpen = Course.DAYS + 1;
    for (int i = 1; i <= Course.DAYS; i++) {
      sum += days.get(i).percent();
      if (firstOpen > Course.DAYS && days.get(i).percent() < 90) firstOpen = i;
    }
    var regular =
        history.stream()
            .filter(a -> a.lesson() > 0 && !a.stage().startsWith(SqlReview.STAGE_PREFIX))
            .toList();
    var last = regular.isEmpty() ? null : regular.getLast();
    int current = today.isBefore(course.start()) ? 0 : firstOpen;
    if (current != 0
        && last != null
        && last.day().equals(today)
        && days.get(last.lesson()).percent() >= 90
        && last.lesson() <= firstOpen) current = last.lesson();
    boolean returning =
        current != 0
            && (last == null
                ? today.isAfter(course.start())
                : last.day().isBefore(today.minusDays(1)));
    var gaps =
        regular.stream()
            .filter(a -> !a.correct() && a.stage().equals("check"))
            .map(a -> course.lesson(a.lesson()).check().skill())
            .distinct()
            .toList();
    var skills = skills();
    int missed = 0;
    for (int i = 0; i < Course.DAYS; i++) {
      var date = course.start().plusDays(i);
      if (date.isBefore(today) && regular.stream().noneMatch(a -> a.day().equals(date))) missed++;
    }
    String review =
        skills.stream()
            .filter(s -> s.due() != null && !s.due().isAfter(today))
            .sorted(java.util.Comparator.comparing(Skill::due))
            .map(Skill::name)
            .findFirst()
            .orElse("");
    return new Summary(
        today,
        course.start(),
        current,
        returning,
        Math.round(sum / (float) Course.DAYS),
        days,
        skills,
        review,
        gaps,
        missed,
        List.of(typing("type", "English"), typing("code", "SQL")),
        new TodayPlan(dueCheck(skills), practiceSuggestion()));
  }
}
