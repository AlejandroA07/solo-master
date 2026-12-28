package dev.solomaster.learning;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

/** One prepared week, with a warm-up at index zero and a follow-up at index eight. */
record Course(LocalDate start, List<Lesson> lessons) {
  static final int DAYS = 7;

  static Course load() throws IOException {
    try (var stream = new ClassPathResource("learning/database.json").getInputStream()) {
      return JsonMapper.builder().build().readValue(stream, Course.class);
    }
  }

  Lesson lesson(int index) {
    if (index < 0 || index >= lessons.size()) throw new IllegalArgumentException();
    return lessons.get(index);
  }

  record Lesson(
      String title,
      String subtitle,
      String recall,
      Map<String, String> terms,
      String example,
      Task exercise,
      Task check,
      String passage,
      String code,
      String extension,
      String source,
      String url) {}

  record Prompt(
      String table,
      List<String> columns,
      List<List<String>> rows,
      String query,
      String question,
      List<String> options,
      boolean multiple) {}

  record Task(
      Prompt prompt,
      String solution,
      String hint,
      String explanation,
      List<String> checklist,
      String skill) {
    String validate(String answer) {
      if (answer.equals("help")) return answer;
      if (!answer.matches("[0-5](,[0-5]){0,5}")) throw new IllegalArgumentException();
      var ids = List.of(answer.split(","));
      if ((!prompt.multiple() && ids.size() != 1)
          || Set.copyOf(ids).size() != ids.size()
          || ids.stream().anyMatch(i -> Integer.parseInt(i) >= prompt.options().size()))
        throw new IllegalArgumentException();
      return ids.stream().sorted().collect(Collectors.joining(","));
    }
  }
}
