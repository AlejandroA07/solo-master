package dev.solomaster.learning;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class SqlReview {
  private SqlReview() {}

  static final String STAGE_PREFIX = "review-";
  private static final List<Data> TABLES =
      List.of(
          new Data("deliveries", "parcel", "boxes", List.of("oak", "elm", "ash"), 2, 5, 6),
          new Data("build_queue", "project", "workers", List.of("web", "app", "api"), 8, 1, 4),
          new Data("reservations", "room", "guests", List.of("Birch", "Maple", "Pine"), 6, 3, 5),
          new Data(
              "print_queue", "document", "pages", List.of("plan", "report", "letter"), 4, 7, 2),
          new Data("inventory", "part", "units", List.of("bolt", "nut", "washer"), 5, 9, 3),
          new Data("workshops", "course", "seats", List.of("Java", "SQL", "Git"), 3, 2, 8));

  private static final Data EXAMPLE =
      new Data("tool_loan", "tool", "days", List.of("saw", "drill", "wrench"), 2, 7, 4);

  enum Bank {
    READING(
        "reading-v1",
        "Reading tables",
        1,
        "Read one cell by its column and record, or count rows and selected columns."),
    FILTERING(
        "filtering-v1",
        "Filtering rows",
        2,
        "Apply a numeric WHERE comparison, sometimes combined with a second condition using AND.");

    final String key;
    final String skill;
    final int anchor;
    final String scope;

    Bank(String key, String skill, int anchor, String scope) {
      this.key = key;
      this.skill = skill;
      this.anchor = anchor;
      this.scope = scope;
    }

    static Bank forSkill(String skill) {
      for (var bank : values()) if (bank.skill.equals(skill)) return bank;
      throw new IllegalArgumentException();
    }

    static Bank fromKey(String key) {
      for (var bank : values()) if (bank.key.equals(key)) return bank;
      throw new IllegalArgumentException();
    }

    Course.Task example() {
      return task(EXAMPLE, 0);
    }

    List<Variant> variants() {
      var variants = new ArrayList<Variant>();
      for (int i = 0; i < TABLES.size(); i++) {
        variants.add(new Variant(key + "-" + (i + 1), this, task(TABLES.get(i), i)));
      }
      return List.copyOf(variants);
    }

    private Course.Task task(Data data, int index) {
      return this == READING ? reading(data, index) : filtering(data, index);
    }
  }

  record Variant(String id, Bank bank, Course.Task task) {
    String stage() {
      return STAGE_PREFIX + id;
    }

    static Variant find(String id) {
      for (var bank : Bank.values()) {
        for (var variant : bank.variants()) if (variant.id().equals(id)) return variant;
      }
      throw new IllegalArgumentException();
    }
  }

  record Data(String table, String label, String count, List<String> names, int a, int b, int c) {
    List<Integer> counts() {
      return List.of(a, b, c);
    }

    List<List<String>> rows() {
      return List.of(
          List.of(names.get(0), String.valueOf(a), "ready"),
          List.of(names.get(1), String.valueOf(b), "ready"),
          List.of(names.get(2), String.valueOf(c), "held"));
    }
  }

  private static Course.Task reading(Data data, int index) {
    int row = index % 3;
    if (index % 2 == 0) {
      String name = data.names().get(row);
      return task(
          data,
          "",
          "What is the " + data.count() + " value for " + name + "?",
          data.counts().stream().map(String::valueOf).toList(),
          row,
          "Find the row for " + name + " and read the " + data.count() + " column.",
          Bank.READING);
    }
    boolean twoColumns = row == 1;
    return task(
        data,
        "SELECT "
            + data.label()
            + (twoColumns ? ", " + data.count() : "")
            + " FROM "
            + data.table()
            + ";",
        "How many rows and columns does the query return?",
        List.of("3 rows, 1 column", "3 rows, 2 columns", "2 rows, 3 columns"),
        twoColumns ? 1 : 0,
        "Every row is returned. Count the column names after SELECT to find the result width.",
        Bank.READING);
  }

  private static Course.Task filtering(Data data, int index) {
    String operator = index % 2 == 0 ? ">=" : "<";
    int threshold = data.counts().get((index + 1) % 3);
    boolean requireReady = index % 3 != 0;
    var selected = new ArrayList<String>();
    for (int row = 0; row < data.names().size(); row++) {
      int value = data.counts().get(row);
      boolean passes = operator.equals(">=") ? value >= threshold : value < threshold;
      if (passes && (!requireReady || row < 2)) selected.add(data.names().get(row));
    }
    String result = selected.isEmpty() ? "No rows" : String.join(", ", selected);
    var choices =
        new ArrayList<>(
            List.of("No rows", String.join(", ", data.names()), data.names().get(index % 3)));
    choices.remove(result);
    choices.addFirst(result);
    if (choices.size() > 3) choices.removeLast();
    Collections.rotate(choices, index % choices.size());
    String condition =
        data.count()
            + " "
            + operator
            + " "
            + threshold
            + (requireReady ? " AND state = 'ready'" : "");
    return task(
        data,
        "SELECT " + data.label() + " FROM " + data.table() + " WHERE " + condition + ";",
        "Which values are returned? The order of the rows does not matter.",
        choices,
        choices.indexOf(result),
        "Apply "
            + condition
            + " to each row. The result is "
            + (selected.isEmpty() ? "empty." : String.join(", ", selected) + "."),
        Bank.FILTERING);
  }

  private static Course.Task task(
      Data data,
      String query,
      String question,
      List<String> options,
      int correct,
      String explanation,
      Bank bank) {
    var prompt =
        new Course.Prompt(
            data.table(),
            List.of(data.label(), data.count(), "state"),
            data.rows(),
            query,
            question,
            List.copyOf(options),
            false);
    return new Course.Task(
        prompt, Integer.toString(correct), "", explanation, List.of(), bank.skill);
  }
}
