package dev.solomaster.learning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIOException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LabsTests {
  private static final String FILES = "/learning/api/labs/overnight-jobs/files";
  private static final String LABS_FOLDER = "my labs #1?";
  private static final JsonMapper JSON = JsonMapper.builder().build();

  @LocalServerPort int port;
  @TempDir static Path root;
  @TempDir Path isolated;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) throws IOException {
    Path local = root.toRealPath();
    registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + local.resolve("app.db"));
    registry.add("solomaster.learning.labs-path", () -> local.resolve(LABS_FOLDER).toString());
    registry.add("solomaster.learning.vault-path", local::toString);
  }

  @Test
  void ticketAndFileSetupThroughTheLocalApp() throws Exception {
    try (var client = HttpClient.newHttpClient()) {
      var home = send(client, request("/").GET());
      assertThat(home.statusCode()).isEqualTo(200);
      assertThat(home.body()).contains("href=\"/learning/labs\"");
      var ticket = send(client, request("/learning/labs").GET());
      assertThat(ticket.statusCode()).isEqualTo(200);
      assertThat(ticket.headers().firstValue("Cache-Control")).hasValue("no-store");
      assertThat(ticket.body())
          .contains(
              "Single alert",
              "Morning report",
              "Get practice files",
              "Help me get started",
              "Write a handover",
              "Compare with example",
              "id=\"handover-example\" class=\"labs-task\" hidden")
          .contains(
              "Check solution",
              "Check history",
              "node scripts/check-lab.mjs alert",
              "href=\"/#lab-typing\"");
      assertThat(send(client, request(FILES).GET()).statusCode()).isEqualTo(204);
      assertThat(send(client, prepare(FILES, "")).statusCode()).isEqualTo(403);
      assertThat(send(client, setup().header("Origin", "https://example.test")).statusCode())
          .isEqualTo(403);
      assertThat(send(client, setup().header("Sec-Fetch-Site", "cross-site")).statusCode())
          .isEqualTo(403);
      assertThat(
              send(client, prepare(FILES + "?path=outside", "").header("X-Solo-Master", "1"))
                  .statusCode())
          .isEqualTo(400);
      assertThat(send(client, prepare(FILES, "outside").header("X-Solo-Master", "1")).statusCode())
          .isEqualTo(400);
      assertThat(send(client, request(FILES).GET()).statusCode()).isEqualTo(204);
      assertThat(root.resolve(LABS_FOLDER)).doesNotExist();

      var prepared = send(client, setup());
      assertThat(prepared.statusCode()).isEqualTo(200);
      assertThat(send(client, request(FILES).GET()).body()).isEqualTo(prepared.body());
      var paths = JSON.readTree(prepared.body());
      Path folder = Path.of(paths.get("folder").asString());
      assertThat(folder)
          .isEqualTo(root.toRealPath().resolve(LABS_FOLDER).resolve("overnight-jobs"));
      Path database = Path.of(paths.get("database").asString());
      Path alert = Path.of(paths.get("alert").asString());
      Path report = Path.of(paths.get("report").asString());
      Path explore = Path.of(paths.get("explore").asString());
      assertThat(Files.readString(alert)).contains("sync_catalog");
      assertThat(Files.readString(report)).contains("whose latest attempt failed");
      assertThat(Files.readString(explore)).contains("FROM job_runs");
      assertPracticeRows(database);

      Files.writeString(alert, "-- My current alert query\n");
      Files.writeString(report, "-- My current report query\n");
      Files.delete(explore);
      assertThat(send(client, request(FILES).GET()).statusCode()).isEqualTo(204);
      assertThat(send(client, setup()).statusCode()).isEqualTo(200);
      assertThat(Files.readString(alert)).isEqualTo("-- My current alert query\n");
      assertThat(Files.readString(report)).isEqualTo("-- My current report query\n");
      assertThat(Files.readString(explore)).contains("FROM job_runs");
      try (var entries = Files.list(folder)) {
        assertThat(entries.map(path -> path.getFileName().toString()).toList())
            .containsExactlyInAnyOrder("jobs.db", "explore.sql", "alert.sql", "report.sql");
      }
      Files.delete(explore);
      Files.createSymbolicLink(explore, alert);
      var failed = send(client, setup());
      assertThat(failed.statusCode()).isEqualTo(503);
      assertThat(failed.body())
          .contains("Practice files are unavailable")
          .doesNotContain(folder.toString());
      assertThat(Files.readString(alert)).isEqualTo("-- My current alert query\n");
    }
  }

  @Test
  void savesAndEditsHandoverNotesWithoutALesson() throws Exception {
    try (var client = HttpClient.newHttpClient()) {
      String draft =
          """
          {"checkpoint":"report","text":"Two jobs need attention."}
          """;
      assertThat(send(client, note(draft)).statusCode()).isEqualTo(403);
      assertThat(
              send(
                      client,
                      note(draft)
                          .header("X-Solo-Master", "1")
                          .header("Origin", "https://example.test"))
                  .statusCode())
          .isEqualTo(403);
      assertThat(
              send(client, note(draft.replace("report", "../report")).header("X-Solo-Master", "1"))
                  .statusCode())
          .isEqualTo(400);

      var saved = send(client, note(draft).header("X-Solo-Master", "1"));
      assertThat(saved.statusCode()).isEqualTo(200);
      String id = JSON.readTree(saved.body()).get("id").asString();
      assertThat(id).startsWith("lab-overnight-jobs-report-");
      Path file = root.resolve("SoloMaster/Learning/Notes").resolve(id);
      assertThat(Files.readString(file)).isEqualTo("Two jobs need attention.");
      assertThat(send(client, request("/learning/api/notes").GET()).body())
          .contains(id, "\"checkpoint\":\"report\"");

      String edit =
          """
          {"id":"%s","checkpoint":"report","original":"Two jobs need attention.","text":"Check the catalog source."}
          """
              .formatted(id);
      assertThat(
              send(client, note(edit.replace("report\",", "alert\",")).header("X-Solo-Master", "1"))
                  .statusCode())
          .isEqualTo(400);
      assertThat(send(client, note(edit).header("X-Solo-Master", "1")).statusCode()).isEqualTo(200);
      assertThat(Files.readString(file)).isEqualTo("Check the catalog source.");
      assertThat(send(client, note(edit).header("X-Solo-Master", "1")).statusCode()).isEqualTo(409);
    }
  }

  @Test
  void refusesLinkedDirectoriesAndFiles() throws IOException {
    Path base = isolated.toRealPath();
    Path outside = Files.createDirectory(base.resolve("outside"));
    Path redirect = Files.createSymbolicLink(base.resolve("link"), outside);
    var linked = new LabFiles(redirect.resolve("labs"));
    assertThatIOException().isThrownBy(linked::prepare);
    assertThat(outside.resolve("labs")).doesNotExist();

    var local = new LabFiles(base.resolve("labs"));
    Path folder = Files.createDirectories(Path.of(local.location().folder()));
    Path other = Files.writeString(outside.resolve("work.sql"), "my private file");
    Files.createSymbolicLink(folder.resolve("report.sql"), other);
    assertThatIOException().isThrownBy(local::ready);
    assertThatIOException().isThrownBy(local::prepare);
    assertThat(Files.readString(other)).isEqualTo("my private file");
    assertThat(folder.resolve("jobs.db")).doesNotExist();
  }

  private void assertPracticeRows(Path database) throws Exception {
    var runs = new ArrayList<String>();
    try (var db = DriverManager.getConnection("jdbc:sqlite:" + database.toUri().toASCIIString());
        var stmt =
            db.prepareStatement("SELECT job_name, attempt, status FROM job_runs ORDER BY run_id");
        var rows = stmt.executeQuery()) {
      while (rows.next()) {
        runs.add(rows.getString(1) + " " + rows.getInt(2) + " " + rows.getString(3));
      }
    }
    assertThat(runs)
        .containsExactly(
            "send_invoices 1 failed",
            "sync_catalog 1 failed",
            "export_orders 1 succeeded",
            "send_invoices 2 succeeded",
            "refresh_prices 1 failed",
            "sync_catalog 2 failed",
            "backup_files 1 failed",
            "refresh_prices 2 failed",
            "refresh_prices 3 succeeded");
  }

  private HttpRequest.Builder request(String path) {
    return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
  }

  private HttpRequest.Builder prepare(String path, String body) {
    return request(path).POST(HttpRequest.BodyPublishers.ofString(body));
  }

  private HttpRequest.Builder setup() {
    return prepare(FILES, "").header("X-Solo-Master", "1");
  }

  private HttpRequest.Builder note(String json) {
    return prepare("/learning/api/notes", json).header("Content-Type", "application/json");
  }

  private HttpResponse<String> send(HttpClient client, HttpRequest.Builder request)
      throws IOException, InterruptedException {
    return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }
}
