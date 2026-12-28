package dev.solomaster.learning;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Run only repository-owned examples against a disposable in-memory database. */
class SqlExamplesTests {
  @Test
  void allTypingExamplesProduceExpectedRows() throws Exception {
    check(
        0,
        "CREATE TABLE books(id, title, state)",
        "INSERT INTO books VALUES(?,?,?)",
        "Dune",
        "Emma",
        "Dune");
    check(
        1,
        "CREATE TABLE jobs(id, task, status)",
        "INSERT INTO jobs VALUES(?,?,?)",
        "21 completed",
        "22 failed",
        "23 running");
    check(2, "CREATE TABLE jobs(id, task, status)", "INSERT INTO jobs VALUES(?,?,?)", "31", "33");
    check(
        3,
        "CREATE TABLE jobs(id, task, status)",
        "INSERT INTO jobs VALUES(?,?,?)",
        "50 backup",
        "52 sync");
    check(
        4,
        "CREATE TABLE orders(id, customer, status)",
        "INSERT INTO orders VALUES(?,?,?)",
        "62",
        "63");
    check(5, "CREATE TABLE orders(id, state)", "INSERT INTO orders VALUES(?,?)", "91");
    check(6, "CREATE TABLE tasks(id, owner, state)", "INSERT INTO tasks VALUES(?,?,?)", "21", "23");
    check(
        7,
        "CREATE TABLE runs(id, project, outcome)",
        "INSERT INTO runs VALUES(?,?,?)",
        "south",
        "east");
    check(
        8,
        "CREATE TABLE invoices(id, customer_id INTEGER, total)",
        "INSERT INTO invoices VALUES(?,?,?)",
        "50",
        "52");
  }

  private void check(int id, String create, String insert, String... expected) throws Exception {
    var lesson = Course.load().lesson(id);
    var prompt = (id == 7 ? lesson.check() : lesson.exercise()).prompt();
    try (var db = DriverManager.getConnection("jdbc:sqlite::memory:");
        var stmt = db.createStatement()) {
      stmt.execute(create);
      try (var prepared = db.prepareStatement(insert)) {
        for (var row : prompt.rows()) {
          for (int i = 0; i < row.size(); i++) prepared.setString(i + 1, row.get(i));
          prepared.executeUpdate();
        }
      }
      var results = new ArrayList<String>();
      try (var rows = stmt.executeQuery(lesson.code())) {
        while (rows.next()) {
          List<String> values = new ArrayList<>();
          for (int i = 1; i <= rows.getMetaData().getColumnCount(); i++)
            values.add(rows.getString(i));
          results.add(String.join(" ", values));
        }
      }
      assertThat(results).as("lesson %d", id).containsExactlyInAnyOrder(expected);
    }
  }
}
