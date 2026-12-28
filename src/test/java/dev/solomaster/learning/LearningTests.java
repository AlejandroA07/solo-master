package dev.solomaster.learning;

import static org.assertj.core.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LearningTests {
  private static final JsonMapper json = JsonMapper.builder().build();
  @LocalServerPort int port;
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
