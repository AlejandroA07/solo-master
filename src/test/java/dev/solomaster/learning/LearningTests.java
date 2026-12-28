package dev.solomaster.learning;

import static org.assertj.core.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LearningTests {
  private static final JsonMapper json = JsonMapper.builder().build();
  @LocalServerPort int port;
  @Autowired JdbcClient db;
  @TempDir static Path root;
  static Path log;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) throws IOException {
    log = Files.createTempDirectory(Path.of("build"), "practice-test-").resolve("language.md");
    registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + root.resolve("learning-test.db"));
    registry.add("solomaster.learning.vault-path", root::toString);
    registry.add("solomaster.learning.log", log::toString);
  }

  private RestClient api() {
    return RestClient.create("http://127.0.0.1:" + port + "/learning/api");
  }

  private JsonNode get(String path) {
    return api().get().uri(path).retrieve().body(JsonNode.class);
  }

  private RestClient.RequestBodySpec post(String path, Object body) {
    return api()
        .post()
        .uri(path)
        .header("X-Solo-Master", "1")
        .contentType(MediaType.APPLICATION_JSON)
        .body(json.writeValueAsBytes(body));
  }

  private int status(RestClient.RequestHeadersSpec<?> request) {
    return request.exchange((req, res) -> res.getStatusCode().value());
  }

  private JsonNode submit(int id, String stage, String answer) {
    return post("/attempt", new Practice.Submission(id, stage, answer, 0, 0))
        .retrieve()
        .body(JsonNode.class);
  }

  @Test
  void savesOnceAndSeparatesAidedChecks() throws Exception {
    var course = Course.load();
    var initial = get("/session?lesson=1");
    assertThat(initial.toString())
        .doesNotContain("solution", "checklist", course.lesson(1).check().explanation());
    submit(1, "study", "done");
    submit(1, "study", "done");
    assertThat(submit(1, "exercise", "0").get("correct").asBoolean()).isFalse();
    assertThat(submit(1, "exercise", "1").get("correct").asBoolean()).isTrue();
    var partial = get("/session?lesson=1");
    assertThat(partial.at("/summary/days/1/percent").asInt()).isEqualTo(70);
    assertThat(partial.get("attempts").size()).isEqualTo(3);
    assertThat(submit(1, "check", "help").get("helped").asBoolean()).isTrue();
    assertThat(submit(1, "check", "2").get("helped").asBoolean()).isTrue();
    submit(1, "type", course.lesson(1).passage());
    var after = get("/session?lesson=1");
    assertThat(after.at("/summary/days/1/percent").asInt()).isEqualTo(100);
    assertThat(after.at("/summary/skills/0/successes").asInt()).isZero();
    var map = get("/skills");
    assertThat(map.at("/skills/0/skill/successes").asInt()).isZero();
    assertThat(map.at("/skills/0/attempts/0/helped").asBoolean()).isTrue();
    assertThat(map.at("/skills/0/attempts/1/outcome").asString()).isEqualTo("Help opened");
    assertThat(map.at("/skills/0/attempts/0/lesson").asInt()).isEqualTo(1);
    assertThat(map.at("/skills/0/freshCheck").asInt()).isEqualTo(4);
    assertThat(map.toString()).doesNotContain("\"answer\"", "\"solution\"", "\"checklist\"");
  }

  @Test
  void accessAndInputLimits() {
    var body = Map.of("lesson", 1, "text", "test");
    assertThat(
            status(
                api()
                    .post()
                    .uri("/notes")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(json.writeValueAsBytes(body))))
        .isEqualTo(403);
    assertThat(status(post("/notes", body).header("Origin", "https://elsewhere.test")))
        .isEqualTo(403);
    assertThat(status(post("/notes", Map.of("lesson", 1, "text", "x".repeat(66000)))))
        .isEqualTo(413);
    assertThat(status(post("/notes", Map.of("lesson", 1, "id", "../outside", "text", "x"))))
        .isEqualTo(400);
    assertThat(status(api().get().uri("/session?lesson=42"))).isEqualTo(400);
    assertThat(status(api().get().uri("/session?lesson=bad"))).isEqualTo(400);
    for (var stage : List.of("type", "check", "study", "unexpected")) {
      assertThat(status(post("/attempt", new Practice.Submission(1, stage, "nonsense", 0, 0))))
          .isEqualTo(400);
    }
    assertThat(status(post("/words", List.of(Map.of("id", "unknown", "approved", false)))))
        .isEqualTo(400);
  }

  @Test
  void javaActivityRequiresApprovalAndKeepsTheDelayedCheckFresh() {
    var initial = get("/java");
    assertThat(initial.get("approved").asBoolean()).isFalse();
    assertThat(initial.toString()).doesNotContain("attempts[i - 1]");
    assertThat(status(post("/java", Map.of("action", "practice", "choice", 1)))).isEqualTo(400);
    assertThat(
            status(
                post("/java", Map.of("action", "approve"))
                    .header("Origin", "https://foreign.test")))
        .isEqualTo(403);
    assertThat(
            status(
                api()
                    .post()
                    .uri("/java")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(json.writeValueAsBytes(Map.of("action", "approve")))))
        .isEqualTo(403);
    assertThat(status(post("/java", Map.of("action", "approve")))).isEqualTo(200);
    assertThat(status(post("/java", Map.of("action", "schedule")))).isEqualTo(400);
    assertThat(status(post("/java", Map.of("action", "practice", "choice", 99)))).isEqualTo(400);
    assertThat(
            post("/java", Map.of("action", "practice", "choice", 0))
                .retrieve()
                .body(JsonNode.class)
                .get("practicePassed")
                .asBoolean())
        .isFalse();
    assertThat(status(post("/java", Map.of("action", "practice", "choice", 1)))).isEqualTo(200);
    var scheduled = post("/java", Map.of("action", "schedule")).retrieve().body(JsonNode.class);
    assertThat(scheduled.get("due").asString())
        .isEqualTo(
            java.time.LocalDate.now(java.time.ZoneId.of("Europe/Stockholm"))
                .plusDays(2)
                .toString());
    assertThat(scheduled.get("question").isNull()).isTrue();
    assertThat(status(post("/java", Map.of("action", "check", "choice", 2)))).isEqualTo(400);
    db.sql("UPDATE learning_java_activity SET due = ?").param("2020-01-01").update();
    var due = get("/java");
    assertThat(due.at("/question/code").asString()).contains("attempts[i - 1]");
    assertThat(due.get("feedback").isNull()).isTrue();
    assertThat(status(post("/java", Map.of("action", "schedule")))).isEqualTo(200);
    assertThat(get("/java").get("due").asString()).isEqualTo("2020-01-01");
    assertThat(status(post("/java", Map.of("action", "check", "choice", 2)))).isEqualTo(200);
    assertThat(get("/java").get("checkPassed").asBoolean()).isTrue();
    assertThat(status(post("/java", Map.of("action", "check", "choice", 1)))).isEqualTo(400);
  }

  @Test
  void reviewedSqlQuestionsEnterTheDueScheduleOnceAndKeepTheirOwnHistory() {
    String bank = "filtering-v1";
    String next = "/sql-review/" + bank + "-1";
    String previously =
        java.time.LocalDate.now(java.time.ZoneId.of("Europe/Stockholm")).minusDays(5).toString();
    var approval = Map.of("questionSet", bank);
    try {
      assertThat(get("/sql-review").toString())
          .contains("tool_loan")
          .doesNotContain("deliveries", "solution");
      assertThat(get(next).get("prompt").isNull()).isTrue();
      assertThat(status(post("/sql-review", approval).header("Origin", "https://foreign.test")))
          .isEqualTo(403);
      assertThat(status(post("/sql-review", Map.of("questionSet", "filtering-v0")))).isEqualTo(400);
      assertThat(status(post("/sql-review", approval))).isEqualTo(200);
      assertThat(get(next).get("prompt").isNull()).isTrue();

      for (int lesson : List.of(2, 3, 5, 7)) seedCheck(lesson, previously);
      assertThat(get(next).get("prompt").isNull()).isTrue();
      assertThat(get("/session").at("/summary/plan/check/lesson").asInt()).isEqualTo(8);

      seedCheck(8, previously);
      assertThat(get("/session").at("/summary/plan/check/variant").asString())
          .isEqualTo(bank + "-1");
      assertThat(get("/skills").at("/skills/1/reviewVariant").asString()).isEqualTo(bank + "-1");
      assertThat(get(next).at("/prompt/table").asString()).isEqualTo("deliveries");
      assertThat(get(next).toString()).doesNotContain("solution", "Apply boxes");
      assertThat(get("/sql-review/" + bank + "-2").get("prompt").isNull()).isTrue();
      assertThat(status(post(next, Map.of("answer", "help")))).isEqualTo(400);
      assertThat(
              status(
                  post("/attempt", new Practice.Submission(2, "review-" + bank + "-1", "0", 0, 0))))
          .isEqualTo(400);

      assertThat(
              post(next, Map.of("answer", "0"))
                  .retrieve()
                  .body(JsonNode.class)
                  .get("correct")
                  .asBoolean())
          .isTrue();
      assertThat(status(post(next, Map.of("answer", "1")))).isEqualTo(400);
      assertThat(get(next).at("/result/correct").asBoolean()).isTrue();
      var after = get("/session?lesson=2");
      assertThat(after.at("/summary/skills/1/successes").asInt()).isEqualTo(2);
      assertThat(after.at("/summary/days/2/percent").asInt()).isEqualTo(20);
      assertThat(after.get("attempts").size()).isEqualTo(1);
      assertThat(get("/skills").at("/skills/1/attempts/0/stage").asString())
          .isEqualTo("review-" + bank + "-1");
      assertThat(get("/sql-review/" + bank + "-2").get("prompt").isNull()).isTrue();
    } finally {
      db.sql("DELETE FROM learning_attempt WHERE lesson IN (2, 3, 5, 7, 8)").update();
      db.sql("DELETE FROM learning_sql_review_approval WHERE question_set = ?")
          .param(bank)
          .update();
    }
  }

  private void seedCheck(int lesson, String day) {
    db.sql(
            """
        INSERT INTO learning_attempt(lesson, stage, day, answer, correct, helped)
        VALUES(?, 'check', ?, ?, ?, ?)
        """)
        .params(lesson, day, lesson == 2 ? "0" : "help", lesson == 2, lesson != 2)
        .update();
  }

  @Test
  void notesArePlainDataAndRejectConflictingSaves() {
    var created =
        post("/notes", Map.of("text", "<b>note</b>", "lesson", 2)).retrieve().body(JsonNode.class);
    String id = created.get("id").asString();
    var conflict = post("/notes", Map.of("id", id, "lesson", 2, "original", "old", "text", "new"));
    assertThat(status(conflict)).isEqualTo(409);
    assertThat(get("/notes").get(0).get("text").asString()).isEqualTo("<b>note</b>");
  }

  @Test
  void approvalIsExplicitAndBatchValidationRollsBack() throws IOException {
    Files.writeString(
        log, "- row | one record | This is one row.\n- field | one column | A data field.");
    var pending = get("/words");
    assertThat(pending.get("pending").size()).isEqualTo(2);
    assertThat(pending.get("approved").size()).isZero();
    var approve = new Vocabulary.Decision("row", "row", "Each row is a record.", true);
    var dismiss = new Vocabulary.Decision("field", "", "", false);
    assertThat(
            status(
                post(
                    "/words", List.of(approve, new Vocabulary.Decision("invalid", "", "", false)))))
        .isEqualTo(400);
    assertThat(get("/words").get("pending").size()).isEqualTo(2);
    assertThat(status(post("/words", List.of(approve, dismiss)))).isEqualTo(200);
    var words = get("/words");
    assertThat(words.get("pending").size()).isZero();
    assertThat(words.get("approved").size()).isEqualTo(1);
    assertThat(words.at("/approved/0/example").asString()).isEqualTo(approve.example());
    assertThat(status(post("/words", List.of(approve)))).isEqualTo(400);
  }
}
