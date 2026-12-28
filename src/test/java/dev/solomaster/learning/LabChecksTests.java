package dev.solomaster.learning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LabChecksTests {
  private static final String CHECK = "/learning/api/labs/overnight-jobs/check/";
  private static final String HISTORY = "/learning/api/labs/overnight-jobs/history/";
  private static final String RESUME = "/learning/api/labs/overnight-jobs/resume";
  private static final JsonMapper JSON = JsonMapper.builder().build();

  @LocalServerPort int port;
  @Autowired JdbcClient db;
  @TempDir static Path root;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) throws IOException {
    Path local = root.toRealPath();
    registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + local.resolve("checker-app.db"));
    registry.add("solomaster.learning.labs-path", () -> local.resolve("labs").toString());
  }

  @BeforeEach
  void reset() throws IOException {
    db.sql("DELETE FROM learning_lab_attempt").update();
    db.sql("DELETE FROM learning_lab_check").update();
    db.sql("DELETE FROM learning_lab_resume").update();
    Files.createDirectories(solution("report").getParent());
    Files.deleteIfExists(solution("report"));
  }

  @Test
  void deniesForeignRequestsAndPathsAndReportsMissingOrLinkedSolutions() throws Exception {
    try (var client = HttpClient.newHttpClient()) {
      assertThat(
              send(client, request("report").POST(HttpRequest.BodyPublishers.noBody()))
                  .statusCode())
          .isEqualTo(403);
      assertThat(
              send(client, post("report").header("Origin", "https://foreign.example")).statusCode())
          .isEqualTo(403);
      assertThat(send(client, post("report?path=outside.sql")).statusCode()).isEqualTo(400);
      assertThat(send(client, post("other")).statusCode()).isEqualTo(400);
      assertThat(outcome(send(client, post("report"))).get("status").asString()).isEqualTo("empty");

      Path outside = Files.writeString(root.resolve("outside.sql"), "SELECT 1");
      Files.createSymbolicLink(solution("report"), outside);
      var denied = send(client, post("report"));
      assertThat(outcome(denied).get("status").asString()).isEqualTo("unreadable");
      assertThat(denied.body()).doesNotContain(outside.toString());
      assertThat(send(client, request("report").GET()).statusCode()).isEqualTo(204);
    }
  }

  @Test
  void remembersAnAuthorizedCheckpointAndRejectsOtherInput() throws Exception {
    try (var client = HttpClient.newHttpClient()) {
      assertThat(send(client, endpoint(RESUME).GET()).statusCode()).isEqualTo(204);
      assertThat(
              send(client, endpoint(RESUME + "/report").POST(HttpRequest.BodyPublishers.noBody()))
                  .statusCode())
          .isEqualTo(403);
      assertThat(
              send(client, emptyPost(RESUME + "/alert").header("Origin", "https://foreign.example"))
                  .statusCode())
          .isEqualTo(403);
      assertThat(send(client, emptyPost(RESUME + "/report?path=elsewhere")).statusCode())
          .isEqualTo(400);
      assertThat(send(client, emptyPost(RESUME + "/invalid")).statusCode()).isEqualTo(400);
      assertThat(send(client, emptyPost(RESUME + "/report")).statusCode()).isEqualTo(204);
      assertThat(
              JSON.readTree(send(client, endpoint(RESUME).GET()).body())
                  .get("checkpoint")
                  .asString())
          .isEqualTo("report");
      assertThat(send(client, endpoint(HISTORY + "report?before=0").GET()).statusCode())
          .isEqualTo(400);
      assertThat(send(client, endpoint(HISTORY + "invalid").GET()).statusCode()).isEqualTo(400);
    }
  }

  @Test
  void savesTheLatestComparisonAndKeepsEarlierCompletion() throws Exception {
    Files.writeString(
        solution("report"),
        """
        SELECT job_name, attempt, error_message FROM job_runs AS candidate
        WHERE status = 'failed' AND attempt = (
          SELECT MAX(attempt) FROM job_runs WHERE job_name = candidate.job_name)
        """);
    try (var client = HttpClient.newHttpClient()) {
      var checked = send(client, post("report"));
      var first = outcome(checked);
      assumeTrue(!first.get("status").asString().equals("unavailable"), "Requires native checker");
      assertThat(first.get("status").asString()).isEqualTo("passed");
      assertThat(first.get("scenarios").size()).isEqualTo(4);
      assertThat(JSON.readTree(checked.body()).get("completed").asBoolean()).isTrue();
      assertThat(send(client, request("alert").GET()).statusCode()).isEqualTo(204);
      var skillMap =
          send(
              client,
              HttpRequest.newBuilder(
                      URI.create("http://127.0.0.1:" + port + "/learning/api/skills"))
                  .GET());
      assertThat(skillMap.statusCode()).isEqualTo(200);
      assertThat(JSON.readTree(skillMap.body()).at("/labs/0/checkpoint").asString())
          .isEqualTo("report");
      assertThat(JSON.readTree(skillMap.body()).at("/labs/0/completed").asBoolean()).isTrue();
      assertThat(JSON.readTree(skillMap.body()).at("/skills/0/skill/successes").asInt()).isZero();

      Files.writeString(
          solution("report"),
          "SELECT job_name, attempt, error_message FROM job_runs WHERE status = 'failed'");
      var previous = JSON.readTree(send(client, request("report").GET()).body());
      assertThat(previous.get("changed").asBoolean()).isTrue();
      var second = send(client, post("report"));
      assertThat(outcome(second).get("status").asString()).isEqualTo("incorrect");
      assertThat(JSON.readTree(second.body()).get("completed").asBoolean()).isTrue();
      var saved = send(client, request("report").GET());
      assertThat(outcome(saved).get("status").asString()).isEqualTo("incorrect");
      assertThat(JSON.readTree(saved.body()).get("changed").asBoolean()).isFalse();
      var history = JSON.readTree(send(client, endpoint(HISTORY + "report").GET()).body());
      assertThat(history.at("/attempts/0/outcome/status").asString()).isEqualTo("incorrect");
      assertThat(history.at("/attempts/0/matchesSavedQuery").asBoolean()).isTrue();
      assertThat(history.at("/attempts/1/outcome/status").asString()).isEqualTo("passed");
      assertThat(history.at("/attempts/1/matchesSavedQuery").asBoolean()).isFalse();
      assertThat(history.get("attempts").size()).isEqualTo(2);
      assertThat(
              JSON.readTree(send(client, endpoint(HISTORY + "alert").GET()).body())
                  .get("attempts")
                  .size())
          .isZero();
      long before = history.at("/attempts/0/id").asLong();
      var older =
          JSON.readTree(send(client, endpoint(HISTORY + "report?before=" + before).GET()).body());
      assertThat(older.get("attempts").size()).isEqualTo(1);
      assertThat(older.at("/attempts/0/outcome/status").asString()).isEqualTo("passed");
      assertThat(send(client, emptyPost(RESUME + "/alert")).statusCode()).isEqualTo(204);

      var command =
          new ProcessBuilder("node", "scripts/check-lab.mjs", "report").redirectErrorStream(true);
      command.environment().put("SOLOMASTER_PORT", Integer.toString(port));
      var terminal = command.start();
      try {
        assertThat(terminal.waitFor(8, TimeUnit.SECONDS)).isTrue();
        assertThat(terminal.exitValue()).isEqualTo(1);
        assertThat(
                new String(
                    terminal.getInputStream().readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8))
            .contains("report.sql", "sync_catalog recovered");
        assertThat(outcome(send(client, request("report").GET())).get("status").asString())
            .isEqualTo("incorrect");
      } finally {
        terminal.destroyForcibly();
      }
      assertThat(
              JSON.readTree(send(client, endpoint(RESUME).GET()).body())
                  .get("checkpoint")
                  .asString())
          .isEqualTo("report");
    }
  }

  private Path solution(String checkpoint) throws IOException {
    return root.toRealPath().resolve("labs/overnight-jobs").resolve(checkpoint + ".sql");
  }

  private HttpRequest.Builder request(String checkpoint) {
    return endpoint(CHECK + checkpoint);
  }

  private HttpRequest.Builder post(String checkpoint) {
    return emptyPost(CHECK + checkpoint);
  }

  private HttpRequest.Builder endpoint(String path) {
    return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
  }

  private HttpRequest.Builder emptyPost(String path) {
    return endpoint(path).header("X-Solo-Master", "1").POST(HttpRequest.BodyPublishers.noBody());
  }

  private static HttpResponse<String> send(HttpClient client, HttpRequest.Builder request)
      throws IOException, InterruptedException {
    return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  private static JsonNode outcome(HttpResponse<String> response) {
    assertThat(response.statusCode()).isEqualTo(200);
    return JSON.readTree(response.body()).get("outcome");
  }
}
